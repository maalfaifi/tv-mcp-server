import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import { normalizeUserCode } from "../src/pairing";
import { USER_CODE_ALPHABET } from "../src/util";
import { sha256Hex } from "../src/util";
import { connectTv, createUser, fetchRelay, pairTv, pollToken, postForm, postJson, tvInit } from "./helpers";

describe("POST /tv/init", () => {
  it("returns a device code, a user code and the verification URIs", async () => {
    const init = await tvInit();
    expect(init.device_code).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(init.user_code).toMatch(new RegExp(`^[${USER_CODE_ALPHABET}]{4}-[${USER_CODE_ALPHABET}]{4}$`));
    expect(init.verification_uri).toBe("https://relay.example/pair");
    expect(init.verification_uri_complete).toBe(`https://relay.example/pair?code=${init.user_code.replace("-", "")}`);
    expect(init.expires_in).toBe(600);
    expect(init.interval).toBe(3);
    // Only the hash of the device code is stored.
    const row = await env.DB.prepare("SELECT user_code FROM pairings WHERE device_code_hash = ?").bind(await sha256Hex(init.device_code)).first();
    expect(row).toEqual({ user_code: init.user_code.replace("-", "") });
  });

  it("is rate-limited per IP", async () => {
    const statuses: number[] = [];
    for (let i = 0; i < 11; i++) {
      const res = await postJson("/tv/init", { model: "x" }, { "CF-Connecting-IP": "203.0.113.9" });
      statuses.push(res.status);
    }
    expect(statuses.slice(0, 10).every((s) => s === 200)).toBe(true);
    expect(statuses[10]).toBe(429);
    const last = await postJson("/tv/init", {}, { "CF-Connecting-IP": "203.0.113.9" });
    expect(await last.json()).toEqual({ error: "slow_down", error_description: expect.any(String) });
  });
});

describe("user codes", () => {
  it("accept any case and dashes", () => {
    expect(normalizeUserCode("bcdf-ghjk")).toBe("BCDFGHJK");
    expect(normalizeUserCode(" BCDF GHJK ")).toBe("BCDFGHJK");
    expect(normalizeUserCode("BCDF-GHJA")).toBeNull(); // A is not in the alphabet
    expect(normalizeUserCode("BCDFGHJ")).toBeNull();
  });
});

describe("POST /tv/token", () => {
  it("pending, then slow_down when polled too fast (interval + 5 s)", async () => {
    const init = await tvInit();
    const first = await postJson("/tv/token", { device_code: init.device_code });
    expect(first.status).toBe(400);
    expect(await first.json()).toEqual({ error: "authorization_pending" });
    const fast = await postJson("/tv/token", { device_code: init.device_code });
    expect(await fast.json()).toEqual({ error: "slow_down" });
    const row = await env.DB.prepare("SELECT interval_s FROM pairings WHERE device_code_hash = ?")
      .bind(await sha256Hex(init.device_code))
      .first<number>("interval_s");
    expect(row).toBe(8);
  });

  it("happy path: approve on /pair, then credentials once, then expired_token", async () => {
    const user = await createUser("Sam");
    const init = await tvInit();
    const approve = await postForm("/pair", { code: init.user_code.toLowerCase(), name: "Living Room", decision: "approve" }, { Cookie: user.cookie });
    expect(approve.status).toBe(200);
    const res = await pollToken(init.device_code);
    expect(res.status).toBe(200);
    const body = await res.json<Record<string, string>>();
    expect(body.tv_id).toMatch(/^tv_[a-z2-7]{26}$/);
    expect(body.device_secret).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(body).toMatchObject({ name: "Living Room", account_label: "Sam" });
    // Stored: the hash only, the link with its slug.
    const tv = await env.DB.prepare("SELECT * FROM tvs WHERE tv_id = ?").bind(body.tv_id).first<Record<string, unknown>>();
    expect(tv?.secret_hash).toBe(await sha256Hex(body.device_secret!));
    expect(tv?.model).toBe("MiTV-MOOQ0");
    const link = await env.DB.prepare("SELECT slug FROM user_tvs WHERE tv_id = ?").bind(body.tv_id).first<string>("slug");
    expect(link).toBe("living_room");
    // One time only.
    const again = await pollToken(init.device_code);
    expect(await again.json()).toEqual({ error: "expired_token" });
  });

  it("expired_token after 10 minutes, and for unknown codes", async () => {
    const init = await tvInit();
    await env.DB.prepare("UPDATE pairings SET expires_at = ? WHERE device_code_hash = ?").bind(Date.now() - 1, await sha256Hex(init.device_code)).run();
    expect(await (await pollToken(init.device_code)).json()).toEqual({ error: "expired_token" });
    expect(await (await pollToken("x".repeat(43))).json()).toEqual({ error: "expired_token" });
  });

  it("access_denied when the user denies", async () => {
    const user = await createUser();
    const init = await tvInit();
    const deny = await postForm("/pair", { code: init.user_code, decision: "deny" }, { Cookie: user.cookie });
    expect(deny.status).toBe(200);
    expect(await (await pollToken(init.device_code)).json()).toEqual({ error: "access_denied" });
    expect(await (await pollToken(init.device_code)).json()).toEqual({ error: "expired_token" });
  });

  it("gives a second TV with the same name a distinct slug", async () => {
    const user = await createUser();
    await pairTv(user, "Living Room");
    const second = await pairTv(user, "Living Room");
    const slug = await env.DB.prepare("SELECT slug FROM user_tvs WHERE tv_id = ?").bind(second.tvId).first<string>("slug");
    expect(slug).toBe("living_room_2");
  });
});

