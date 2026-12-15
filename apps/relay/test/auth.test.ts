import { env } from "cloudflare:workers";
import { afterEach, describe, expect, it, vi } from "vitest";
import { LOGIN_LIMIT, SIGNUP_LIMIT, signupAllowed, webauthn } from "../src/passkeys";
import { REGISTER_LIMIT } from "../src/oauth";
import { SCRIPT_URL, STYLES_URL } from "../src/pages/assets";
import { createSession } from "../src/sessions";
import { createUser, fetchRelay, getAccessToken, ORIGIN, pairTv, postForm, postJson, REDIRECT_URI } from "./helpers";

const real = { ...webauthn };
afterEach(() => Object.assign(webauthn, real));

/** Replaces the cryptographic checks: any response "verifies" as credential `credId`. */
function fakeVerification(credId: string): void {
  webauthn.verifyRegistrationResponse = (async () => ({
    verified: true,
    registrationInfo: {
      credential: { id: credId, publicKey: new Uint8Array([1, 2, 3]), counter: 0, transports: ["internal"] },
      credentialDeviceType: "multiDevice",
      credentialBackedUp: true,
    },
  })) as unknown as typeof webauthn.verifyRegistrationResponse;
  webauthn.verifyAuthenticationResponse = (async () => ({
    verified: true,
    authenticationInfo: { credentialID: credId, newCounter: 5, userVerified: true },
  })) as unknown as typeof webauthn.verifyAuthenticationResponse;
}

const SAME_ORIGIN = { Origin: ORIGIN };

/** Makes the user's sessions older than the recent sign-in window (10 minutes). */
const ageSessions = (userId: string) =>
  env.DB.prepare("UPDATE sessions SET created_at = created_at - 601000 WHERE user_id = ?").bind(userId).run();

const passkeyCount = (userId: string) => env.DB.prepare("SELECT COUNT(*) AS n FROM passkeys WHERE user_id = ?").bind(userId).first("n");

async function addPasskeyRow(userId: string, id: string, extra: { device_type?: string; last_used_at?: number } = {}): Promise<void> {
  await env.DB.prepare("INSERT INTO passkeys (id, user_id, public_key, device_type, created_at, last_used_at) VALUES (?, ?, x'01', ?, ?, ?)")
    .bind(id, userId, extra.device_type ?? "singleDevice", Date.UTC(2026, 11, 1), extra.last_used_at ?? null)
    .run();
}

function cookieFrom(res: Response, name: string): string {
  const c = res.headers.getSetCookie().find((v) => v.startsWith(`${name}=`));
  if (!c) throw new Error(`no ${name} cookie`);
  return c.split(";")[0]!;
}

async function signUp(name: string, credId: string): Promise<Response> {
  fakeVerification(credId);
  const opts = await postJson("/auth/signup/options", { name }, SAME_ORIGIN);
  if (opts.status !== 200) return opts;
  const options = await opts.json<{ challenge: string; rp: { id: string }; authenticatorSelection: Record<string, string> }>();
  expect(options.rp.id).toBe("relay.example");
  expect(options.authenticatorSelection).toMatchObject({ residentKey: "required", userVerification: "required" });
  return postJson("/auth/signup/verify", { response: { id: credId } }, { ...SAME_ORIGIN, Cookie: cookieFrom(opts, "__Host-webauthn") });
}

