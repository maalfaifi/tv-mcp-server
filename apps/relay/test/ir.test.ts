import { env } from "cloudflare:workers";
import { createHash, createHmac } from "node:crypto";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { findKey, norm, PRESS_GAP_MS } from "../src/ir";
import { canonicalUrl, forgetTokens, sign, stringToSign } from "../src/tuya";
import { getTuyaLink, openSecret, saveTuyaLink, sealSecret } from "../src/tuya-link";
import { createUser, fetchRelay, getAccessToken, mcp, postForm } from "./helpers";

type Rpc = { result?: any; error?: { code: number; message: string } };
const rpc = async (res: Response) => {
  expect(res.status).toBe(200);
  return res.json<Rpc>();
};

const ACCESS_ID = "testaccessid0123456";
const SECRET = "testsecret0123456789abcdefABCDEF";
const KEYS = { region: "eu" as const, accessId: ACCESS_ID, secret: SECRET };
const HOST = "https://openapi.tuyaeu.com";

const LEARNED: Record<number, [string, string]> = {
  1: ["power", "c0de01"],
  50: ["volume_up", "c0de50"],
  51: ["volume_down", "c0de51"],
  56: ["0", "c0de56"],
  61: ["1", "c0de61"],
  66: ["2", "c0de66"],
};

/** A fake Tuya cloud: checks every signature the way Tuya documents it, with Node's crypto, and records what is sent. */
class FakeTuya {
  sent: { path: string; body: any }[] = [];
  tokens = 0;
  offline = false;
  expireNext = false;
  hubs = [{ id: "hub1", name: "Smart IR", customName: "", category: "wnykq", isOnline: true }];

  answer(result: unknown): Response {
    return Response.json({ success: true, result, t: Date.now() });
  }
  fail(code: number, msg: string): Response {
    return Response.json({ success: false, code, msg, t: Date.now() });
  }

  handle = async (input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
    const req = new Request(input, init);
    const url = new URL(req.url);
    if (url.origin !== HOST) throw new Error(`unexpected fetch ${req.url}`);
    const body = req.method === "POST" ? await req.text() : "";
    const h = (n: string) => req.headers.get(n) ?? "";
    const sorted = [...url.searchParams.keys()].sort().map((k) => `${k}=${url.searchParams.get(k)}`).join("&");
    const signed = `${req.method}\n${createHash("sha256").update(body).digest("hex")}\n\n${url.pathname}${sorted ? `?${sorted}` : ""}`;
    const expected = createHmac("sha256", SECRET).update(h("client_id") + h("access_token") + h("t") + signed).digest("hex").toUpperCase();
    if (h("client_id") !== ACCESS_ID || h("sign_method") !== "HMAC-SHA256" || h("sign") !== expected) return this.fail(1004, "sign invalid");
    if (url.pathname === "/v1.0/token") {
      if (url.searchParams.get("grant_type") !== "1" || h("access_token")) return this.fail(1100, "bad token request");
      this.tokens++;
      return this.answer({ access_token: `tok${this.tokens}`, expire_time: 7200, uid: "u" });
    }
    if (!h("access_token").startsWith("tok")) return this.fail(1010, "token invalid");
    if (this.expireNext) {
      this.expireNext = false;
      return this.fail(1010, "token invalid");
    }
    const p = url.pathname;
    if (p === "/v2.0/cloud/thing/device") return this.answer(url.searchParams.get("categories") === "wnykq" ? this.hubs : []);
    if (p === "/v2.0/infrareds/hub1/remotes") {
      return this.answer([
        { remote_id: "stb1", remote_name: "Set-top Box", category_id: 1, brand_id: 999999, brand_name: "Other", remote_index: 0 },
        { remote_id: "tv1", remote_name: "TCL TV", category_id: 2, brand_id: 27, brand_name: "TCL", remote_index: 1152 },
        { remote_id: "ac1", remote_name: "Air", category_id: 5, brand_id: 32, brand_name: "LG", remote_index: 2847 },
      ]);
    }
    if (p === "/v2.0/infrareds/hub1/remotes/stb1/keys") {
      return this.answer({ category_id: 1, brand_id: 999999, key_list: Object.entries(LEARNED).map(([id, [key]]) => ({ key, key_id: Number(id), key_name: key, standard_key: false })) });
    }
    if (p === "/v2.0/infrareds/hub1/remotes/tv1/keys") {
      return this.answer({
        category_id: 2,
        brand_id: 27,
        remote_index: 1152,
        key_list: [
          { key: "Power", key_id: 1, key_name: "On/Off", standard_key: true },
          { key: "Volume+", key_id: 50, key_name: "Volume Up", standard_key: true },
          { key: "OK", key_id: 42, key_name: "OK", standard_key: true },
          { key: "input", key_id: 111, key_name: "input", standard_key: false },
          { key: "timing", key_id: 23, key_name: "timing", standard_key: false },
        ],
      });
    }
    if (p === "/v2.0/infrareds/hub1/remotes/ac1/keys") {
      const temps = [18, 24, 30].map((temp) => ({ temp, fan_list: [{ fan: 0 }, { fan: 1 }, { fan: 2 }, { fan: 3 }] }));
      return this.answer({ category_id: 5, brand_id: 32, key_list: [{ key: "PowerOn", key_id: 0 }], key_range: [0, 1, 2].map((mode) => ({ mode, temp_list: temps })) });
    }
    if (p === "/v2.0/infrareds/hub1/remotes/ac1/ac/status") return this.answer({ power: "1", mode: "0", temp: "24", wind: "0", remote_id: "ac1" });
    if (p.endsWith("/learning-codes") && req.method === "GET") {
      if (p.includes("/stb1/")) return this.answer(Object.entries(LEARNED).map(([id, [key, code]]) => ({ id: Number(id), key, key_name: key, code, learn_id: 1, remote_id: "stb1" })));
      return this.answer([]);
    }
    if (req.method === "POST") {
      if (this.offline) return this.fail(30003, "设备离线");
      this.sent.push({ path: p, body: JSON.parse(body) });
      return this.answer(true);
    }
    return this.fail(1108, `uri path invalid ${p}`);
  };
}

