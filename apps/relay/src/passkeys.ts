// Passkey (WebAuthn) sign-up, sign-in and "add a passkey", as JSON endpoints for the pages' script; the passkey list.
// rpID = the request's host; user verification is required. Challenges are single use, 5 minutes.
import {
  generateAuthenticationOptions,
  generateRegistrationOptions,
  verifyAuthenticationResponse,
  verifyRegistrationResponse,
  type AuthenticationResponseJSON,
  type RegistrationResponseJSON,
} from "@simplewebauthn/server";
import { countUsers, rateLimit, type User } from "./db";
import type { Env } from "./env";
import { BRAND } from "./pages/brand";
import { cookie, createSession, destroySession, getCookie, RECENT_MINUTES, sessionUser, signedInRecently } from "./sessions";
import { clientIp, json, jsonError, now, randomToken, readJsonObject, sha256Hex } from "./util";

/** Indirection so tests can replace the cryptographic verification. */
export const webauthn = {
  generateRegistrationOptions,
  generateAuthenticationOptions,
  verifyRegistrationResponse,
  verifyAuthenticationResponse,
};

const CHALLENGE_COOKIE = "__Host-webauthn";
const CHALLENGE_MS = 5 * 60 * 1000;
const RP_NAME = BRAND.name; // display only; the rpID is the host
export const SIGNUP_LIMIT = { count: 10, windowMs: 24 * 3600_000 }; // per IP
export const LOGIN_LIMIT = { count: 60, windowMs: 3600_000 }; // per IP

type Kind = "signup" | "login" | "add";

interface ChallengeRow {
  kind: Kind;
  challenge: string;
  user_id: string | null;
  name: string | null;
  webauthn_user_id: string | null;
  expires_at: number;
}

export async function signupAllowed(env: Env): Promise<boolean> {
  return env.ALLOW_SIGNUP === "true" || (await countUsers(env.DB)) === 0;
}

function rp(request: Request): { rpID: string; origin: string } {
  const url = new URL(request.url);
  return { rpID: url.hostname, origin: url.origin };
}

async function saveChallenge(
  db: D1Database,
  row: Omit<ChallengeRow, "expires_at">,
  options: object,
): Promise<Response> {
  const id = randomToken(32);
  await db
    .prepare(
      `INSERT INTO webauthn_challenges (id_hash, kind, challenge, user_id, name, webauthn_user_id, expires_at)
       VALUES (?, ?, ?, ?, ?, ?, ?)`,
    )
    .bind(await sha256Hex(id), row.kind, row.challenge, row.user_id, row.name, row.webauthn_user_id, now() + CHALLENGE_MS)
    .run();
  return json(options, 200, { "Set-Cookie": cookie(CHALLENGE_COOKIE, id, CHALLENGE_MS / 1000) });
}

/** Takes (deletes) the pending challenge of this browser if it has the expected kind and is fresh. */
async function takeChallenge(db: D1Database, request: Request, kind: Kind): Promise<ChallengeRow | null> {
  const id = getCookie(request, CHALLENGE_COOKIE);
  if (!id || id.length > 100) return null;
  const row = await db
    .prepare("DELETE FROM webauthn_challenges WHERE id_hash = ? RETURNING *")
    .bind(await sha256Hex(id))
    .first<ChallengeRow>();
  return row && row.kind === kind && row.expires_at >= now() ? row : null;
}

function cleanName(raw: unknown): string | null {
  if (typeof raw !== "string") return null;
  const name = raw.replace(/\s+/g, " ").trim();
  return name.length >= 1 && name.length <= 60 ? name : null;
}

