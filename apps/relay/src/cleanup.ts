// Daily clean-up (Cron Trigger in wrangler.jsonc). Only frees rows: every reader checks expiry itself.
import { now } from "./util";

/** Must be at least the longest `rateLimit` window (24 h: daily calls, sign-up), or running counters reset early. */
const RATE_LIMIT_KEEP_MS = 24 * 3600_000;

export async function deleteExpired(db: D1Database): Promise<void> {
  const t = now();
  await db.batch([
    db.prepare("DELETE FROM pairings WHERE expires_at < ?").bind(t),
    db.prepare("DELETE FROM webauthn_challenges WHERE expires_at < ?").bind(t),
    db.prepare("DELETE FROM sessions WHERE expires_at < ?").bind(t),
    db.prepare("DELETE FROM rate_limits WHERE window_start < ?").bind(t - RATE_LIMIT_KEEP_MS),
  ]);
}