let tuya: FakeTuya;

beforeEach(() => {
  tuya = new FakeTuya();
  forgetTokens();
  PRESS_GAP_MS.value = 0;
  vi.spyOn(globalThis, "fetch").mockImplementation(tuya.handle as typeof fetch);
});

afterEach(() => {
  vi.restoreAllMocks();
});

async function linkedUser() {
  const user = await createUser();
  await saveTuyaLink(env, user.id, KEYS);
  const { access_token } = await getAccessToken(user);
  return { ...user, token: access_token };
}

const call = async (token: string, name: string, args: Record<string, unknown> = {}) => (await rpc(await mcp(token, "tools/call", { name, arguments: args }))).result;

describe("Tuya request signing", () => {
  it("sorts the query and signs like Node's HMAC", async () => {
    expect(canonicalUrl("/v2.0/cloud/thing/device", { page_size: 20, categories: "wnykq" })).toBe("/v2.0/cloud/thing/device?categories=wnykq&page_size=20");
    const toSign = await stringToSign("GET", "/v1.0/token?grant_type=1", "");
    expect(toSign).toBe("GET\ne3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855\n\n/v1.0/token?grant_type=1");
    const expected = createHmac("sha256", SECRET).update(`${ACCESS_ID}tok1588925778000${toSign}`).digest("hex").toUpperCase();
    expect(await sign(KEYS, "1588925778000", toSign, "tok")).toBe(expected);
  });
});

describe("sealed Tuya secret", () => {
  it("opens only for the same user, Access ID and key", async () => {
    const sealed = await sealSecret(env, "usr_a", ACCESS_ID, SECRET);
    expect(sealed).not.toContain(SECRET);
    expect(await openSecret(env, "usr_a", ACCESS_ID, sealed)).toBe(SECRET);
    expect(await openSecret(env, "usr_b", ACCESS_ID, sealed)).toBeNull();
    expect(await openSecret(env, "usr_a", "otheraccessid0000000", sealed)).toBeNull();
    expect(await openSecret({ TUYA_KEY_SECRET: "another-sealing-key-0123456789" }, "usr_a", ACCESS_ID, sealed)).toBeNull();
  });
});

