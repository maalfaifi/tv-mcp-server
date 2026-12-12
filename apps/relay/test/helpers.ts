import { env, exports } from "cloudflare:workers";
import { createSession } from "../src/sessions";
import { randomToken } from "../src/util";

export const ORIGIN = "https://relay.example";
export const REDIRECT_URI = "https://claude.example/api/mcp/auth_callback";

export function fetchRelay(path: string, init?: RequestInit): Promise<Response> {
  return exports.default.fetch(new Request(`${ORIGIN}${path}`, init));
}

export function postJson(path: string, body: unknown, headers: Record<string, string> = {}): Promise<Response> {
  return fetchRelay(path, { method: "POST", headers: { "Content-Type": "application/json", ...headers }, body: JSON.stringify(body) });
}

/** A form POST from the relay's own pages (Origin set unless overridden). */
export function postForm(path: string, fields: Record<string, string>, headers: Record<string, string> = {}): Promise<Response> {
  return fetchRelay(path, {
    method: "POST",
    headers: { Origin: ORIGIN, "Content-Type": "application/x-www-form-urlencoded", ...headers },
    body: new URLSearchParams(fields).toString(),
    redirect: "manual",
  });
}

export async function createUser(name = "Sam"): Promise<{ id: string; cookie: string }> {
  const id = "usr_" + randomToken(16);
  await env.DB.prepare("INSERT INTO users (id, name, webauthn_user_id, created_at) VALUES (?, ?, ?, ?)")
    .bind(id, name, randomToken(32), Date.now())
    .run();
  const setCookie = await createSession(env.DB, id);
  return { id, cookie: setCookie.split(";")[0]! };
}

let ipCounter = 0;
export async function tvInit(): Promise<{ device_code: string; user_code: string; [k: string]: unknown }> {
  const res = await postJson(
    "/tv/init",
    { model: "MiTV-MOOQ0", contract: "0.3.0", server: "0.3.0" },
    { "CF-Connecting-IP": `10.0.0.${++ipCounter % 250}` },
  );
  if (res.status !== 200) throw new Error(`init ${res.status}`);
  return res.json();
}

export async function pollToken(deviceCode: string): Promise<Response> {
  // Pretend the poll interval has passed.
  await env.DB.prepare("UPDATE pairings SET last_poll_at = NULL").run();
  return postJson("/tv/token", { device_code: deviceCode });
}

/** Pairs a TV with the user through the real endpoints and returns its credentials. */
export async function pairTv(user: { cookie: string }, name = "Living Room"): Promise<{ tvId: string; secret: string; name: string }> {
  const init = await tvInit();
  const approve = await postForm("/pair", { code: init.user_code, name, decision: "approve" }, { Cookie: user.cookie });
  if (approve.status !== 200) throw new Error(`approve ${approve.status}`);
  const res = await pollToken(init.device_code);
  const body = await res.json<{ tv_id: string; device_secret: string; name: string }>();
  return { tvId: body.tv_id, secret: body.device_secret, name: body.name };
}

export interface FakeTv {
  ws: WebSocket;
  received: Record<string, unknown>[];
  closed: Promise<{ code: number; reason: string }>;
}

export type RpcHandler = (rpc: Record<string, unknown>) => unknown | Promise<unknown>;

/** A fake TV: connects over /tv/connect, says hello and answers rpc frames with `handler` (undefined = no answer). */
export async function connectTv(
  tv: { tvId: string; secret: string },
  opts: { handler?: RpcHandler; contract?: string; hello?: boolean } = {},
): Promise<FakeTv> {
  const res = await fetchRelay("/tv/connect", { headers: { Upgrade: "websocket", Authorization: `Bearer ${tv.tvId}.${tv.secret}` } });
  if (res.status !== 101 || !res.webSocket) throw new Error(`connect ${res.status}`);
  const ws = res.webSocket;
  ws.accept();
  const received: Record<string, unknown>[] = [];
  const closed = new Promise<{ code: number; reason: string }>((resolve) =>
    ws.addEventListener("close", (e) => resolve({ code: e.code, reason: e.reason })),
  );
  ws.addEventListener("message", (e) => {
    if (typeof e.data !== "string" || e.data === "pong") return;
    const m = JSON.parse(e.data) as Record<string, unknown>;
    received.push(m);
    const handler = opts.handler;
    if (m.type === "rpc" && handler) {
      void (async () => {
        const out = await handler(m.rpc as Record<string, unknown>);
        if (out !== undefined) ws.send(JSON.stringify({ type: "rpc_result", id: m.id, rpc: out }));
      })();
    }
  });
  if (opts.hello !== false) {
    ws.send(JSON.stringify({ type: "hello", relay_version: 1, contract: opts.contract ?? "0.3.0", server: "0.3.0", model: "MiTV-MOOQ0" }));
    await waitFor(async () => (await linkStub(tv.tvId).status()).online);
  }
  return { ws, received, closed };
}

