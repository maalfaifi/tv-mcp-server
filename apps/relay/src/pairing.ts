// TV pairing (RFC 8628 device grant, adapted) and the TV's own endpoints: protocol/relay.md sections 1-2.
import { cleanTvName, deleteTv, freeSlug, getUser, hit, rateLimit, verifyTvSecret } from "./db";
import type { Env } from "./env";
import { clientIp, json, jsonError, now, parseTvBearer, randomString, randomToken, readJsonObject, sha256Hex, str, USER_CODE_ALPHABET } from "./util";

export const PAIRING_TTL_S = 600;
export const POLL_INTERVAL_S = 3;
/**
 * TV apps before 0.3.5 renew an expired code by themselves, forever, even off screen and after a boot; they check expiry by their own clock, so they never see `expired_token`. `access_denied` is the one answer
 * that stops them, so their codes still unapproved after 9 minutes get it. 0.3.5+ asks for a code only when the owner
 * does: plain RFC 8628. Delete this rule (and renewsCodes) once no TV older than 0.3.5 is left:
 * `SELECT server, COUNT(*) FROM tvs GROUP BY server` and the `contract` of recent pairings.
 */
export const OLD_TV_GIVE_UP_S = 540;
const FIRST_ONE_CODE_TV = [0, 3, 5];

/** Whether a TV with this contract renews codes by itself (before 0.3.5, or no contract sent). */
export function renewsCodes(contract: string | null): boolean {
  const v = (contract ?? "").split(".").map((n) => Number.parseInt(n, 10));
  if (v.length !== 3 || v.some((n) => !Number.isInteger(n) || n < 0)) return true;
  const [major, minor, patch] = v as [number, number, number];
  const [m0, m1, m2] = FIRST_ONE_CODE_TV as [number, number, number];
  return major !== m0 ? major < m0 : minor !== m1 ? minor < m1 : patch < m2;
}
const INIT_LIMIT = { count: 10, windowMs: 3600_000 }; // per IP
export const APPROVAL_FAILURE_LIMIT = { count: 10, windowMs: 15 * 60_000 }; // wrong codes per user

export interface Pairing {
  device_code_hash: string;
  user_code: string;
  model: string | null;
  contract: string | null;
  server: string | null;
  created_at: number;
  expires_at: number;
  interval_s: number;
  last_poll_at: number | null;
  approved_by: string | null;
  tv_name: string | null;
  denied: number;
}

function normalizeCode(raw: unknown, length: number): string | null {
  if (typeof raw !== "string") return null;
  const code = raw.toUpperCase().replace(/[\s-]/g, "");
  return code.length === length && [...code].every((c) => USER_CODE_ALPHABET.includes(c)) ? code : null;
}

/** `bcdf-ghjk`, `BCDFGHJK` → `BCDFGHJK`; null if it cannot be a user code. */
export const normalizeUserCode = (raw: unknown) => normalizeCode(raw, 8);

/** The same for one half of a user code (4 letters). */
export const normalizeUserCodeHalf = (raw: unknown) => normalizeCode(raw, 4);

export function formatUserCode(code: string): string {
  return `${code.slice(0, 4)}-${code.slice(4)}`;
}

