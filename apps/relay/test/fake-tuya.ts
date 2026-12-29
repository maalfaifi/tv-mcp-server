// A fake Tuya cloud with one IR hub: a set-top box, a TV and an air conditioner.
import { createHash, createHmac } from "node:crypto";

export const ACCESS_ID = "testaccessid0123456";
export const SECRET = "testsecret0123456789abcdefABCDEF";
export const KEYS = { region: "eu" as const, accessId: ACCESS_ID, secret: SECRET };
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
export class FakeTuya {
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
