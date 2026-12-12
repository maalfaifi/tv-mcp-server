// A user's Tuya cloud project for IR remotes (D1 `tuya_links`). The Access Secret is stored sealed: AES-256-GCM with a
// key derived (HKDF) from the Worker secret TUYA_KEY_SECRET, bound to the user id and Access ID so a sealed value is
// useless in another row. It is never shown again after it is entered.
import type { Env } from "./env";
import { isRegion, REGIONS, type Region, type TuyaKeys } from "./tuya";
import { base64url, now } from "./util";

export interface TuyaLink {
  region: Region;
  accessId: string;
  createdAt: number;
  updatedAt: number;
}

const enc = new TextEncoder();
const dec = new TextDecoder();

/** Whether this relay offers IR remotes: it has a key to seal the secrets with. */
export const irConfigured = (env: Pick<Env, "TUYA_KEY_SECRET">): boolean => (env.TUYA_KEY_SECRET?.length ?? 0) >= 16;

/** Access ID and Access Secret as Tuya shows them: letters and digits. */
export const ACCESS_ID = /^[A-Za-z0-9]{10,64}$/;
export const ACCESS_SECRET = /^[A-Za-z0-9]{16,128}$/;

function fromBase64url(s: string): Uint8Array {
  const b = atob(s.replace(/-/g, "+").replace(/_/g, "/"));
  return Uint8Array.from(b, (c) => c.charCodeAt(0));
}

async function sealingKey(secret: string): Promise<CryptoKey> {
  const raw = await crypto.subtle.importKey("raw", enc.encode(secret), "HKDF", false, ["deriveKey"]);
  return crypto.subtle.deriveKey(
    { name: "HKDF", hash: "SHA-256", salt: enc.encode("tvmcp-relay"), info: enc.encode("tuya access secret v1") },
    raw,
    { name: "AES-GCM", length: 256 },
    false,
    ["encrypt", "decrypt"],
  );
}

const boundTo = (userId: string, accessId: string) => enc.encode(`${userId}\n${accessId}`);

/** `v1.<iv>.<ciphertext>`, base64url. */
export async function sealSecret(env: Pick<Env, "TUYA_KEY_SECRET">, userId: string, accessId: string, secret: string): Promise<string> {
  if (!irConfigured(env)) throw new Error("TUYA_KEY_SECRET is not set");
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const sealed = await crypto.subtle.encrypt({ name: "AES-GCM", iv, additionalData: boundTo(userId, accessId) }, await sealingKey(env.TUYA_KEY_SECRET!), enc.encode(secret));
  return `v1.${base64url(iv)}.${base64url(new Uint8Array(sealed))}`;
}

/** The secret, or null when it cannot be opened (other key, other row, damaged). */
export async function openSecret(env: Pick<Env, "TUYA_KEY_SECRET">, userId: string, accessId: string, sealed: string): Promise<string | null> {
  const [v, iv, data] = sealed.split(".");
  if (v !== "v1" || !iv || !data || !irConfigured(env)) return null;
  try {
    const plain = await crypto.subtle.decrypt(
      { name: "AES-GCM", iv: fromBase64url(iv), additionalData: boundTo(userId, accessId) },
      await sealingKey(env.TUYA_KEY_SECRET!),
      fromBase64url(data),
    );
    return dec.decode(plain);
  } catch {
    return null;
  }
}

export async function saveTuyaLink(env: Env, userId: string, keys: TuyaKeys): Promise<void> {
  const t = now();
  await env.DB.prepare(
    `INSERT INTO tuya_links (user_id, region, access_id, secret_enc, created_at, updated_at) VALUES (?1, ?2, ?3, ?4, ?5, ?5)
     ON CONFLICT (user_id) DO UPDATE SET region = ?2, access_id = ?3, secret_enc = ?4, updated_at = ?5`,
  )
    .bind(userId, keys.region, keys.accessId, await sealSecret(env, userId, keys.accessId, keys.secret), t)
    .run();
}

type Row = { region: string; access_id: string; secret_enc: string; created_at: number; updated_at: number };

const readRow = (db: D1Database, userId: string) => db.prepare("SELECT * FROM tuya_links WHERE user_id = ?").bind(userId).first<Row>();

/** The link as the account page shows it: no secret. */
export async function getTuyaLink(db: D1Database, userId: string): Promise<TuyaLink | null> {
  const row = await readRow(db, userId);
  return row && isRegion(row.region) ? { region: row.region, accessId: row.access_id, createdAt: row.created_at, updatedAt: row.updated_at } : null;
}

/** The keys to call Tuya with; null = no link, "unreadable" = linked but the secret no longer opens. */
export async function tuyaKeys(env: Env, userId: string): Promise<TuyaKeys | null | "unreadable"> {
  const row = await readRow(env.DB, userId);
  if (!row || !isRegion(row.region)) return null;
  const secret = await openSecret(env, userId, row.access_id, row.secret_enc);
  return secret ? { region: row.region, accessId: row.access_id, secret } : "unreadable";
}

export async function deleteTuyaLink(db: D1Database, userId: string): Promise<void> {
  await db.prepare("DELETE FROM tuya_links WHERE user_id = ?").bind(userId).run();
}

/** `abcd…wxyz`: enough to recognise the project, as the page shows it. */
export const maskedId = (accessId: string): string => (accessId.length > 10 ? `${accessId.slice(0, 4)}…${accessId.slice(-4)}` : accessId);

export const regionName = (region: Region): string => REGIONS[region].name;
