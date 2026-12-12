// Tuya Cloud OpenAPI client: the only module that knows Tuya's addresses, request signing and message shapes (IoT Core
// device list, IR Control Hub Open Service). What the IR tools do with it: ir.ts. The user's keys: tuya-link.ts.
//
// Signing (Tuya's "new signature algorithm"): sign = upper-case hex HMAC-SHA256(secret, client_id + access_token + t +
// stringToSign), stringToSign = METHOD "\n" sha256hex(body) "\n" "\n" path[?query sorted by key]. The token request
// itself is signed without an access_token.
import { sha256Hex } from "./util";

/** Tuya's data centers; a project lives in one, the one its Smart Life account was linked in. */
export const REGIONS = {
  eu: { name: "Central Europe", host: "https://openapi.tuyaeu.com" },
  "eu-w": { name: "Western Europe", host: "https://openapi-weaz.tuyaeu.com" },
  us: { name: "Western America", host: "https://openapi.tuyaus.com" },
  "us-e": { name: "Eastern America", host: "https://openapi-ueaz.tuyaus.com" },
  cn: { name: "China", host: "https://openapi.tuyacn.com" },
  in: { name: "India", host: "https://openapi.tuyain.com" },
} as const;

export type Region = keyof typeof REGIONS;

export const isRegion = (v: unknown): v is Region => typeof v === "string" && Object.hasOwn(REGIONS, v);

/** A Tuya cloud project's keys: Access ID (client_id) and Access Secret. */
export interface TuyaKeys {
  region: Region;
  accessId: string;
  secret: string;
}

/** Tuya said no, or gave no usable answer. The message is Tuya's own (it can be Chinese) and holds no secrets. */
export class TuyaError extends Error {
  /** Tuya's error code; 0 = no usable answer (network, timeout, not JSON). */
  code: number;
  constructor(code: number, message: string) {
    super(message);
    this.code = code;
  }
}

/** Codes Tuya uses for an expired or unknown access token: get a new one and try once more. */
const TOKEN_CODES = new Set([1010, 1011]);
/** Tuya's code for a device that is not connected to its cloud. */
export const OFFLINE_CODE = 30003;
/** Tuya's code when the project may not use an API or a device (service not authorized, device read-only). */
export const PERMISSION_CODE = 1106;

const TIMEOUT_MS = 10_000;
const enc = new TextEncoder();

type Query = Record<string, string | number>;

/** `/path` plus its query sorted by key, as Tuya signs it. Values here are ids and numbers: nothing to escape. */
export function canonicalUrl(path: string, query: Query = {}): string {
  const keys = Object.keys(query).sort();
  return keys.length ? `${path}?${keys.map((k) => `${k}=${query[k]}`).join("&")}` : path;
}

export async function stringToSign(method: string, url: string, body: string): Promise<string> {
  return `${method}\n${await sha256Hex(body)}\n\n${url}`;
}