export function linkStub(tvId: string) {
  return env.TV_LINK.get(env.TV_LINK.idFromName(tvId));
}

export async function waitFor(cond: () => Promise<boolean> | boolean, ms = 2000): Promise<void> {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    if (await cond()) return;
    await new Promise((r) => setTimeout(r, 10));
  }
  throw new Error("waitFor timed out");
}

function b64url(bytes: ArrayBuffer | Uint8Array): string {
  let s = "";
  for (const b of new Uint8Array(bytes)) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function cookiesOf(res: Response): string[] {
  return res.headers.getSetCookie().map((c) => c.split(";")[0]!);
}

/** Runs the whole OAuth flow (DCR, /authorize consent, PKCE /token) for a signed-in user. */
export async function getAccessToken(user: { cookie: string }): Promise<{ access_token: string; refresh_token: string; client_id: string }> {
  const reg = await postJson("/register", {
    client_name: "Claude",
    redirect_uris: [REDIRECT_URI],
    token_endpoint_auth_method: "none",
    grant_types: ["authorization_code", "refresh_token"],
    response_types: ["code"],
  });
  if (reg.status !== 201) throw new Error(`register ${reg.status} ${await reg.text()}`);
  const { client_id } = await reg.json<{ client_id: string }>();
  const verifier = randomToken(32);
  const challenge = b64url(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier)));
  const q = new URLSearchParams({
    response_type: "code",
    client_id,
    redirect_uri: REDIRECT_URI,
    code_challenge: challenge,
    code_challenge_method: "S256",
    state: "st",
    scope: "tv",
    resource: `${ORIGIN}/mcp`,
  });
  const page = await fetchRelay(`/authorize?${q}`, { headers: { Cookie: user.cookie } });
  const html = await page.text();
  const handle = /name="handle" value="([^"]+)"/.exec(html)?.[1];
  if (!handle) throw new Error(`no consent handle: ${page.status} ${html.slice(0, 300)}`);
  const cookies = [user.cookie, ...cookiesOf(page)].join("; ");
  const approve = await postForm("/authorize", { handle: handle.replace(/&#(\d+);/g, (_, n) => String.fromCharCode(Number(n))), decision: "approve", started: "yes" }, { Cookie: cookies });
  if (approve.status !== 302) throw new Error(`approve ${approve.status} ${await approve.text()}`);
  const location = new URL(approve.headers.get("Location")!);
  const code = location.searchParams.get("code");
  if (!code || location.searchParams.get("state") !== "st") throw new Error(`bad redirect ${location}`);
  const tok = await fetchRelay("/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "authorization_code", code, redirect_uri: REDIRECT_URI, client_id, code_verifier: verifier, resource: `${ORIGIN}/mcp` }).toString(),
  });
  if (tok.status !== 200) throw new Error(`token ${tok.status} ${await tok.text()}`);
  return { ...(await tok.json<{ access_token: string; refresh_token: string }>()), client_id };
}

let rpcId = 0;
function postMcp(token: string, message: unknown): Promise<Response> {
  return fetchRelay("/mcp", {
    method: "POST",
    headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json", Accept: "application/json, text/event-stream", "MCP-Protocol-Version": "2025-06-18" },
    body: JSON.stringify(message),
  });
}

/** A JSON-RPC request (id defaults to a counter). */
export function mcp(token: string, method: string, params?: unknown, id: unknown = ++rpcId): Promise<Response> {
  return postMcp(token, { jsonrpc: "2.0", id, method, params });
}

/** A JSON-RPC notification (no id). */
export function notify(token: string, method: string, params?: unknown): Promise<Response> {
  return postMcp(token, { jsonrpc: "2.0", method, params });
}
