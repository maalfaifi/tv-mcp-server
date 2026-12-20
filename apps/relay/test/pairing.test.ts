import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import { APPROVAL_FAILURE_LIMIT, normalizeUserCode } from "../src/pairing";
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

  it("polls slowly after the first 3 codes of the day from one IP", async () => {
    const intervals: unknown[] = [];
    for (let i = 0; i < 5; i++) {
      const res = await postJson("/tv/init", {}, { "CF-Connecting-IP": "203.0.113.30" });
      intervals.push((await res.json<{ interval: number }>()).interval);
    }
    expect(intervals).toEqual([3, 3, 3, 60, 60]);
    const other = await postJson("/tv/init", {}, { "CF-Connecting-IP": "203.0.113.31" });
    expect((await other.json<{ interval: number }>()).interval).toBe(3);
  });

  it("refuses a slow code still unapproved after 9 minutes, and only that", async () => {
    const age = async (deviceCode: string, ms: number) =>
      env.DB.prepare("UPDATE pairings SET created_at = created_at - ? WHERE device_code_hash = ?").bind(ms, await sha256Hex(deviceCode)).run();
    const init = async (ip: string) => (await postJson("/tv/init", {}, { "CF-Connecting-IP": ip })).json<{ device_code: string; user_code: string }>();
    for (let i = 0; i < 3; i++) await init("203.0.113.40");
    const slow = await init("203.0.113.40");
    await age(slow.device_code, 539_000);
    expect(await (await pollToken(slow.device_code)).json()).toEqual({ error: "authorization_pending" });
    await age(slow.device_code, 1_000);
    expect(await (await pollToken(slow.device_code)).json()).toEqual({ error: "access_denied" });
    expect(await env.DB.prepare("SELECT 1 FROM pairings WHERE device_code_hash = ?").bind(await sha256Hex(slow.device_code)).first()).toBeNull();
    // A fast code of the same age keeps waiting.
    const fast = await init("203.0.113.41");
    await age(fast.device_code, 540_000);
    expect(await (await pollToken(fast.device_code)).json()).toEqual({ error: "authorization_pending" });
    // An approved slow code still pairs.
    const user = await createUser();
    const approved = await init("203.0.113.40");
    await age(approved.device_code, 540_000);
    expect((await postForm("/pair", { code: approved.user_code, name: "Den", decision: "approve" }, { Cookie: user.cookie })).status).toBe(200);
    expect(await (await pollToken(approved.device_code)).json()).toMatchObject({ name: "Den" });
  });

  it("answers polls faster than a slow code's interval with slow_down", async () => {
    for (let i = 0; i < 3; i++) await postJson("/tv/init", {}, { "CF-Connecting-IP": "203.0.113.32" });
    const init = await (await postJson("/tv/init", {}, { "CF-Connecting-IP": "203.0.113.32" })).json<{ device_code: string }>();
    expect(await (await postJson("/tv/token", { device_code: init.device_code })).json()).toEqual({ error: "authorization_pending" });
    expect(await (await postJson("/tv/token", { device_code: init.device_code })).json()).toEqual({ error: "slow_down" });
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
  /** The QR code's link, followed as a browser does. Returns the final path and page, and every text received. */
  async function scanQr(userCode: string, cookie = ""): Promise<{ path: string; html: string; received: string }> {
    const redirect = await fetchRelay(`/pair?code=${userCode.replace("-", "")}`, { headers: { Cookie: cookie }, redirect: "manual" });
    expect(redirect.status).toBe(303);
    const path = redirect.headers.get("Location")!;
    const res = await fetchRelay(path, { headers: { Cookie: cookie } });
    expect(res.status).toBe(200);
    const html = await res.text();
    return { path, html, received: [JSON.stringify([...redirect.headers]), await redirect.text(), JSON.stringify([...res.headers]), html].join("\n") };
  }
  const halves = (userCode: string) => userCode.split("-") as [string, string];
  /** Valid letters that differ from `last`. */
  const wrong = (last: string) => (last === "BBBB" ? "CCCC" : "BBBB");

  it("a code from the URL: shows the first half, never gives away the second", async () => {
    const user = await createUser();
    const init = await tvInit();
    const [first, last] = halves(init.user_code);
    const { path, html, received } = await scanQr(init.user_code, user.cookie);
    expect(path).toBe(`/pair?first=${first}`);
    expect(html).toContain(`${first}-····`);
    expect(html).toContain('name="last"');
    expect(html).not.toContain("decision");
    expect(received).not.toContain(last);
    // A link cannot fill in the second half either, and a bad code opens the plain form.
    const prefilled = await (await fetchRelay(`/pair?first=${first}&last=${last}`, { headers: { Cookie: user.cookie } })).text();
    expect(prefilled).not.toContain(last);
    const bad = await fetchRelay("/pair?code=%22%3E%3Cb%3E", { headers: { Cookie: user.cookie }, redirect: "manual" });
    expect(bad.headers.get("Location")).toBe("/pair");
    expect(await (await fetchRelay("/pair?first=%22%3E%3Cb%3E", { headers: { Cookie: user.cookie } })).text()).toContain('name="code"');
  });

  it("right last letters lead to the review: model, age, warning, then Link", async () => {
    const user = await createUser();
    const init = await tvInit();
    const [first, last] = halves(init.user_code);
    await env.DB.prepare("UPDATE pairings SET created_at = created_at - 190000 WHERE user_code = ?").bind(first + last).run();
    const res = await postForm("/pair", { first, last: last.toLowerCase() }, { Cookie: user.cookie });
    const html = await res.text();
    expect(res.status).toBe(200);
    for (const s of [init.user_code, "MiTV-MOOQ0", "3 min ago", "looking at right now", "someone sent you this link or code", 'name="name"', 'value="deny"']) {
      expect(html).toContain(s);
    }
    expect(res.headers.get("Content-Security-Policy")).toContain("frame-ancestors 'none'");
    expect(res.headers.get("Referrer-Policy")).toBe("same-origin");
    // Reviewing links nothing yet.
    expect(await (await pollToken(init.device_code)).json()).toEqual({ error: "authorization_pending" });
    const code = /name="code" value="([^"]+)"/.exec(html)![1]!;
    expect((await postForm("/pair", { code, name: "Den", decision: "approve" }, { Cookie: user.cookie })).status).toBe(200);
    expect(await (await pollToken(init.device_code)).json()).toMatchObject({ name: "Den" });
  });

  it("typing the whole code by hand leads to the same review; Not my TV denies", async () => {
    const user = await createUser();
    const res = await postJson("/tv/init", {}, { "CF-Connecting-IP": "203.0.113.20" });
    const init = await res.json<{ user_code: string; device_code: string }>();
    expect(await (await fetchRelay("/pair", { headers: { Cookie: user.cookie } })).text()).toContain('name="code"');
    const html = await (await postForm("/pair", { code: init.user_code.toLowerCase() }, { Cookie: user.cookie })).text();
    expect(html).toContain("Unknown model");
    expect(html).toContain("less than a minute ago");
    const deny = await postForm("/pair", { code: init.user_code, name: "", decision: "deny" }, { Cookie: user.cookie });
    expect(await deny.text()).toContain("The TV was not linked.");
    expect(await (await pollToken(init.device_code)).json()).toEqual({ error: "access_denied" });
  });

  it("keeps the first half through sign-in (the page reloads itself)", async () => {
    const init = await tvInit();
    const [first, last] = halves(init.user_code);
    const signedOut = await scanQr(init.user_code);
    expect(signedOut.html).toContain("Sign in with a passkey");
    expect(signedOut.received).not.toContain(last);
    const user = await createUser();
    const reloaded = await (await fetchRelay(signedOut.path, { headers: { Cookie: user.cookie } })).text();
    expect(reloaded).toContain(`${first}-····`);
    expect((await postForm("/pair", { first, last }, { Cookie: user.cookie })).status).toBe(200);
  });

  it("wrong last letters: an error that gives nothing away, counted against the failure limit", async () => {
    const user = await createUser();
    const init = await tvInit();
    const [first, last] = halves(init.user_code);
    for (let i = 0; i < APPROVAL_FAILURE_LIMIT.count; i++) {
      const res = await postForm("/pair", { first, last: wrong(last) }, { Cookie: user.cookie });
      expect(res.status).toBe(404);
      const html = await res.text();
      expect(html).toContain(`${first}-····`);
      expect(html).not.toContain(last);
    }
    const right = await postForm("/pair", { first, last }, { Cookie: user.cookie });
    expect(right.status).toBe(429);
    expect(await right.text()).toContain("Too many wrong codes");
  });

  it("limits wrong codes per user (guessing); opening links does not count", async () => {
    const user = await createUser();
    const init = await tvInit();
    for (let i = 0; i < 11; i++) await scanQr("BBBB-BBBB", user.cookie);
    for (let i = 0; i < APPROVAL_FAILURE_LIMIT.count; i++) {
      expect((await postForm("/pair", { code: "BBBB-BBBB" }, { Cookie: user.cookie })).status).toBe(404);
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