describe("sign-up policy and passkeys", () => {
  it("the first account may register, the second may not (ALLOW_SIGNUP false)", async () => {
    await env.DB.prepare("DELETE FROM users").run();
    const first = await signUp("Sam", "cred-first");
    expect(first.status).toBe(200);
    const session = cookieFrom(first, "__Host-session");
    expect(first.headers.getSetCookie().find((c) => c.startsWith("__Host-session="))).toMatch(/HttpOnly; Secure; SameSite=Lax/);
    const home = await (await fetchRelay("/", { headers: { Cookie: session } })).text();
    expect(home).toContain("Hi, Sam");
    expect(home).toContain(`${ORIGIN}/mcp`);
    // Session ids are stored hashed.
    const raw = session.split("=")[1]!;
    expect(await env.DB.prepare("SELECT 1 FROM sessions WHERE id_hash = ?").bind(raw).first()).toBeNull();

    const second = await signUp("Eve", "cred-second");
    expect(second.status).toBe(403);
    expect(await second.json()).toMatchObject({ error: "signup_closed" });
    // The sign-in page no longer offers sign-up.
    expect(await (await fetchRelay("/")).text()).not.toContain("Create account");
  });

  it("ALLOW_SIGNUP=true opens registration", async () => {
    await createUser();
    expect(await signupAllowed({ ...env, ALLOW_SIGNUP: "false" })).toBe(false);
    expect(await signupAllowed({ ...env, ALLOW_SIGNUP: "true" })).toBe(true);
  });

  it("signs in with a passkey and updates its counter", async () => {
    await env.DB.prepare("DELETE FROM users").run();
    expect((await signUp("Sam", "cred-login")).status).toBe(200);
    fakeVerification("cred-login");
    const opts = await postJson("/auth/login/options", {}, SAME_ORIGIN);
    const options = await opts.json<{ userVerification: string; rpId: string }>();
    expect(options).toMatchObject({ userVerification: "required", rpId: "relay.example" });
    const res = await postJson("/auth/login/verify", { response: { id: "cred-login" } }, { ...SAME_ORIGIN, Cookie: cookieFrom(opts, "__Host-webauthn") });
    expect(res.status).toBe(200);
    expect(cookieFrom(res, "__Host-session")).toMatch(/^__Host-session=.{43}$/);
    expect(await env.DB.prepare("SELECT counter FROM passkeys WHERE id = 'cred-login'").first("counter")).toBe(5);
    // A challenge works once.
    const replay = await postJson("/auth/login/verify", { response: { id: "cred-login" } }, { ...SAME_ORIGIN, Cookie: cookieFrom(opts, "__Host-webauthn") });
    expect(replay.status).toBe(400);
  });

  it("refuses unknown passkeys and failed verification", async () => {
    const opts = await postJson("/auth/login/options", {}, SAME_ORIGIN);
    fakeVerification("x");
    const unknown = await postJson("/auth/login/verify", { response: { id: "nope" } }, { ...SAME_ORIGIN, Cookie: cookieFrom(opts, "__Host-webauthn") });
    expect(unknown.status).toBe(400);
    // Real verification of garbage fails.
    Object.assign(webauthn, real);
    await env.DB.prepare("DELETE FROM users").run();
    const so = await postJson("/auth/signup/options", { name: "Sam" }, SAME_ORIGIN);
    const bad = await postJson("/auth/signup/verify", { response: { id: "AAAA", rawId: "AAAA", type: "public-key", response: {} } }, { ...SAME_ORIGIN, Cookie: cookieFrom(so, "__Host-webauthn") });
    expect(bad.status).toBe(400);
    expect(await env.DB.prepare("SELECT COUNT(*) AS n FROM users").first("n")).toBe(0);
  });

  it("a signed-in user can add a passkey", async () => {
    const user = await createUser();
    fakeVerification("cred-added");
    const opts = await postJson("/auth/passkeys/options", {}, { ...SAME_ORIGIN, Cookie: user.cookie });
    expect(opts.status).toBe(200);
    const res = await postJson("/auth/passkeys/verify", { response: { id: "cred-added" } }, { ...SAME_ORIGIN, Cookie: `${user.cookie}; ${cookieFrom(opts, "__Host-webauthn")}` });
    expect(res.status).toBe(200);
    expect(await env.DB.prepare("SELECT user_id FROM passkeys WHERE id = 'cred-added'").first("user_id")).toBe(user.id);
    expect((await postJson("/auth/passkeys/options", {}, SAME_ORIGIN)).status).toBe(401);
  });

  it("adding a passkey needs a recent sign-in (reauth)", async () => {
    const user = await createUser();
    fakeVerification("cred-stale");
    const fresh = await postJson("/auth/passkeys/options", {}, { ...SAME_ORIGIN, Cookie: user.cookie });
    expect(fresh.status).toBe(200);
    await ageSessions(user.id);
    const opts = await postJson("/auth/passkeys/options", {}, { ...SAME_ORIGIN, Cookie: user.cookie });
    expect(opts.status).toBe(403);
    expect(await opts.json()).toMatchObject({ error: "reauth" });
    const verify = await postJson("/auth/passkeys/verify", { response: { id: "cred-stale" } }, { ...SAME_ORIGIN, Cookie: `${user.cookie}; ${cookieFrom(fresh, "__Host-webauthn")}` });
    expect(verify.status).toBe(403);
    expect(await verify.json()).toMatchObject({ error: "reauth" });
    expect(await passkeyCount(user.id)).toBe(0);
  });

  it("signing in replaces this browser's old session", async () => {
    await env.DB.prepare("DELETE FROM users").run();
    expect((await signUp("Sam", "cred-rotate")).status).toBe(200);
    const userId = (await env.DB.prepare("SELECT user_id FROM passkeys WHERE id = 'cred-rotate'").first<string>("user_id"))!;
    const old = (await createSession(env.DB, userId)).split(";")[0]!;
    const other = (await createSession(env.DB, userId)).split(";")[0]!;
    fakeVerification("cred-rotate");
    const opts = await postJson("/auth/login/options", {}, SAME_ORIGIN);
    const res = await postJson("/auth/login/verify", { response: { id: "cred-rotate" } }, { ...SAME_ORIGIN, Cookie: `${old}; ${cookieFrom(opts, "__Host-webauthn")}` });
    expect(res.status).toBe(200);
    const signedIn = async (c: string) => (await (await fetchRelay("/", { headers: { Cookie: c } })).text()).includes("Hi, Sam");
    expect(await signedIn(old)).toBe(false);
    expect(await signedIn(cookieFrom(res, "__Host-session"))).toBe(true);
    expect(await signedIn(other)).toBe(true); // other browsers are not touched
  });

  it("limits sign-up and sign-in starts per IP, with a message the page can show", async () => {
    await env.DB.prepare("DELETE FROM users").run(); // sign-up is open for the first account
    for (const [path, limit] of [["/auth/signup/options", SIGNUP_LIMIT.count], ["/auth/login/options", LOGIN_LIMIT.count]] as const) {
      const start = (ip: string) => postJson(path, { name: "Sam" }, { ...SAME_ORIGIN, "CF-Connecting-IP": ip });
      for (let i = 0; i < limit; i++) expect((await start("203.0.113.30")).status).toBe(200);
      const refused = await start("203.0.113.30");
      expect(refused.status).toBe(429);
      expect(refused.headers.getSetCookie()).toEqual([]);
      expect(await refused.json()).toEqual({ error: "rate_limited", error_description: expect.stringContaining("Try again") });
      expect((await start("203.0.113.31")).status).toBe(200);
    }
  });

  it("refuses cross-site calls to the auth endpoints (CSRF)", async () => {
    expect((await postJson("/auth/login/options", {}, { Origin: "https://evil.example" })).status).toBe(403);
    expect((await postJson("/auth/login/options", {}, { Origin: "null" })).status).toBe(403);
    expect((await postJson("/auth/login/options", {}, { Origin: "null", "Sec-Fetch-Site": "cross-site" })).status).toBe(403);
    expect((await postJson("/auth/login/options", {}, { Origin: "null", "Sec-Fetch-Site": "same-origin" })).status).toBe(200);
    expect((await postJson("/auth/login/options", {})).status).toBe(403);
    expect((await fetchRelay("/auth/login/options")).status).toBe(405);
  });
});

