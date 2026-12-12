// Plans: Free has a daily number of relay calls, Pro (until `users.pro_until`) has no limit. The only module that
// knows them. Design: docs/architecture/subscriptions-proposal.md.
import { couponCodeHash } from "./coupon-code";
import { hit, rateLimit, rateWindow, type User } from "./db";
import { now, randomToken } from "./util";

export const FREE_CALLS_PER_DAY = 100;
const DAY_MS = 24 * 3600_000;
export const REDEEM_FAILURE_LIMIT = { count: 10, windowMs: 15 * 60_000 }; // wrong codes per user

const callsKey = (userId: string) => `calls:${userId}`;

export function isPro(user: User): user is User & { pro_until: number } {
  return (user.pro_until ?? 0) > now();
}

/** Counts one call against the Free limit; false = limit reached. The day starts at the first call. */
export async function takeCall(db: D1Database, user: User): Promise<boolean> {
  return isPro(user) || rateLimit(db, callsKey(user.id), FREE_CALLS_PER_DAY, DAY_MS);
}

/** A Free user's calls in the running day, and when it ends. */
export async function callsToday(db: D1Database, userId: string): Promise<{ used: number; resetsAt: number }> {
  const day = await rateWindow(db, callsKey(userId), DAY_MS);
  // Parallel calls can slip slightly past the limit.
  return { used: Math.min(day?.count ?? 0, FREE_CALLS_PER_DAY), resetsAt: day?.endsAt ?? now() + DAY_MS };
}

/** `5 h`, or `12 min` in the last hour; rounded up, so waiting that long is enough. */
export function resetsIn(resetsAt: number): string {
  const min = Math.max(1, Math.ceil((resetsAt - now()) / 60_000));
  return min > 60 ? `${Math.ceil(min / 60)} h` : `${min} min`;
}

/**
 * Redeems a coupon: adds its days after the user's current Pro end. Returns the new end, or null for every failure
 * (wrong, used, expired, revoked, or too many wrong codes).
 */
export async function redeem(db: D1Database, userId: string, rawCode: unknown): Promise<number | null> {
  const key = `redeem_fail:${userId}`;
  if (!(await rateLimit(db, key, REDEEM_FAILURE_LIMIT.count, REDEEM_FAILURE_LIMIT.windowMs, { peek: true }))) return null;
  const hash = await couponCodeHash(rawCode);
  const proUntil = hash && (await redeemHash(db, userId, hash));
  if (proUntil) return proUntil;
  await hit(db, key, REDEEM_FAILURE_LIMIT.windowMs);
  return null;
}

/** One batch = one transaction: the last use cannot be taken twice, and a use always comes with its days. */
async function redeemHash(db: D1Database, userId: string, codeHash: string): Promise<number | null> {
  const id = "red_" + randomToken(16);
  const t = now();
  const [, updated] = await db.batch<{ pro_until: number }>([
    db
      .prepare(
        `INSERT INTO coupon_redemptions (id, coupon_id, user_id, redeemed_at)
         SELECT ?1, c.id, ?2, ?3 FROM coupons c
         WHERE c.code_hash = ?4 AND c.revoked_at IS NULL AND (c.redeem_by IS NULL OR c.redeem_by > ?3)
           AND (SELECT COUNT(*) FROM coupon_redemptions r WHERE r.coupon_id = c.id) < c.max_uses
         ON CONFLICT (coupon_id, user_id) DO NOTHING`,
      )
      .bind(id, userId, t, codeHash),
    db
      .prepare(
        `UPDATE users SET pro_until = MAX(COALESCE(pro_until, 0), ?3) + 86400000 *
           (SELECT c.days FROM coupon_redemptions r JOIN coupons c ON c.id = r.coupon_id WHERE r.id = ?1)
         WHERE id = ?2 AND EXISTS (SELECT 1 FROM coupon_redemptions r WHERE r.id = ?1)
         RETURNING pro_until`,
      )
      .bind(id, userId, t),
  ]);
  return updated?.results[0]?.pro_until ?? null;
}