describe("account page: IR remotes", () => {
  it("links after Tuya accepts the keys, stores the secret sealed, shows only a masked id, and unlinks", async () => {
    const user = await createUser();
    const before = await (await fetchRelay("/", { headers: { Cookie: user.cookie } })).text();
    expect(before).toContain('href="#ir"');
    expect(before).toContain('action="/ir/link"');
    const res = await postForm("/ir/link", { region: "eu", access_id: ACCESS_ID, access_secret: SECRET }, { Cookie: user.cookie });
    expect(res.status).toBe(303);
    expect(res.headers.get("Location")).toBe("/#ir");
    const row = await env.DB.prepare("SELECT * FROM tuya_links WHERE user_id = ?").bind(user.id).first<Record<string, string>>();
    expect(row?.access_id).toBe(ACCESS_ID);
    expect(JSON.stringify(row)).not.toContain(SECRET);
    const after = await (await fetchRelay("/", { headers: { Cookie: user.cookie } })).text();
    expect(after).toContain("test…3456");
    expect(after).not.toContain(SECRET);
    expect(after).not.toContain(ACCESS_ID);
    expect((await postForm("/ir/unlink", {}, { Cookie: user.cookie })).status).toBe(303);
    expect(await getTuyaLink(env.DB, user.id)).toBeNull();
  });

  it("saves nothing for bad input, keys Tuya refuses, a project without a hub, or another site", async () => {
    const user = await createUser();
    const tryLink = (fields: Record<string, string>, headers: Record<string, string> = {}) => postForm("/ir/link", fields, { Cookie: user.cookie, ...headers });
    expect((await tryLink({ region: "mars", access_id: ACCESS_ID, access_secret: SECRET })).status).toBe(400);
    expect((await tryLink({ region: "eu", access_id: ACCESS_ID, access_secret: "short" })).status).toBe(400);
    const refused = await tryLink({ region: "eu", access_id: ACCESS_ID, access_secret: "wrongsecret0123456789abcdefABCDE" });
    expect(refused.status).toBe(400);
    expect(await refused.text()).toContain("sign invalid");
    tuya.hubs = [];
    expect(await (await tryLink({ region: "eu", access_id: ACCESS_ID, access_secret: SECRET })).text()).toContain("no IR hub");
    tuya.hubs = new FakeTuya().hubs;
    expect((await tryLink({ region: "eu", access_id: ACCESS_ID, access_secret: SECRET }, { Origin: "https://evil.example" })).status).toBe(403);
    expect(await getTuyaLink(env.DB, user.id)).toBeNull();
  });

  it("deleting the account deletes the link", async () => {
    const user = await createUser();
    await saveTuyaLink(env, user.id, KEYS);
    await env.DB.prepare("DELETE FROM users WHERE id = ?").bind(user.id).run();
    expect(await env.DB.prepare("SELECT COUNT(*) AS n FROM tuya_links WHERE user_id = ?").bind(user.id).first("n")).toBe(0);
  });
});

