import type { OAuthHelpers } from "@cloudflare/workers-oauth-provider";
import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import { connectedApps, revokeGrants } from "../src/grants";
import { connectTv, createUser, fetchRelay, getAccessToken, mcp, pairTv, postForm } from "./helpers";

type User = Awaited<ReturnType<typeof createUser>>;

const home = async (user: User) => (await fetchRelay("/", { headers: { Cookie: user.cookie } })).text();
const status = async (token: string) => (await mcp(token, "ping")).status;
const refresh = (t: { refresh_token: string; client_id: string }) =>
  fetchRelay("/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "refresh_token", refresh_token: t.refresh_token, client_id: t.client_id }).toString(),
  });
const grantKeys = async (user: User) => (await env.OAUTH_KV.list({ prefix: `grant:${user.id}:` })).keys.map((k) => k.name);
const count = (table: string, user: User) =>
  env.DB.prepare(`SELECT COUNT(*) AS n FROM ${table} WHERE ${table === "users" ? "id" : "user_id"} = ?`).bind(user.id).first<number>("n");

describe("token lifetimes", () => {
  it("access tokens last 1 hour; a refresh moves the grant's end to 90 days from now", async () => {
    const user = await createUser();
    const t = await getAccessToken(user);
    const [key] = await grantKeys(user);
    const grant = (await env.OAUTH_KV.get<{ expiresAt: number }>(key!, "json"))!;
    const days = (end: number) => Math.round((end - Date.now() / 1000) / 86400);
    expect(days(grant.expiresAt)).toBe(90);
    // Nearly expired, then used again.
    await env.OAUTH_KV.put(key!, JSON.stringify({ ...grant, expiresAt: Math.floor(Date.now() / 1000) + 86400 }));
    const res = await refresh(t);
    expect(await res.json()).toMatchObject({ expires_in: 3600 });
    expect(days((await env.OAUTH_KV.get<{ expiresAt: number }>(key!, "json"))!.expiresAt)).toBe(90);
  });
});

describe("connected apps", () => {
  it("lists an app by host and disconnects it: its tokens stop working", async () => {
    const user = await createUser();
    expect(await home(user)).toContain("No AI app connected yet");
    const t = await getAccessToken(user);
    const other = await getAccessToken(user);
    const html = await home(user);
    expect(html).toContain("<strong>claude.example</strong>");
    expect(html).toContain('calls itself "<bdi>Claude</bdi>" (not verified)');
    expect(html).toContain(`name="client_id" value="${t.client_id}"`);
    expect(await status(t.access_token)).toBe(200);

    const res = await postForm("/apps/disconnect", { client_id: t.client_id }, { Cookie: user.cookie });
    expect(res.status).toBe(303);
    expect(await status(t.access_token)).toBe(401);
    expect((await refresh(t)).status).toBe(400);
    expect(await status(other.access_token)).toBe(200);
    expect(await home(user)).not.toContain(t.client_id);
  });

  it("groups a client's older grants without stored identity and revokes them all", async () => {
    const user = await createUser();
    // Grants from before identities were stored: no host in the metadata.
    const old = { clientId: "old-client", userId: user.id, scope: ["tv"], metadata: { label: "Sam" }, createdAt: 1765000000 };
    for (const id of ["g1", "g2", "g3"]) {
      await env.OAUTH_KV.put(`grant:${user.id}:${id}`, JSON.stringify({ ...old, id, redirectUri: "https://old.example/cb" }));
    }
    const html = await home(user);
    expect(html.match(/value="old-client"/g)).toHaveLength(1);
    expect(html).toContain("<strong>old.example</strong>");
    await postForm("/apps/disconnect", { client_id: "old-client" }, { Cookie: user.cookie });
    expect(await grantKeys(user)).toEqual([]);
  });

  it("reads every page of grants", async () => {
    const grant = (id: string) => ({ id, clientId: `client-${id}`, userId: "u", scope: ["tv"], metadata: undefined, createdAt: 1 });
    const revoked: string[] = [];
    const oauth = {
      listUserGrants: async (_: string, o?: { cursor?: string }) => (o?.cursor ? { items: [grant("b")] } : { items: [grant("a")], cursor: "2" }),
      revokeGrant: async (id: string) => void revoked.push(id),
    } as unknown as OAuthHelpers;
    expect((await connectedApps(oauth, "u")).map((a) => a.clientId)).toEqual(["client-a", "client-b"]);
    await revokeGrants(oauth, "u");
    expect(revoked).toEqual(["a", "b"]);
  });

  it("never touches another user's grants, and refuses cross-site and signed-out requests", async () => {
    const [sam, eve] = [await createUser("Sam"), await createUser("Eve")];
    const t = await getAccessToken(sam);
    const fields = { client_id: t.client_id };
    await postForm("/apps/disconnect", fields, { Cookie: eve.cookie });
    expect((await postForm("/apps/disconnect", fields, { Cookie: sam.cookie, Origin: "https://evil.example" })).status).toBe(403);
    expect((await postForm("/apps/disconnect", fields)).status).toBe(401);
    expect(await status(t.access_token)).toBe(200);
    expect(await home(eve)).not.toContain(t.client_id);
  });
});

