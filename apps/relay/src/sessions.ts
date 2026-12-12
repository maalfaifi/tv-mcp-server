// Browser sessions for the relay's own pages: `__Host-session` cookie, hashed id in D1, 30 days.
import { getUser, type User } from "./db";
import { now, randomToken, sha256Hex } from "./util";

export const SESSION_COOKIE = "__Host-session";
const SESSION_MS = 30 * 24 * 3600 * 1000;
const RECENT_MS = 10 * 60 * 1000;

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

async function liveSession(db: D1Database, request: Request): Promise<{ user_id: string; created_at: number } | null> {
  const id = getCookie(request, SESSION_COOKIE);
  if (!id || id.length > 100) return null;
  return db
    .prepare("SELECT user_id, created_at FROM sessions WHERE id_hash = ? AND expires_at >= ?")
    .bind(await sha256Hex(id), now())
    .first();
}

export async function sessionUser(db: D1Database, request: Request): Promise<User | null> {
  const session = await liveSession(db, request);
  return session && getUser(db, session.user_id);
}

/** Whether this browser signed in recently enough for an irreversible action (a session starts with a passkey). */
export async function signedInRecently(db: D1Database, request: Request): Promise<boolean> {
  const session = await liveSession(db, request);
  return !!session && now() - session.created_at <= RECENT_MS;
}

/** The Set-Cookie value that clears the session cookie. */
export const clearedSessionCookie = cookie(SESSION_COOKIE, "", 0);

export async function destroySession(db: D1Database, request: Request): Promise<void> {
  const id = getCookie(request, SESSION_COOKIE);
  if (id) await db.prepare("DELETE FROM sessions WHERE id_hash = ?").bind(await sha256Hex(id)).run();
}

export async function destroyAllSessions(db: D1Database, userId: string): Promise<void> {
  await db.prepare("DELETE FROM sessions WHERE user_id = ?").bind(userId).run();
}

/** CSRF guard for state-changing requests from the relay's pages: Origin must be the relay itself. */
export function sameOrigin(request: Request): boolean {
  const origin = request.headers.get("Origin");
  if (origin && origin !== "null") return origin === new URL(request.url).origin;
  // Origin missing or "null" (privacy settings, older pages): trust the browser's Sec-Fetch-Site, never assume.
  return request.headers.get("Sec-Fetch-Site") === "same-origin";
}