describe("/pair page", () => {
  it("asks to sign in when signed out", async () => {
    const res = await fetchRelay("/pair?code=BCDFGHJK");
    expect(res.status).toBe(200);
    expect(await res.text()).toContain("Sign in with a passkey");
  });

  it("shows the code, the model and a name field", async () => {
    const user = await createUser();
    const init = await tvInit();
    const res = await fetchRelay(`/pair?code=${init.user_code.replace("-", "")}`, { headers: { Cookie: user.cookie } });
    const html = await res.text();
    expect(res.status).toBe(200);
    expect(html).toContain(init.user_code);
    expect(html).toContain("MiTV-MOOQ0");
    expect(html).toContain('name="name"');
    expect(res.headers.get("Content-Security-Policy")).toContain("frame-ancestors 'none'");
    expect(res.headers.get("Referrer-Policy")).toBe("same-origin");
  });

  it("limits wrong codes per user (guessing)", async () => {
    const user = await createUser();
    const init = await tvInit();
    for (let i = 0; i < 10; i++) {
      const res = await fetchRelay("/pair?code=BBBB-BBBB", { headers: { Cookie: user.cookie } });
      expect(res.status).toBe(404);
    }
    // Now even the right code is refused for a while.
    const res = await postForm("/pair", { code: init.user_code, name: "TV", decision: "approve" }, { Cookie: user.cookie });
    expect(res.status).toBe(429);
    // Another user is not affected.
    const other = await createUser("Alex");
    const ok = await postForm("/pair", { code: init.user_code, name: "TV", decision: "approve" }, { Cookie: other.cookie });
    expect(ok.status).toBe(200);
  });

  it("refuses a cross-site approval (Origin check)", async () => {
    const user = await createUser();
    const init = await tvInit();
    const evil = await postForm("/pair", { code: init.user_code, name: "TV", decision: "approve" }, { Cookie: user.cookie, Origin: "https://evil.example" });
    expect(evil.status).toBe(403);
    const none = await fetchRelay("/pair", {
      method: "POST",
      headers: { Cookie: user.cookie, "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ code: init.user_code, name: "TV", decision: "approve" }).toString(),
    });
    expect(none.status).toBe(403);
    expect(await (await pollToken(init.device_code)).json()).toEqual({ error: "authorization_pending" });
  });

  it("escapes the TV name in the account page", async () => {
    const user = await createUser();
    await pairTv(user, `<script>alert(1)</script>`);
    const html = await (await fetchRelay("/", { headers: { Cookie: user.cookie } })).text();
    expect(html).not.toContain("<script>alert(1)</script>");
    expect(html).toContain("&#60;script&#62;alert(1)&#60;/script&#62;");
  });
});

describe("TV authentication", () => {
  it("rejects bad secrets and unknown TVs with 401 before the upgrade", async () => {
    const user = await createUser();
    const tv = await pairTv(user);
    const bad = await fetchRelay("/tv/connect", { headers: { Upgrade: "websocket", Authorization: `Bearer ${tv.tvId}.${"A".repeat(43)}` } });
    expect(bad.status).toBe(401);
    const unknown = await fetchRelay("/tv/connect", { headers: { Upgrade: "websocket", Authorization: `Bearer tv_${"a".repeat(26)}.${tv.secret}` } });
    expect(unknown.status).toBe(401);
    const missing = await fetchRelay("/tv/connect", { headers: { Upgrade: "websocket" } });
    expect(missing.status).toBe(401);
    const unpairBad = await fetchRelay("/tv/unpair", { method: "POST", headers: { Authorization: `Bearer ${tv.tvId}.${"A".repeat(43)}` } });
    expect(unpairBad.status).toBe(401);
  });

  it("POST /tv/unpair deletes the TV and closes its socket with 4401", async () => {
    const user = await createUser();
    const tv = await pairTv(user);
    const fake = await connectTv(tv);
    const res = await fetchRelay("/tv/unpair", { method: "POST", headers: { Authorization: `Bearer ${tv.tvId}.${tv.secret}` } });
    expect(res.status).toBe(204);
    expect((await fake.closed).code).toBe(4401);
    expect(fake.received).toContainEqual({ type: "unpaired" });
    expect(await env.DB.prepare("SELECT 1 FROM tvs WHERE tv_id = ?").bind(tv.tvId).first()).toBeNull();
    const again = await fetchRelay("/tv/connect", { headers: { Upgrade: "websocket", Authorization: `Bearer ${tv.tvId}.${tv.secret}` } });
    expect(again.status).toBe(401);
  });
});