describe("sign out everywhere", () => {
  it("ends the user's sessions and grants only", async () => {
    const [sam, eve] = [await createUser("Sam"), await createUser("Eve")];
    const [samApp, eveApp] = [await getAccessToken(sam), await getAccessToken(eve)];
    expect((await postForm("/signout/everywhere", {}, { Cookie: sam.cookie, Origin: "https://evil.example" })).status).toBe(403);
    const res = await postForm("/signout/everywhere", {}, { Cookie: sam.cookie });
    expect(res.status).toBe(303);
    expect(res.headers.getSetCookie()[0]).toMatch(/^__Host-session=; .*Max-Age=0/);
    expect(await count("sessions", sam)).toBe(0);
    expect(await status(samApp.access_token)).toBe(401);
    expect(await count("users", sam)).toBe(1);
    expect(await count("sessions", eve)).toBe(1);
    expect(await status(eveApp.access_token)).toBe(200);
  });
});

describe("delete account", () => {
  it("removes the user's rows, grants and TVs", async () => {
    const [sam, eve] = [await createUser("Sam"), await createUser("Eve")];
    const [app, tv, eveTv] = [await getAccessToken(sam), await pairTv(sam), await pairTv(eve)];
    const fake = await connectTv(tv);
    await env.DB.batch([
      env.DB.prepare("INSERT INTO passkeys (id, user_id, public_key, created_at) VALUES ('pk-del', ?, x'01', 0)").bind(sam.id),
      env.DB.prepare("INSERT INTO webauthn_challenges (id_hash, kind, challenge, user_id, expires_at) VALUES ('ch-del', 'add', 'c', ?, ?)").bind(sam.id, Date.now() + 60_000),
    ]);
    const res = await postForm("/account/delete", {}, { Cookie: sam.cookie });
    expect(res.status).toBe(200);
    expect(await res.text()).toContain("Account deleted");
    expect(res.headers.getSetCookie()[0]).toMatch(/^__Host-session=; .*Max-Age=0/);
    for (const table of ["users", "passkeys", "sessions", "user_tvs", "webauthn_challenges"]) expect(await count(table, sam)).toBe(0);
    expect(await env.DB.prepare("SELECT 1 FROM tvs WHERE tv_id = ?").bind(tv.tvId).first()).toBeNull();
    expect((await fake.closed).code).toBe(4401);
    expect(await grantKeys(sam)).toEqual([]);
    expect(await status(app.access_token)).toBe(401);
    expect(await count("users", eve)).toBe(1);
    expect(await env.DB.prepare("SELECT 1 FROM tvs WHERE tv_id = ?").bind(eveTv.tvId).first()).not.toBeNull();
  });

  it("refuses a sign-in older than 10 minutes, offering to sign in again, and cross-site requests", async () => {
    const user = await createUser();
    const app = await getAccessToken(user);
    expect((await postForm("/account/delete", {}, { Cookie: user.cookie, Origin: "https://evil.example" })).status).toBe(403);
    await env.DB.prepare("UPDATE sessions SET created_at = created_at - 601000 WHERE user_id = ?").bind(user.id).run();
    const stale = await postForm("/account/delete", {}, { Cookie: user.cookie });
    expect(stale.status).toBe(403);
    expect(await stale.text()).toContain('data-action="login" data-next="/"');
    expect(await count("users", user)).toBe(1);
    expect(await status(app.access_token)).toBe(200);
  });
});