export async function sign(keys: Pick<TuyaKeys, "accessId" | "secret">, t: string, toSign: string, accessToken = ""): Promise<string> {
  const key = await crypto.subtle.importKey("raw", enc.encode(keys.secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const mac = await crypto.subtle.sign("HMAC", key, enc.encode(keys.accessId + accessToken + t + toSign));
  return [...new Uint8Array(mac)].map((b) => b.toString(16).padStart(2, "0")).join("").toUpperCase();
}

/** One signed request; returns Tuya's `result`, throws TuyaError when `success` is not true. */
async function call(keys: TuyaKeys, method: "GET" | "POST", path: string, query: Query, body: unknown, accessToken: string): Promise<unknown> {
  const url = canonicalUrl(path, query);
  const text = body === undefined ? "" : JSON.stringify(body);
  const t = String(Date.now());
  const headers: Record<string, string> = {
    client_id: keys.accessId,
    sign: await sign(keys, t, await stringToSign(method, url, text), accessToken),
    sign_method: "HMAC-SHA256",
    t,
  };
  if (accessToken) headers.access_token = accessToken;
  if (text) headers["Content-Type"] = "application/json";
  let answer: { success?: unknown; result?: unknown; code?: unknown; msg?: unknown };
  try {
    const res = await fetch(REGIONS[keys.region].host + url, {
      method,
      headers,
      body: text || undefined,
      redirect: "manual",
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
    answer = await res.json();
  } catch (e) {
    throw new TuyaError(0, `no answer from Tuya (${e instanceof Error ? e.name : "failed"})`);
  }
  if (answer?.success === true) return answer.result;
  throw new TuyaError(typeof answer?.code === "number" ? answer.code : 0, typeof answer?.msg === "string" ? answer.msg.slice(0, 200) : "unknown error");
}

/** Access tokens by project, kept by this isolate until shortly before they expire (Tuya gives 2 hours). */
const tokens = new Map<string, { token: string; expiresAt: number }>();

async function accessToken(keys: TuyaKeys, fresh = false): Promise<string> {
  const id = `${keys.region}:${keys.accessId}`;
  const cached = tokens.get(id);
  if (!fresh && cached && cached.expiresAt > Date.now()) return cached.token;
  const result = (await call(keys, "GET", "/v1.0/token", { grant_type: 1 }, undefined, "")) as { access_token?: unknown; expire_time?: unknown } | null;
  if (typeof result?.access_token !== "string") throw new TuyaError(0, "Tuya sent no access token");
  const seconds = typeof result.expire_time === "number" ? result.expire_time : 3600;
  tokens.set(id, { token: result.access_token, expiresAt: Date.now() + Math.max(60, seconds - 120) * 1000 });
  return result.access_token;
}

/** Forgets this isolate's tokens (tests; replaced keys). */
export function forgetTokens(): void {
  tokens.clear();
}

async function request<T>(keys: TuyaKeys, method: "GET" | "POST", path: string, query: Query = {}, body?: unknown): Promise<T> {
  const token = await accessToken(keys);
  try {
    return (await call(keys, method, path, query, body, token)) as T;
  } catch (e) {
    if (!(e instanceof TuyaError) || !TOKEN_CODES.has(e.code)) throw e;
    return (await call(keys, method, path, query, body, await accessToken(keys, true))) as T;
  }
}

/** Ids go into URL paths: Tuya's are letters and digits only. */
function id(value: string): string {
  if (!/^[A-Za-z0-9]{1,64}$/.test(value)) throw new TuyaError(0, "bad id");
  return value;
}

export interface TuyaHub {
  id: string;
  name: string;
  online: boolean;
}

/** The project's IR hubs (category `wnykq`), up to 20. */
export async function listHubs(keys: TuyaKeys): Promise<TuyaHub[]> {
  const result = await request<unknown>(keys, "GET", "/v2.0/cloud/thing/device", { categories: "wnykq", page_size: 20 });
  const rows = Array.isArray(result) ? (result as Record<string, unknown>[]) : [];
  return rows
    .filter((d) => typeof d.id === "string")
    .map((d) => ({
      id: d.id as string,
      name: String((typeof d.customName === "string" && d.customName) || d.name || d.id).slice(0, 60),
      online: d.isOnline === true,
    }));
}

export interface TuyaRemote {
  remote_id: string;
  remote_name?: string;
  category_id: number;
  brand_id?: number;
  brand_name?: string;
  remote_index?: number;
}

export async function listRemotes(keys: TuyaKeys, hubId: string): Promise<TuyaRemote[]> {
  const result = await request<unknown>(keys, "GET", `/v2.0/infrareds/${id(hubId)}/remotes`);
  return Array.isArray(result) ? (result as TuyaRemote[]).filter((r) => typeof r?.remote_id === "string" && typeof r.category_id === "number") : [];
}

export interface TuyaKey {
  key: string;
  key_id: number;
  key_name?: string;
  standard_key?: boolean;
}

export interface TuyaKeyList {
  category_id: number;
  brand_id?: number;
  remote_index?: number;
  duplicate_power?: boolean;
  key_list?: TuyaKey[];
  /** Air conditioners: modes with their temperatures and fan speeds. */
  key_range?: { mode: number; temp_list?: { temp: number; fan_list?: { fan: number }[] }[] }[];
}

export const remoteKeys = (keys: TuyaKeys, hubId: string, remoteId: string) =>
  request<TuyaKeyList>(keys, "GET", `/v2.0/infrareds/${id(hubId)}/remotes/${id(remoteId)}/keys`);

/** A key the hub learned from the real remote: `id` is the key id, `code` the signal. */
export interface TuyaLearnedCode {
  id: number;
  key: string;
  key_name?: string;
  code: string;
}

export async function learnedCodes(keys: TuyaKeys, hubId: string, remoteId: string): Promise<TuyaLearnedCode[]> {
  const result = await request<unknown>(keys, "GET", `/v2.0/infrareds/${id(hubId)}/remotes/${id(remoteId)}/learning-codes`);
  return Array.isArray(result) ? (result as TuyaLearnedCode[]).filter((c) => typeof c?.code === "string" && typeof c.id === "number") : [];
}

export const sendLearnedCode = (keys: TuyaKeys, hubId: string, remoteId: string, code: string) =>
  request<unknown>(keys, "POST", `/v2.0/infrareds/${id(hubId)}/remotes/${id(remoteId)}/learning-codes`, {}, { code });

/** A key of a remote from Tuya's code library ("Send Key Command"). */
export const sendKey = (keys: TuyaKeys, hubId: string, remoteId: string, body: { category_id: number; key_id: number; key: string }) =>
  request<unknown>(keys, "POST", `/v2.0/infrareds/${id(hubId)}/remotes/${id(remoteId)}/raw/command`, {}, body);

/** Air conditioner state in one command ("Control Air Conditioner with Multiple Keys"); mode, temp, wind optional. */
export interface AcCommand {
  power: 0 | 1;
  mode?: number;
  temp?: number;
  wind?: number;
  category_id?: number;
  remote_index?: number;
}

export const sendAc = (keys: TuyaKeys, hubId: string, remoteId: string, body: AcCommand) =>
  request<unknown>(keys, "POST", `/v2.0/infrareds/${id(hubId)}/air-conditioners/${id(remoteId)}/scenes/command`, {}, body);

/** What the hub last sent to an air conditioner (it cannot read the unit itself). Values come as strings. */
export const acStatus = (keys: TuyaKeys, hubId: string, remoteId: string) =>
  request<{ power?: string; mode?: string; temp?: string; wind?: string } | null>(keys, "GET", `/v2.0/infrareds/${id(hubId)}/remotes/${id(remoteId)}/ac/status`);