async function insertPasskey(
  db: D1Database,
  userId: string,
  info: { id: string; publicKey: Uint8Array; counter: number; transports?: string[] },
  deviceType: string,
  backedUp: boolean,
): Promise<D1PreparedStatement> {
  return db
    .prepare(
      `INSERT INTO passkeys (id, user_id, public_key, counter, transports, device_type, backed_up, created_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
    )
    .bind(info.id, userId, info.publicKey, info.counter, JSON.stringify(info.transports ?? []), deviceType, backedUp ? 1 : 0, now());
}

async function registrationOptions(request: Request, user: { name: string; webauthn_user_id: string }, exclude: string[]) {
  const { rpID } = rp(request);
  return webauthn.generateRegistrationOptions({
    rpName: RP_NAME,
    rpID,
    userName: user.name,
    userDisplayName: user.name,
    userID: base64urlDecode(user.webauthn_user_id),
    attestationType: "none",
    excludeCredentials: exclude.map((id) => ({ id })),
    authenticatorSelection: { residentKey: "required", userVerification: "required" },
  });
}

async function verifyRegistration(request: Request, challenge: string, body: Record<string, unknown>) {
  const { rpID, origin } = rp(request);
  try {
    const v = await webauthn.verifyRegistrationResponse({
      response: body.response as RegistrationResponseJSON,
      expectedChallenge: challenge,
      expectedOrigin: origin,
      expectedRPID: rpID,
      requireUserVerification: true,
    });
    return v.verified ? v.registrationInfo : null;
  } catch {
    return null;
  }
}

// POST /auth/signup/options {name}
export async function signupOptions(request: Request, env: Env): Promise<Response> {
  if (!(await signupAllowed(env))) return jsonError(403, "signup_closed", "Registration is closed on this relay.");
  const body = await readJsonObject(request);
  const name = cleanName(body?.name);
  if (!name) return jsonError(400, "bad_name", "Enter a name (1-60 characters).");
  if (!(await rateLimit(env.DB, `signup:${clientIp(request)}`, SIGNUP_LIMIT.count, SIGNUP_LIMIT.windowMs))) {
    return jsonError(429, "rate_limited", "Too many new accounts from your network. Try again tomorrow.");
  }
  const webauthnUserId = randomToken(32);
  const options = await registrationOptions(request, { name, webauthn_user_id: webauthnUserId }, []);
  return saveChallenge(env.DB, { kind: "signup", challenge: options.challenge, user_id: null, name, webauthn_user_id: webauthnUserId }, options);
}

// POST /auth/signup/verify {response}
export async function signupVerify(request: Request, env: Env): Promise<Response> {
  const body = await readJsonObject(request);
  const ch = await takeChallenge(env.DB, request, "signup");
  if (!body || !ch || !ch.name || !ch.webauthn_user_id) return jsonError(400, "expired", "Start again.");
  if (!(await signupAllowed(env))) return jsonError(403, "signup_closed", "Registration is closed on this relay.");
  const info = await verifyRegistration(request, ch.challenge, body);
  if (!info) return jsonError(400, "not_verified", "The passkey could not be verified.");
  const userId = "usr_" + randomToken(16);
  await env.DB.batch([
    env.DB.prepare("INSERT INTO users (id, name, webauthn_user_id, created_at) VALUES (?, ?, ?, ?)").bind(
      userId,
      ch.name,
      ch.webauthn_user_id,
      now(),
    ),
    await insertPasskey(env.DB, userId, info.credential, info.credentialDeviceType, info.credentialBackedUp),
  ]);
  await destroySession(env.DB, request); // rotate: a session id from before sign-up never becomes valid
  return json({ ok: true }, 200, { "Set-Cookie": await createSession(env.DB, userId) });
}

// POST /auth/login/options
export async function loginOptions(request: Request, env: Env): Promise<Response> {
  if (!(await rateLimit(env.DB, `login:${clientIp(request)}`, LOGIN_LIMIT.count, LOGIN_LIMIT.windowMs))) {
    return jsonError(429, "rate_limited", "Too many sign-in tries from your network. Try again in an hour.");
  }
  const options = await webauthn.generateAuthenticationOptions({ rpID: rp(request).rpID, userVerification: "required" });
  return saveChallenge(env.DB, { kind: "login", challenge: options.challenge, user_id: null, name: null, webauthn_user_id: null }, options);
}

// POST /auth/login/verify {response}
export async function loginVerify(request: Request, env: Env): Promise<Response> {
  const body = await readJsonObject(request);
  const ch = await takeChallenge(env.DB, request, "login");
  if (!body || !ch) return jsonError(400, "expired", "Start again.");
  const response = body.response as AuthenticationResponseJSON | undefined;
  if (!response || typeof response.id !== "string") return jsonError(400, "not_verified", "No passkey response.");
  const pk = await env.DB.prepare("SELECT * FROM passkeys WHERE id = ?").bind(response.id).first<{
    id: string;
    user_id: string;
    public_key: ArrayBuffer | number[];
    counter: number;
    transports: string | null;
  }>();
  if (!pk) return jsonError(400, "unknown_passkey", "This passkey is not registered here.");
  const { rpID, origin } = rp(request);
  let verified = false;
  let newCounter = pk.counter;
  try {
    const v = await webauthn.verifyAuthenticationResponse({
      response,
      expectedChallenge: ch.challenge,
      expectedOrigin: origin,
      expectedRPID: rpID,
      requireUserVerification: true,
      credential: {
        id: pk.id,
        publicKey: new Uint8Array(pk.public_key as ArrayBuffer),
        counter: pk.counter,
        transports: JSON.parse(pk.transports ?? "[]"),
      },
    });
    verified = v.verified;
    newCounter = v.authenticationInfo.newCounter;
  } catch {
    verified = false;
  }
  if (!verified) return jsonError(400, "not_verified", "The passkey could not be verified.");
  await env.DB.prepare("UPDATE passkeys SET counter = ?, last_used_at = ? WHERE id = ?").bind(newCounter, now(), pk.id).run();
  await destroySession(env.DB, request); // rotate: this browser's old session row stops working
  return json({ ok: true }, 200, { "Set-Cookie": await createSession(env.DB, pk.user_id) });
}

async function userPasskeyIds(db: D1Database, user: User): Promise<string[]> {
  const { results } = await db.prepare("SELECT id FROM passkeys WHERE user_id = ?").bind(user.id).all<{ id: string }>();
  return results.map((r) => r.id);
}

/** Adding a passkey needs a recent sign-in: a stolen session cookie must not plant a lasting one. */
async function recentUser(request: Request, env: Env): Promise<User | Response> {
  const user = await sessionUser(env.DB, request);
  if (!user) return jsonError(401, "signed_out", "Sign in first.");
  if (!(await signedInRecently(env.DB, request))) {
    return jsonError(403, "reauth", `Adding a passkey needs a sign-in from the last ${RECENT_MINUTES} minutes.`);
  }
  return user;
}

// POST /auth/passkeys/options (signed in recently)
export async function addPasskeyOptions(request: Request, env: Env): Promise<Response> {
  const user = await recentUser(request, env);
  if (user instanceof Response) return user;
  const options = await registrationOptions(request, user, await userPasskeyIds(env.DB, user));
  return saveChallenge(env.DB, { kind: "add", challenge: options.challenge, user_id: user.id, name: null, webauthn_user_id: null }, options);
}

// POST /auth/passkeys/verify {response} (signed in recently)
export async function addPasskeyVerify(request: Request, env: Env): Promise<Response> {
  const user = await recentUser(request, env);
  if (user instanceof Response) return user;
  const body = await readJsonObject(request);
  const ch = await takeChallenge(env.DB, request, "add");
  if (!body || !ch || ch.user_id !== user.id) return jsonError(400, "expired", "Start again.");
  const info = await verifyRegistration(request, ch.challenge, body);
  if (!info) return jsonError(400, "not_verified", "The passkey could not be verified.");
  await (await insertPasskey(env.DB, user.id, info.credential, info.credentialDeviceType, info.credentialBackedUp)).run();
  return json({ ok: true });
}

export interface PasskeyRow {
  id: string;
  device_type: string | null;
  backed_up: number;
  created_at: number;
  last_used_at: number | null;
}

export async function listPasskeys(db: D1Database, userId: string): Promise<PasskeyRow[]> {
  const { results } = await db
    .prepare("SELECT id, device_type, backed_up, created_at, last_used_at FROM passkeys WHERE user_id = ? ORDER BY created_at")
    .bind(userId)
    .all<PasskeyRow>();
  return results;
}

/** Removes one of the user's passkeys, never the last one (checked in the same statement). */
export async function removePasskey(db: D1Database, userId: string, id: string): Promise<boolean> {
  const res = await db
    .prepare("DELETE FROM passkeys WHERE id = ? AND user_id = ? AND (SELECT COUNT(*) FROM passkeys WHERE user_id = ?) > 1")
    .bind(id, userId, userId)
    .run();
  return res.meta.changes > 0;
}

function base64urlDecode(s: string): Uint8Array<ArrayBuffer> {
  const b = atob(s.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((s.length + 3) % 4));
  const out = new Uint8Array(b.length);
  for (let i = 0; i < b.length; i++) out[i] = b.charCodeAt(i);
  return out;
}