// POST /tv/init
export async function tvInit(request: Request, env: Env): Promise<Response> {
  const ip = clientIp(request);
  if (!(await rateLimit(env.DB, `tv_init:${ip}`, INIT_LIMIT.count, INIT_LIMIT.windowMs))) {
    return jsonError(429, "slow_down", "Too many pairing requests; try again later.");
  }
  const body = (await readJsonObject(request)) ?? {};
  const t = now();
  const deviceCode = randomToken(32);
  let userCode = "";
  for (let attempt = 0; ; attempt++) {
    userCode = randomString(USER_CODE_ALPHABET, 8);
    try {
      await env.DB.prepare(
        `INSERT INTO pairings (device_code_hash, user_code, model, contract, server, created_at, expires_at, interval_s)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
      )
        .bind(await sha256Hex(deviceCode), userCode, str(body.model, 60), str(body.contract, 20), str(body.server, 40), t, t + PAIRING_TTL_S * 1000, POLL_INTERVAL_S)
        .run();
      break;
    } catch (e) {
      if (attempt >= 3) throw e; // user_code collision is astronomically rare; anything else is a real error
    }
  }
  const base = new URL(request.url).origin;
  return json({
    device_code: deviceCode,
    user_code: formatUserCode(userCode),
    verification_uri: `${base}/pair`,
    verification_uri_complete: `${base}/pair?code=${userCode}`,
    expires_in: PAIRING_TTL_S,
    interval: POLL_INTERVAL_S,
  });
}

// POST /tv/token
export async function tvToken(request: Request, env: Env): Promise<Response> {
  const body = await readJsonObject(request);
  const deviceCode = str(body?.device_code, 100);
  if (!deviceCode) return jsonError(400, "invalid_request", "device_code is required.");
  const hash = await sha256Hex(deviceCode);
  const p = await env.DB.prepare("SELECT * FROM pairings WHERE device_code_hash = ?").bind(hash).first<Pairing>();
  const t = now();
  if (!p || p.expires_at < t) {
    if (p) await env.DB.prepare("DELETE FROM pairings WHERE device_code_hash = ?").bind(hash).run();
    return jsonError(400, "expired_token");
  }
  if (p.denied) {
    await env.DB.prepare("DELETE FROM pairings WHERE device_code_hash = ?").bind(hash).run();
    return jsonError(400, "access_denied");
  }
  if (!p.approved_by && renewsCodes(p.contract) && t - p.created_at >= OLD_TV_GIVE_UP_S * 1000) {
    await env.DB.prepare("DELETE FROM pairings WHERE device_code_hash = ?").bind(hash).run();
    return jsonError(400, "access_denied");
  }
  // Polling faster than the interval (0.5 s grace for jitter): RFC 8628 slow_down, interval + 5 s.
  if (p.last_poll_at !== null && t - p.last_poll_at < p.interval_s * 1000 - 500) {
    await env.DB.prepare("UPDATE pairings SET interval_s = interval_s + 5, last_poll_at = ? WHERE device_code_hash = ?").bind(t, hash).run();
    return jsonError(400, "slow_down");
  }
  if (!p.approved_by) {
    await env.DB.prepare("UPDATE pairings SET last_poll_at = ? WHERE device_code_hash = ?").bind(t, hash).run();
    return jsonError(400, "authorization_pending");
  }
  // Approved: take the row (single use), then create the TV. The secret is never stored, only its hash.
  const taken = await env.DB.prepare("DELETE FROM pairings WHERE device_code_hash = ? AND approved_by IS NOT NULL RETURNING *")
    .bind(hash)
    .first<Pairing>();
  if (!taken || !taken.approved_by) return jsonError(400, "expired_token");
  const user = await getUser(env.DB, taken.approved_by);
  if (!user) return jsonError(400, "expired_token");
  const tvId = "tv_" + randomString("abcdefghijklmnopqrstuvwxyz234567", 26);
  const secret = randomToken(32);
  const name = taken.tv_name ?? "TV";
  const slug = await freeSlug(env.DB, user.id, name);
  await env.DB.batch([
    env.DB.prepare(
      "INSERT INTO tvs (tv_id, secret_hash, name, model, contract, server, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
    ).bind(tvId, await sha256Hex(secret), name, taken.model, taken.contract, taken.server, t),
    env.DB.prepare("INSERT INTO user_tvs (user_id, tv_id, slug, created_at) VALUES (?, ?, ?, ?)").bind(user.id, tvId, slug, t),
  ]);
  return json({ tv_id: tvId, device_secret: secret, name, account_label: user.name });
}

/** Authenticates `Authorization: Bearer <tv_id>.<device_secret>`; null when bad or unknown. */
export async function authenticateTv(request: Request, env: Env): Promise<string | null> {
  const cred = parseTvBearer(request);
  if (!cred) return null;
  return (await verifyTvSecret(env.DB, cred.tvId, cred.secret)) ? cred.tvId : null;
}

function unauthorized(): Response {
  return new Response(JSON.stringify({ error: "invalid_token" }), {
    status: 401,
    headers: { "Content-Type": "application/json", "WWW-Authenticate": 'Bearer realm="tvmcp-relay"' },
  });
}

// POST /tv/unpair
export async function tvUnpair(request: Request, env: Env): Promise<Response> {
  const tvId = await authenticateTv(request, env);
  if (!tvId) return unauthorized();
  await unpairTv(env, tvId);
  return new Response(null, { status: 204 });
}

/** Deletes the TV and its links; its socket gets `{"type":"unpaired"}` and close 4401. */
export async function unpairTv(env: Env, tvId: string): Promise<void> {
  await deleteTv(env.DB, tvId);
  await env.TV_LINK.get(env.TV_LINK.idFromName(tvId)).unpair();
}

// GET /tv/connect (WebSocket)
export async function tvConnect(request: Request, env: Env): Promise<Response> {
  const tvId = await authenticateTv(request, env);
  if (!tvId) return unauthorized();
  if (request.headers.get("Upgrade")?.toLowerCase() !== "websocket") {
    return jsonError(426, "upgrade_required", "Expected a WebSocket upgrade.");
  }
  await env.DB.prepare("UPDATE tvs SET last_seen = ? WHERE tv_id = ?").bind(now(), tvId).run();
  const headers = new Headers(request.headers);
  headers.delete("Authorization");
  headers.set("X-Tv-Id", tvId);
  return env.TV_LINK.get(env.TV_LINK.idFromName(tvId)).fetch(new Request(request.url, { method: "GET", headers }));
}

// ---- The /pair page's side ----

export type LookupResult = { ok: true; pairing: Pairing } | { ok: false; reason: "rate_limited" | "not_found" };

/** Finds a pending pairing by user code for `userId`, counting failures against the per-user limit. */
export async function lookupPairing(env: Env, userId: string, rawCode: unknown): Promise<LookupResult> {
  const key = `pair_fail:${userId}`;
  if (!(await rateLimit(env.DB, key, APPROVAL_FAILURE_LIMIT.count, APPROVAL_FAILURE_LIMIT.windowMs, { peek: true }))) {
    return { ok: false, reason: "rate_limited" };
  }
  const code = normalizeUserCode(rawCode);
  const p = code
    ? await env.DB.prepare("SELECT * FROM pairings WHERE user_code = ? AND expires_at >= ? AND approved_by IS NULL AND denied = 0")
        .bind(code, now())
        .first<Pairing>()
    : null;
  if (!p) {
    await hit(env.DB, key, APPROVAL_FAILURE_LIMIT.windowMs);
    return { ok: false, reason: "not_found" };
  }
  return { ok: true, pairing: p };
}

/** Approves (with a TV name) or denies a pending pairing. */
export async function decidePairing(
  env: Env,
  userId: string,
  rawCode: unknown,
  decision: "approve" | "deny",
  rawName: unknown,
): Promise<LookupResult | { ok: false; reason: "bad_name" }> {
  const name = cleanTvName(rawName);
  if (decision === "approve" && !name) return { ok: false, reason: "bad_name" };
  const found = await lookupPairing(env, userId, rawCode);
  if (!found.ok) return found;
  const stmt =
    decision === "approve"
      ? env.DB.prepare("UPDATE pairings SET approved_by = ?, tv_name = ? WHERE device_code_hash = ? AND approved_by IS NULL AND denied = 0").bind(
          userId,
          name,
          found.pairing.device_code_hash,
        )
      : env.DB.prepare("UPDATE pairings SET denied = 1 WHERE device_code_hash = ? AND approved_by IS NULL").bind(found.pairing.device_code_hash);
  const res = await stmt.run();
  return res.meta.changes === 1 ? found : { ok: false, reason: "not_found" };
}