describe("IR tools", () => {
  it("are listed only to accounts with a linked Tuya project", async () => {
    const plain = await getAccessToken(await createUser());
    const names = (r: Rpc) => (r.result.tools as { name: string }[]).map((t) => t.name);
    expect(names(await rpc(await mcp(plain.access_token, "tools/list")))).not.toContain("ir_send");
    const user = await linkedUser();
    const listed = names(await rpc(await mcp(user.token, "tools/list")));
    expect(listed.slice(-4)).toEqual(["ir_remotes", "ir_send", "ir_channel", "ir_ac"]);
    const unlinked = await call(plain.access_token, "ir_send", { key: "power" });
    expect(unlinked.structuredContent.error.code).toBe("ir-not-linked");
  });

  it("ir_remotes lists hubs, remotes, keys and the air conditioner's range and last state", async () => {
    const user = await linkedUser();
    const r = await call(user.token, "ir_remotes");
    expect(r.isError).toBeUndefined();
    const text = r.content[0].text as string;
    expect(text).toContain("Hub Smart IR: online");
    expect(text).toContain("Set-top Box (set-top box, learned): keys power, volume_up, volume_down, 0, 1, 2");
    expect(text).toContain("TCL TV (TV, TCL): keys power, volume_up, ok, input, timing");
    expect(text).toContain("Air (air conditioner, LG): use ir_ac; modes cool, heat, auto; 18-30 °C; fan auto, low, medium, high. Last sent: on, cool, 24 °C, fan auto");
    expect(r.structuredContent.remotes).toHaveLength(3);
  });

  it("ir_send sends learned codes as learned, library keys by key id, and refuses unknown keys and the AC", async () => {
    const user = await linkedUser();
    const a = await call(user.token, "ir_send", { remote: "set-top box", key: "Volume+", times: 2 });
    expect(a.structuredContent).toMatchObject({ remote: "Set-top Box", key: "volume_up", times: 2, sent: true });
    expect(tuya.sent).toEqual([
      { path: "/v2.0/infrareds/hub1/remotes/stb1/learning-codes", body: { code: "c0de50" } },
      { path: "/v2.0/infrareds/hub1/remotes/stb1/learning-codes", body: { code: "c0de50" } },
    ]);
    tuya.sent = [];
    await call(user.token, "ir_send", { remote: "tcl tv", key: "volume up" });
    await call(user.token, "ir_send", { remote: "TCL", key: "enter" });
    expect(tuya.sent).toEqual([
      { path: "/v2.0/infrareds/hub1/remotes/tv1/raw/command", body: { category_id: 2, key_id: 50, key: "Volume+" } },
      { path: "/v2.0/infrareds/hub1/remotes/tv1/raw/command", body: { category_id: 2, key_id: 42, key: "OK" } },
    ]);
    const unknown = await call(user.token, "ir_send", { remote: "TCL TV", key: "netflix" });
    expect(unknown.structuredContent.error).toMatchObject({ code: "ir-unknown-key", details: { keys: ["power", "volume_up", "ok", "input", "timing"] } });
    expect((await call(user.token, "ir_send", { remote: "Air", key: "power" })).structuredContent.error.code).toBe("ir-use-ac");
    expect((await call(user.token, "ir_send", { key: "power" })).structuredContent.error.code).toBe("ir-unknown-remote");
  });

  it("ir_channel types the digits on the only set-top box", async () => {
    const user = await linkedUser();
    const r = await call(user.token, "ir_channel", { number: "101" });
    expect(r.structuredContent).toMatchObject({ remote: "Set-top Box", number: "101", sent: true });
    expect(tuya.sent.map((s) => s.body.code)).toEqual(["c0de61", "c0de56", "c0de61"]);
    expect((await call(user.token, "ir_channel", { number: "9" })).structuredContent.error.code).toBe("ir-unknown-key");
  });

  it("ir_ac sends the whole state; off sends power only", async () => {
    const user = await linkedUser();
    await call(user.token, "ir_ac", { power: "on", mode: "cool", temp: 22, fan: "low" });
    await call(user.token, "ir_ac", { power: "off", mode: "heat" });
    expect(tuya.sent).toEqual([
      { path: "/v2.0/infrareds/hub1/air-conditioners/ac1/scenes/command", body: { power: 1, category_id: 5, remote_index: 2847, mode: 0, temp: 22, wind: 1 } },
      { path: "/v2.0/infrareds/hub1/air-conditioners/ac1/scenes/command", body: { power: 0, category_id: 5, remote_index: 2847 } },
    ]);
    expect((await call(user.token, "ir_ac", { power: "on", temp: 40 })).structuredContent.error.code).toBe("invalid-arguments");
  });

  it("an offline hub is a retryable ir-offline error; an expired token is renewed once", async () => {
    const user = await linkedUser();
    tuya.offline = true;
    const off = await call(user.token, "ir_send", { remote: "TCL TV", key: "power" });
    expect(off.structuredContent.error).toMatchObject({ code: "ir-offline", retryable: true });
    tuya.offline = false;
    tuya.expireNext = true;
    const ok = await call(user.token, "ir_send", { remote: "TCL TV", key: "power" });
    expect(ok.structuredContent.sent).toBe(true);
    expect(tuya.tokens).toBe(2);
  });

  it("sending tools count against the Free limit; listing does not", async () => {
    const user = await linkedUser();
    await env.DB.prepare("INSERT INTO rate_limits (key, window_start, count) VALUES (?, ?, 100)").bind(`calls:${user.id}`, Date.now()).run();
    expect((await call(user.token, "ir_remotes")).isError).toBeUndefined();
    const limited = await call(user.token, "ir_send", { remote: "TCL TV", key: "power" });
    expect(limited.structuredContent.error.code).toBe("plan-limit");
    expect(tuya.sent).toEqual([]);
  });
});

describe("key names", () => {
  it("normalise the remote's own spellings", () => {
    expect(norm("Volume+")).toBe("volumeup");
    expect(norm("Channel-")).toBe("channeldown");
    expect(norm("volume_up")).toBe("volumeup");
    const keys = [{ name: "power", keyId: 1, key: "Power", label: "On/Off" }];
    expect(findKey(keys, "on/off")?.keyId).toBe(1);
    expect(findKey(keys, "POWER")?.keyId).toBe(1);
    expect(findKey(keys, "mute")).toBeNull();
  });
});
