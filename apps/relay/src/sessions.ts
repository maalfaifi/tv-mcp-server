// Browser sessions for the relay's own pages: `__Host-session` cookie, hashed id in D1, 30 days.
import { getUser, type User } from "./db";
import { now, randomToken, sha256Hex } from "./util";

export const SESSION_COOKIE = "__Host-session";
const SESSION_MS = 30 * 24 * 3600 * 1000;

export function getCookie(request: Request, name: string): string | null {
  const header = request.headers.get("Cookie") ?? "";
  for (const part of header.split(";")) {
    const i = part.indexOf("=");
    if (i > 0 && part.slice(0, i).trim() === name) return part.slice(i + 1).trim();
  }
  return null;
}

export function cookie(name: string, value: string, maxAgeS: number): string {
  return `${name}=${value}; Path=/; Max-Age=${maxAgeS}; HttpOnly; Secure; SameSite=Lax`;
}

/** Creates a session and returns its Set-Cookie value. */
export async function createSession(db: D1Database, userId: string): Promise<string> {
  const id = randomToken(32);
  const t = now();
  await db.prepare("DELETE FROM sessions WHERE expires_at < ?").bind(t).run();
  await db
    .prepare("INSERT INTO sessions (id_hash, user_id, created_at, expires_at) VALUES (?, ?, ?, ?)")
    .bind(await sha256Hex(id), userId, t, t + SESSION_MS)
    .run();
  return cookie(SESSION_COOKIE, id, SESSION_MS / 1000);
}

export async function sessionUser(db: D1Database, request: Request): Promise<User | null> {
  const id = getCookie(request, SESSION_COOKIE);
  if (!id || id.length > 100) return null;
  const row = await db
    .prepare("SELECT user_id, expires_at FROM sessions WHERE id_hash = ?")
    .bind(await sha256Hex(id))
    .first<{ user_id: string; expires_at: number }>();
  if (!row || row.expires_at < now()) return null;
  return getUser(db, row.user_id);
}

/** Deletes the session and returns the Set-Cookie value that clears it. */
export async function destroySession(db: D1Database, request: Request): Promise<string> {
  const id = getCookie(request, SESSION_COOKIE);
  if (id) await db.prepare("DELETE FROM sessions WHERE id_hash = ?").bind(await sha256Hex(id)).run();
  return cookie(SESSION_COOKIE, "", 0);
}

/** CSRF guard for state-changing requests from the relay's pages: Origin must be the relay itself. */
export function sameOrigin(request: Request): boolean {
  const origin = request.headers.get("Origin");
  if (origin && origin !== "null") return origin === new URL(request.url).origin;
  // Origin missing or "null" (privacy settings, older pages): trust the browser's Sec-Fetch-Site, never assume.
  return request.headers.get("Sec-Fetch-Site") === "same-origin";
}
