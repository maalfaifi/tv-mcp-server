// Small shared helpers: random ids, hashing, constant-time compare, HTTP responses, HTML escaping.

const enc = new TextEncoder();

export function base64url(bytes: Uint8Array): string {
  let s = "";
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

/** n random bytes as base64url (32 bytes → 43 chars). */
export function randomToken(n = 32): string {
  return base64url(crypto.getRandomValues(new Uint8Array(n)));
}

/** For codes people read and type (pairing, coupons): no vowels, digits or look-alikes. */
export const USER_CODE_ALPHABET = "BCDFGHJKLMNPQRSTVWXZ";

/** `len` characters drawn uniformly from `alphabet` (rejection sampling, no modulo bias). */
export function randomString(alphabet: string, len: number): string {
  const limit = 256 - (256 % alphabet.length);
  let out = "";
  while (out.length < len) {
    for (const b of crypto.getRandomValues(new Uint8Array(len * 2))) {
      if (b < limit && out.length < len) out += alphabet[b % alphabet.length];
    }
  }
  return out;
}

export async function sha256Hex(text: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", enc.encode(text));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

/** Constant-time equality of two strings (lengths are not secret here: both are fixed-size hashes). */
export function timingSafeEqual(a: string, b: string): boolean {
  const ab = enc.encode(a);
  const bb = enc.encode(b);
  if (ab.byteLength !== bb.byteLength) return false;
  return crypto.subtle.timingSafeEqual(ab, bb);
}

/** The caller's address for rate limits. IPv6 counts per /64: one connection owns all of it and can rotate inside. */
export function clientIp(request: Request): string {
  const ip = request.headers.get("CF-Connecting-IP") ?? "unknown";
  if (!ip.includes(":") || ip.includes(".")) return ip;
  const [head = [], tail = []] = ip.toLowerCase().split("::").map((part) => part.split(":").filter(Boolean));
  const zeros = Array<string>(Math.max(0, 8 - head.length - tail.length)).fill("0"); // what "::" stands for
  const groups = [...head, ...zeros, ...tail].slice(0, 4);
  return `${groups.map((g) => g.replace(/^0+(?=.)/, "")).join(":")}::/64`;
}

export function now(): number {
  return Date.now();
}

export function escapeHtml(value: unknown): string {
  return String(value ?? "").replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
}

export function json(body: unknown, status = 200, headers: HeadersInit = {}): Response {
  const h = new Headers(headers);
  h.set("Content-Type", "application/json");
  h.set("Cache-Control", "no-store");
  return new Response(JSON.stringify(body), { status, headers: h });
}

/** `{"error", "error_description"}` as in protocol/relay.md. */
export function jsonError(status: number, error: string, description?: string): Response {
  return json(description ? { error, error_description: description } : { error }, status);
}

/** Reads a JSON object body (max `limit` bytes); null when it is not a JSON object. */
export async function readJsonObject(request: Request, limit = 64 * 1024): Promise<Record<string, unknown> | null> {
  const text = await request.text();
  if (text.length > limit) return null;
  try {
    const v: unknown = JSON.parse(text);
    return v && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : null;
  } catch {
    return null;
  }
}

export function str(v: unknown, max = 200): string | null {
  return typeof v === "string" && v.length > 0 && v.length <= max ? v : null;
}

/** Bearer `<tv_id>.<device_secret>` from the Authorization header. */
export function parseTvBearer(request: Request): { tvId: string; secret: string } | null {
  const m = /^Bearer (tv_[a-z2-7]{26})\.([A-Za-z0-9_-]{43})$/.exec(request.headers.get("Authorization") ?? "");
  return m ? { tvId: m[1]!, secret: m[2]! } : null;
}