describe("account actions", () => {
  it("renames a TV (slug follows) and refuses cross-site rename", async () => {
    const user = await createUser();
    const tv = await pairTv(user, "Living Room");
    const evil = await postForm("/tvs/rename", { tv_id: tv.tvId, name: "Hacked" }, { Cookie: user.cookie, Origin: "https://evil.example" });
    expect(evil.status).toBe(403);
    const ok = await postForm("/tvs/rename", { tv_id: tv.tvId, name: "Den TV" }, { Cookie: user.cookie });
    expect(ok.status).toBe(303);
    const row = await env.DB.prepare("SELECT t.name, u.slug FROM tvs t JOIN user_tvs u USING (tv_id) WHERE tv_id = ?").bind(tv.tvId).first();
    expect(row).toEqual({ name: "Den TV", slug: "den_tv" });
  });

  it("signs out", async () => {
    const user = await createUser("Sam");
    const res = await postForm("/signout", {}, { Cookie: user.cookie });
    expect(res.status).toBe(303);
    expect(res.headers.getSetCookie()[0]).toMatch(/^__Host-session=; .*Max-Age=0/);
    expect(await (await fetchRelay("/", { headers: { Cookie: user.cookie } })).text()).not.toContain("Hi, Sam");
  });

  it("lists passkeys; Remove only when there is more than one", async () => {
    const user = await createUser("Sam");
    await addPasskeyRow(user.id, "pk-a", { device_type: "multiDevice", last_used_at: Date.UTC(2026, 11, 5) });
    const one = await (await fetchRelay("/", { headers: { Cookie: user.cookie } })).text();
    expect(one).toContain("Passkey added 1 Dec 2026");
    expect(one).toContain("Synced · last used 5 Dec 2026");
    expect(one).toContain("You need at least one passkey");
    expect(one).not.toContain('action="/passkeys/remove"');
    await addPasskeyRow(user.id, "pk-b");
    const two = await (await fetchRelay("/", { headers: { Cookie: user.cookie } })).text();
    expect(two).toContain("This device only · never used to sign in");
    expect(two.match(/action="\/passkeys\/remove" data-confirm=/g)).toHaveLength(2);
    expect(two).toContain('name="passkey_id" value="pk-b"');
  });

  it("removes a passkey and signs out the other browsers", async () => {
    const user = await createUser();
    const other = (await createSession(env.DB, user.id)).split(";")[0]!;
    await addPasskeyRow(user.id, "pk-1");
    await addPasskeyRow(user.id, "pk-2");
    expect((await postForm("/passkeys/remove", { passkey_id: "pk-1" }, { Cookie: user.cookie, Origin: "https://evil.example" })).status).toBe(403);
    expect((await postForm("/passkeys/remove", { passkey_id: "pk-1" }, { Cookie: user.cookie, Origin: "" })).status).toBe(403);
    expect(await passkeyCount(user.id)).toBe(2);
    const res = await postForm("/passkeys/remove", { passkey_id: "pk-1" }, { Cookie: user.cookie });
    expect(res.status).toBe(200);
    expect(await res.text()).toContain("Other browsers were signed out");
    expect(await env.DB.prepare("SELECT id FROM passkeys WHERE user_id = ?").bind(user.id).all().then((r) => r.results)).toEqual([{ id: "pk-2" }]);
    const signedIn = async (c: string) => (await (await fetchRelay("/", { headers: { Cookie: c } })).text()).includes("Hi, Sam");
    expect(await signedIn(user.cookie)).toBe(true);
    expect(await signedIn(other)).toBe(false);
    // The last passkey stays.
    const last = await postForm("/passkeys/remove", { passkey_id: "pk-2" }, { Cookie: user.cookie });
    expect(last.status).toBe(400);
    expect(await last.text()).toContain("You need at least one passkey");
    expect(await passkeyCount(user.id)).toBe(1);
  });

  it("does not remove another user's passkey, nor with an old sign-in", async () => {
    const [sam, eve] = [await createUser("Sam"), await createUser("Eve")];
    for (const id of ["pk-e1", "pk-e2"]) await addPasskeyRow(eve.id, id);
    await addPasskeyRow(sam.id, "pk-s1");
    await addPasskeyRow(sam.id, "pk-s2");
    expect((await postForm("/passkeys/remove", { passkey_id: "pk-e1" }, { Cookie: sam.cookie })).status).toBe(400);
    expect(await passkeyCount(eve.id)).toBe(2);
    await ageSessions(sam.id);
    const stale = await postForm("/passkeys/remove", { passkey_id: "pk-s1" }, { Cookie: sam.cookie });
    expect(stale.status).toBe(403);
    expect(await stale.text()).toContain('data-action="login" data-next="/"');
    expect(await passkeyCount(sam.id)).toBe(2);
  });

  it("serves the script and stylesheet", async () => {
    const js = await fetchRelay("/app.js");
    expect(js.headers.get("Content-Type")).toContain("javascript");
    expect(await js.text()).toContain("navigator.credentials");
    expect((await fetchRelay("/app.css")).status).toBe(200);
    expect((await fetchRelay("/nope")).status).toBe(404);
  });

  it("caches assets for a year only at their current version", async () => {
    for (const url of [SCRIPT_URL, STYLES_URL]) {
      expect((await fetchRelay(url)).headers.get("Cache-Control"), url).toBe("public, max-age=31536000, immutable");
      const path = url.split("?")[0]!;
      for (const other of [path, `${path}?v=0`]) expect((await fetchRelay(other)).headers.get("Cache-Control"), other).toBe("public, max-age=300");
    }
  });
});

