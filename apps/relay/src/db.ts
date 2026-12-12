// D1 access: users, TVs, links and rate limits. Pairing, sessions and passkeys keep their own queries.
import type { Plan } from "./pages/brand";
import { now, sha256Hex, timingSafeEqual } from "./util";

/** A PayPal subscription as stored; subscriptions.ts writes it. */
export interface Subscription {
  id: string;
  plan: Plan;
  status: "ACTIVE" | "SUSPENDED" | "CANCELLED" | "EXPIRED";
  paid_until: number | null;
}

export interface User {
  id: string;
  name: string;
  webauthn_user_id: string;
  created_at: number;
  /** Pro from coupons and grants, epoch ms. Whether the user has Pro: plans.ts. */
  pro_until: number | null;
  /** Every subscription the user ever had. */
  subscriptions: Subscription[];
}

export interface UserTv {
  tv_id: string;
  slug: string;
  name: string;
  model: string | null;
  contract: string | null;
  last_seen: number | null;
}

/** One query: it runs on every MCP call. */
export async function getUser(db: D1Database, id: string): Promise<User | null> {
  const row = await db
    .prepare(
      `SELECT u.*, (
         SELECT json_group_array(json_object('id', s.id, 'plan', s.plan, 'status', s.status, 'paid_until', s.paid_until))
         FROM subscriptions s WHERE s.user_id = u.id
       ) AS subscriptions FROM users u WHERE u.id = ?`,
    )
    .bind(id)
    .first<Omit<User, "subscriptions"> & { subscriptions: string }>();
  return row && { ...row, subscriptions: JSON.parse(row.subscriptions) as Subscription[] };
}

export async function countUsers(db: D1Database): Promise<number> {
  return (await db.prepare("SELECT COUNT(*) AS n FROM users").first<number>("n")) ?? 0;
}

/** Deletes the user; passkeys, sessions, TV links, pairings and subscriptions cascade. Cancel subscriptions,
 * revoke grants and unpair TVs first. */
export async function deleteUser(db: D1Database, id: string): Promise<void> {
  await db.batch([
    db.prepare("DELETE FROM webauthn_challenges WHERE user_id = ?").bind(id),
    db.prepare("DELETE FROM users WHERE id = ?").bind(id),
  ]);
}

export async function listUserTvs(db: D1Database, userId: string): Promise<UserTv[]> {
  const { results } = await db
    .prepare(
      `SELECT t.tv_id, u.slug, t.name, t.model, t.contract, t.last_seen
       FROM user_tvs u JOIN tvs t ON t.tv_id = u.tv_id WHERE u.user_id = ? ORDER BY u.created_at`,
    )
    .bind(userId)
    .all<UserTv>();
  return results;
}

/** `Living Room` → `living_room`; empty → `tv`. */
export function slugify(name: string): string {
  const s = name
    .normalize("NFKD")
    .toLowerCase()
    .replace(/[^\p{L}\p{N}]+/gu, "_")
    .replace(/^_+|_+$/g, "")
    .slice(0, 40);
  return s || "tv";
}

/** A slug for `name` that the user does not use yet (`living_room`, `living_room_2`, ...). */
export async function freeSlug(db: D1Database, userId: string, name: string, exceptTvId?: string): Promise<string> {
  const base = slugify(name);
  const { results } = await db
    .prepare("SELECT slug FROM user_tvs WHERE user_id = ? AND tv_id != ?")
    .bind(userId, exceptTvId ?? "")
    .all<{ slug: string }>();
  const taken = new Set(results.map((r) => r.slug));
  if (!taken.has(base)) return base;
  for (let i = 2; ; i++) if (!taken.has(`${base}_${i}`)) return `${base}_${i}`;
}

export function cleanTvName(raw: unknown): string | null {
  if (typeof raw !== "string") return null;
  const name = raw.replace(/\s+/g, " ").trim();
  return name.length >= 1 && name.length <= 40 ? name : null;
}

export async function renameTv(db: D1Database, userId: string, tvId: string, name: string): Promise<boolean> {
  const link = await db.prepare("SELECT 1 FROM user_tvs WHERE user_id = ? AND tv_id = ?").bind(userId, tvId).first();
  if (!link) return false;
  const slug = await freeSlug(db, userId, name, tvId);
  await db.batch([
    db.prepare("UPDATE tvs SET name = ? WHERE tv_id = ?").bind(name, tvId),
    db.prepare("UPDATE user_tvs SET slug = ? WHERE user_id = ? AND tv_id = ?").bind(slug, userId, tvId),
  ]);
  return true;
}

/** Deletes the TV, its secret hash and all its links. */
export async function deleteTv(db: D1Database, tvId: string): Promise<void> {
  await db.batch([
    db.prepare("DELETE FROM user_tvs WHERE tv_id = ?").bind(tvId),
    db.prepare("DELETE FROM tvs WHERE tv_id = ?").bind(tvId),
  ]);
}

export async function userOwnsTv(db: D1Database, userId: string, tvId: string): Promise<boolean> {
  return !!(await db.prepare("SELECT 1 FROM user_tvs WHERE user_id = ? AND tv_id = ?").bind(userId, tvId).first());
}

const DUMMY_HASH = "0".repeat(64);

/** Checks `tv_id.secret` against the stored hash in constant time. */
export async function verifyTvSecret(db: D1Database, tvId: string, secret: string): Promise<boolean> {
  const row = await db.prepare("SELECT secret_hash FROM tvs WHERE tv_id = ?").bind(tvId).first<{ secret_hash: string }>();
  const presented = await sha256Hex(secret);
  const ok = timingSafeEqual(presented, row?.secret_hash ?? DUMMY_HASH);
  return ok && !!row;
}

/** The key's current window, or null when none is running (a hit starts a new one). */
export async function rateWindow(db: D1Database, key: string, windowMs: number): Promise<{ count: number; endsAt: number } | null> {
  const row = await db.prepare("SELECT window_start, count FROM rate_limits WHERE key = ?").bind(key).first<{
    window_start: number;
    count: number;
  }>();
  return row && now() - row.window_start < windowMs ? { count: row.count, endsAt: row.window_start + windowMs } : null;
}

/**
 * Fixed-window rate limit. Returns true when the call is allowed (and counts it).
 * `peek` only checks without counting (count failures separately with `hit`).
 * A window over 24 h needs a longer keep time in cleanup.ts.
 */
export async function rateLimit(
  db: D1Database,
  key: string,
  limit: number,
  windowMs: number,
  opts: { peek?: boolean } = {},
): Promise<boolean> {
  const window = await rateWindow(db, key, windowMs);
  if (window && window.count >= limit) return false;
  if (!opts.peek) {
    const t = now();
    await db
      .prepare(
        `INSERT INTO rate_limits (key, window_start, count) VALUES (?, ?, 1)
         ON CONFLICT(key) DO UPDATE SET
           window_start = CASE WHEN ? - window_start >= ? THEN excluded.window_start ELSE window_start END,
           count = CASE WHEN ? - window_start >= ? THEN 1 ELSE count + 1 END`,
      )
      .bind(key, t, t, windowMs, t, windowMs)
      .run();
  }
  return true;
}

export async function hit(db: D1Database, key: string, windowMs: number): Promise<void> {
  await rateLimit(db, key, Number.MAX_SAFE_INTEGER, windowMs);
}