describe("/authorize", () => {
  async function register(): Promise<string> {
    const reg = await postJson("/register", { client_name: "<b>Claude</b>", redirect_uris: [REDIRECT_URI], token_endpoint_auth_method: "none" });
    return (await reg.json<{ client_id: string }>()).client_id;
  }
  const query = (clientId: string, redirectUri = REDIRECT_URI) =>
    new URLSearchParams({ response_type: "code", client_id: clientId, redirect_uri: redirectUri, code_challenge: "x".repeat(43), code_challenge_method: "S256", state: "s1" });

  const CHECKBOX = '<input type="checkbox" name="started" value="yes" required>';
  const heading = (html: string) => /<h1>(.*?)<\/h1>/s.exec(html)![1]!;

  it("names an unverified app by its redirect host, warns and asks who started it", async () => {
    const user = await createUser();
    const html = await (await fetchRelay(`/authorize?${query(await register())}`, { headers: { Cookie: user.cookie } })).text();
    expect(heading(html)).toBe("Connect claude.example?");
    expect(html).toContain('It calls itself "<bdi>&#60;b&#62;Claude&#60;/b&#62;</bdi>"');
    expect(html).toContain("Allow gives claude.example control of your TVs");
    expect(html).toContain(CHECKBOX);
    expect(html).toContain('value="deny" formnovalidate');
  });

  it("does not connect an unverified app without the confirmation", async () => {
    const user = await createUser();
    const page = await fetchRelay(`/authorize?${query(await register())}`, { headers: { Cookie: user.cookie } });
    const handle = /name="handle" value="([^"]+)"/.exec(await page.text())![1]!;
    const cookies = [user.cookie, ...page.headers.getSetCookie().map((c) => c.split(";")[0])].join("; ");
    const res = await postForm("/authorize", { handle, decision: "approve" }, { Cookie: cookies });
    expect(res.status).toBe(400);
    expect((await env.OAUTH_KV.list({ prefix: `grant:${user.id}:` })).keys).toEqual([]);
  });

  it("shows a verified app's name and domain, and still asks who started it", async () => {
    const clientId = "https://ai.example/oauth/client.json";
    const doc = { client_id: clientId, client_name: "Example AI", redirect_uris: ["https://ai.example/cb"], token_endpoint_auth_method: "none" };
    const fetchDoc = vi.spyOn(globalThis, "fetch").mockImplementation(async () => Response.json(doc));
    try {
      const user = await createUser();
      const html = await (await fetchRelay(`/authorize?${query(clientId, "https://ai.example/cb")}`, { headers: { Cookie: user.cookie } })).text();
      expect(heading(html)).toBe("Connect <bdi>Example AI</bdi> (ai.example)?");
      expect(html).toContain("Allow gives ai.example control of your TVs");
      expect(html).toContain(CHECKBOX);
    } finally {
      fetchDoc.mockRestore();
    }
  });

  it("keeps the local-app warning for loopback redirects", async () => {
    const redirectUri = "http://localhost:4321/callback";
    const reg = await postJson("/register", { client_name: "Claude Code", redirect_uris: [redirectUri], token_endpoint_auth_method: "none" });
    const { client_id } = await reg.json<{ client_id: string }>();
    const user = await createUser();
    const html = await (await fetchRelay(`/authorize?${query(client_id, redirectUri)}`, { headers: { Cookie: user.cookie } })).text();
    expect(html).toContain("This sends access to an app on a computer (localhost)");
    expect(html).not.toContain(CHECKBOX);
  });

  it("limits client registration per IP", async () => {
    const from = (ip: string) =>
      postJson("/register", { client_name: "x", redirect_uris: [REDIRECT_URI], token_endpoint_auth_method: "none" }, { "CF-Connecting-IP": ip });
    expect((await from("192.0.2.1")).status).toBe(201);
    await env.DB.prepare("UPDATE rate_limits SET count = ? WHERE key = 'register:192.0.2.1'").bind(REGISTER_LIMIT.count).run();
    const limited = await from("192.0.2.1");
    expect(limited.status).toBe(429);
    expect(await limited.json()).toMatchObject({ error: "temporarily_unavailable" });
    expect((await from("192.0.2.2")).status).toBe(201);
  });

  it("asks to sign in first, then shows the escaped client name and redirect host", async () => {
    const clientId = await register();
    const signedOut = await (await fetchRelay(`/authorize?${query(clientId)}`)).text();
    expect(signedOut).toContain("Sign in with a passkey");
    const user = await createUser();
    const res = await fetchRelay(`/authorize?${query(clientId)}`, { headers: { Cookie: user.cookie } });
    const html = await res.text();
    expect(html).toContain("&#60;b&#62;Claude&#60;/b&#62;");
    expect(html).not.toContain("<b>Claude</b>");
    expect(html).toContain("claude.example");
    expect(res.headers.get("Content-Security-Policy")).toContain("frame-ancestors 'none'");
  });

  it("deny redirects with access_denied; an unknown client is shown an error, not redirected", async () => {
    const clientId = await register();
    const user = await createUser();
    const page = await fetchRelay(`/authorize?${query(clientId)}`, { headers: { Cookie: user.cookie } });
    const handle = /name="handle" value="([^"]+)"/.exec(await page.text())![1]!;
    const cookies = [user.cookie, ...page.headers.getSetCookie().map((c) => c.split(";")[0])].join("; ");
    const deny = await postForm("/authorize", { handle, decision: "deny" }, { Cookie: cookies });
    expect(deny.status).toBe(302);
    const loc = new URL(deny.headers.get("Location")!);
    expect(loc.origin + loc.pathname).toBe(REDIRECT_URI);
    expect(loc.searchParams.get("error")).toBe("access_denied");
    const bad = await fetchRelay(`/authorize?${query("nope")}`, { headers: { Cookie: user.cookie } });
    expect(bad.status).toBe(400);
  });

  it("an old sign-in must sign in again to approve; Deny still works", async () => {
    const clientId = await register();
    const user = await createUser();
    const page = await fetchRelay(`/authorize?${query(clientId)}`, { headers: { Cookie: user.cookie } });
    const handle = /name="handle" value="([^"]+)"/.exec(await page.text())![1]!;
    const cookies = [user.cookie, ...page.headers.getSetCookie().map((c) => c.split(";")[0])].join("; ");
    await ageSessions(user.id);
    const again = await (await fetchRelay(`/authorize?${query(clientId)}`, { headers: { Cookie: user.cookie } })).text();
    expect(again).toContain("Sign in again to connect");
    expect(again).toContain('data-action="login">'); // no data-next: the script reloads this URL
    expect(again).not.toContain('name="handle"');
    const approve = await postForm("/authorize", { handle, decision: "approve", started: "yes" }, { Cookie: cookies });
    expect(approve.status).toBe(403);
    expect(approve.headers.get("Location")).toBeNull();
    expect((await env.OAUTH_KV.list({ prefix: `grant:${user.id}:` })).keys).toEqual([]);
    const deny = await postForm("/authorize", { handle, decision: "deny" }, { Cookie: cookies });
    expect(deny.status).toBe(302);
    expect(new URL(deny.headers.get("Location")!).searchParams.get("error")).toBe("access_denied");
  });

  it("refuses a cross-site consent POST", async () => {
    const user = await createUser();
    const res = await postForm("/authorize", { handle: "x", decision: "approve" }, { Cookie: user.cookie, Origin: "https://evil.example" });
    expect(res.status).toBe(403);
  });

  it("issues tokens bound to the user (full flow)", async () => {
    const t = await getAccessToken(await createUser());
    expect(t.access_token).toBeTruthy();
    expect(t.refresh_token).toBeTruthy();
  });
});
