# Subscriptions (Free / Pro via coupons): proposal

Status: PROPOSED, awaiting owner approval. Design only: no code, no migration applied.
Scope: `apps/relay` only. The TV server and the `tv_*` contract are unchanged.

## 0. Model in one paragraph
Each user has one effective plan: `free` (default, no row) or `pro` (an active `entitlements` row). Pro comes from a
**source**: `coupon` now, `stripe`/`lemonsqueezy` webhook later, `owner` grant. All sources write the same
`entitlements` row; enforcement reads only `entitlements`. Coupons: owner-minted, hashed, N-use, duration or lifetime,
optional expiry, revocable.

## Design (module boundaries)
One module `src/plans/` owns plans, coupons, entitlements, metering. Rest of the relay sees only:
```ts
interface Plans {
  getPlan(userId): Promise<{ plan: "free" | "pro"; until: number | null }>;
  checkLimit(userId, kind: "call" | "tv"): Promise<{ ok: true } | { ok: false; error: Json }>; // error = toolError shape
  redeem(userId, code, ip): Promise<{ ok: boolean; until?: number | null }>;
  grant(userId, source, ref, days | null): Promise<void>; // the only writer of entitlements
}
```
- `plans/index.ts` (interface + `PLANS` limits), `plans/store.ts` (D1 SQL), `plans/coupons.ts` (normalize, hash,
  redeem → `grant`), `plans/meter.ts` (`UsageMeter` DO). Callers (`mcp.ts`, `pairing.ts`, `pages/account.ts`) depend on
  the interface only (DIP); limits change in one place (OCP); each file one job (SRP).
- Payment provider = plug-in `plans/providers/<name>.ts`: verify webhook, map event → `grant()`/revoke. No provider
  code elsewhere, no provider tables.
- No plans table, no usage table, no provider table: YAGNI. Two plans live in code.

## 1. Plan limits and enforcement

| Limit | Free | Pro |
|---|---|---|
| Paired TVs | 1 | 5 |
| Tool calls / day (UTC, per user, `list_tvs` free) | 200 | 5,000 |
| Calls / minute burst | 30 | 120 |

Numbers live in one constant `PLANS` in `src/plans/index.ts` (no DB table: change = deploy).

Enforcement points (current code):
- **TV count**: `src/pairing.ts` `decidePairing()` (approve branch, before the `UPDATE pairings SET approved_by`) and,
  as the race-safe backstop, `tvToken()` before `INSERT INTO user_tvs` (count `user_tvs` for `taken.approved_by`).
  Page `pages/pair.ts` shows the limit message. Downgrade (Pro expires with 3 TVs): keep all links, but
  `toolsCall` only serves the oldest N by `user_tvs.created_at`; others return `plan-limit` naming the plan.
- **Tool calls**: `src/mcp.ts` `toolsCall()`, after `name === "list_tvs"` short-circuit and `TV_TOOL_NAMES` check,
  before `stub(...).call`. Counted calls = forwarded attempts (also failed/offline ones; simple, and anti-hammer).

Cheap counting: **per-user Durable Object** `UsageMeter` (new class, `idFromName(userId)`), in-memory counters +
`ctx.storage` SQLite, one RPC `consume(plan): {ok, used, limit, resetAt}` per call. No D1 write per call.
- DO cost ≈ 1 request per tool call; tool calls already hit the `TvLink` DO, so this roughly doubles DO requests.
- Alternative rejected: D1 `rate_limits` upsert per call (existing `rateLimit()` = 1 read + 1 write per call; D1 writes
  are the expensive dimension and serialize on one DB). Alternative rejected: count inside `TvLink` (per TV, not per user).
- Plan lookup per call: one D1 read `SELECT expires_at FROM entitlements WHERE user_id=?` (reads are cheap);
  optionally cache in the meter DO for 60 s (meter gets `plan` passed in, so caching is in the Worker isolate map, TTL 60 s).

## 2. Migration `migrations/0002_subscriptions.sql`

```sql
-- Plans, coupons, entitlements (subscriptions proposal). Times epoch ms. Codes stored only as SHA-256 hex.

-- Effective Pro grant per user. No row (or expired) = free.
CREATE TABLE entitlements (
  user_id TEXT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,  -- row = pro (one paid plan; add a column when a 2nd exists)
  source TEXT NOT NULL CHECK (source IN ('owner','coupon','stripe','lemonsqueezy')),
  source_ref TEXT,                      -- coupon id / provider subscription id
  expires_at INTEGER,                   -- NULL = lifetime
  updated_at INTEGER NOT NULL
);

CREATE TABLE coupons (
  id TEXT PRIMARY KEY,                  -- cpn_<random>
  code_hash TEXT NOT NULL UNIQUE,       -- sha256(normalized code)
  code_hint TEXT NOT NULL,              -- last 4 chars, for the owner's list
  label TEXT,                           -- owner note, e.g. "friends batch 1"
  duration_days INTEGER,                -- NULL = lifetime
  max_uses INTEGER NOT NULL DEFAULT 1 CHECK (max_uses >= 1),
  uses INTEGER NOT NULL DEFAULT 0,
  redeem_by INTEGER,                    -- NULL = no expiry of the code itself
  revoked_at INTEGER,
  created_at INTEGER NOT NULL,
  CHECK (uses <= max_uses)
);

CREATE TABLE coupon_redemptions (
  coupon_id TEXT NOT NULL REFERENCES coupons(id) ON DELETE CASCADE,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  redeemed_at INTEGER NOT NULL,
  granted_until INTEGER,                -- NULL = lifetime
  PRIMARY KEY (coupon_id, user_id)      -- one redemption per user per code
);
CREATE INDEX coupon_redemptions_user ON coupon_redemptions(user_id);

-- Append-only audit: redeem ok/fail, mint, revoke, grant, webhook.
CREATE TABLE audit_log (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  at INTEGER NOT NULL,
  actor TEXT NOT NULL,                  -- user id | 'owner-cli' | 'stripe' ...
  action TEXT NOT NULL,                 -- coupon.mint | coupon.revoke | coupon.redeem | coupon.redeem_fail | entitlement.set
  subject TEXT,                         -- coupon id / user id
  detail TEXT                           -- JSON, never the plaintext code
);
CREATE INDEX audit_log_at ON audit_log(at);

-- Owner = oldest account: Pro lifetime.
INSERT INTO entitlements (user_id, source, expires_at, updated_at)
SELECT id, 'owner', NULL, created_at FROM users ORDER BY created_at LIMIT 1;
```
(If D1 is empty at apply time, the owner row is skipped; then grant via CLI, section 3.)

Codes: format `PRO-XXXX-XXXX-XXXX`, 12 random chars from the existing `USER_CODE_ALPHABET`-style unambiguous set
extended with digits `23456789` (no 0/O/1/I/L/U): 28 symbols, 12 chars ≈ 57.7 bits. Normalize = uppercase, strip
`-`, spaces and `PRO` prefix; hash `sha256(normalized)` (`util.ts` already has sha256 hex). High entropy + rate limit
makes a pepper unnecessary; optional `COUPON_PEPPER` secret (HMAC) if the owner wants DB-leak resistance.

Redeem (one D1 `batch`, atomic):
```sql
UPDATE coupons SET uses = uses + 1
 WHERE code_hash = ?1 AND revoked_at IS NULL AND uses < max_uses AND (redeem_by IS NULL OR redeem_by > ?2)
   AND NOT EXISTS (SELECT 1 FROM coupon_redemptions r WHERE r.coupon_id = coupons.id AND r.user_id = ?3)
 RETURNING id, duration_days;
```
No row → generic failure. Then `INSERT coupon_redemptions`, upsert `entitlements` stacking time:
`expires_at = CASE WHEN dur IS NULL OR old IS NULL(lifetime) THEN NULL ELSE max(old_expires, now) + dur*86400000 END`;
never shorten a lifetime or a provider grant (provider rows: coupon extends only if source is not a live subscription;
open question Q4). `audit_log` insert in the same batch.

## 3. Owner admin
CLI only, no web/MCP/relay exposure in phase 1 (smallest attack surface; owner already has wrangler auth).
`apps/relay/scripts/coupons.mjs` (node, generates code locally, prints plaintext once, runs `wrangler d1 execute
tvmcp-relay --remote --command ...`; `--local` for dev):
- `mint --uses 1 --days 30|365|lifetime [--redeem-by 2027-03-01] [--label ...] [--count 10]`
- `list` (id, label, hint, uses/max, days, redeem_by, revoked) · `revoke <id>` (sets `revoked_at`; existing grants kept)
- `grant <userId> --days N|lifetime` / `ungrant <userId>` · `users` (id, name, plan, expires)
All write `audit_log` with actor `owner-cli`. Owner-only web page = later, if wanted (gate on owner entitlement source).

## 4. User UX
- Account page (`pages/account.ts` `accountPage`): plan badge next to the name (`Free` / `Pro · until 2027-12-11` /
  `Pro · lifetime`), usage line "Today: 37 / 200 calls · TVs: 1 / 1", form `POST /plan/redeem` (field `code`,
  same-origin check like the other actions, redirect back with flash "Pro active until …" or "That code is not valid.").
- Route: add `"/plan/redeem": { POST: redeemAction }` in `src/index.ts` `routes`.
- MCP limit error via existing `toolError()` (isError tool result, text readable by the model):
  ```json
  {"code":"plan-limit","retryable":false,
   "message":"Daily limit reached: 200 of 200 TV actions on the Free plan (resets 00:00 UTC, in 5h12m). Tell the user they can upgrade to Pro by redeeming a code at https://remote-tv.wild-fire-burn.link/ .",
   "details":{"plan":"free","limit":200,"used":200,"reset_at":"2026-12-12T00:00:00Z","tv":"living_room"}}
  ```
  Same shape for `tv-limit` ("Your Free plan serves 1 TV; living_room is outside it…") and burst (`retryable: true`).
  Add `plan-limit` to `RELAY_INSTRUCTIONS`: do not retry, relay the message to the user.
- `list_tvs` result gains `plan` and `calls_left_today` so models can plan.

## 5. Abuse / security
- Redeem rate limit: reuse `rateLimit()` (D1 is fine here, low volume): 5 failures / 15 min per user and 20 / hour per
  IP (`hit()` on failure, `peek` before), like `APPROVAL_FAILURE_LIMIT`. 57 bits + this = brute force infeasible.
- One generic failure message (no "revoked"/"used up"/"expired" oracle); real reason goes to `audit_log`.
- N-use race: the single guarded `UPDATE … WHERE uses < max_uses … RETURNING` (+ `CHECK uses <= max_uses`) is atomic
  in D1 (single writer); per-user double redeem blocked by the `NOT EXISTS` + PK.
- Plaintext code never stored or logged; CLI prints it once. Audit log for every mint/revoke/redeem/grant/webhook.
- Limits counted server-side by user id from OAuth props; TV-side unaffected. Account deletion cascades.
- Signup abuse (many Free accounts): existing passkey signup + `ALLOW_SIGNUP`; add per-IP signup rate limit if seen.

## 6. Rollout
1. Branch; add `0002_subscriptions.sql`, `src/plans/` module incl. `UsageMeter` DO (wrangler `migrations`
   tag `v2`, `new_sqlite_classes: ["UsageMeter"]`), edits in `mcp.ts`, `pairing.ts`, `pages/account.ts`, `index.ts`.
2. `npx wrangler d1 migrations apply tvmcp-relay --local`; vitest (`test/`):
   `coupons.test.ts` (normalize/hash, mint→redeem, N-use exhausts at max with concurrent `Promise.all` redeems,
   same user twice, revoked/expired/unknown → same message, stacking, lifetime not shortened, rate limit),
   `plans.test.ts` (free 2nd TV refused at approve + token, daily cap → `plan-limit` text, reset at UTC midnight,
   pro limits, expiry downgrades, list_tvs fields), `mcp.test.ts` extended. `scripts/test.sh` green.
3. Owner OK → `wrangler d1 migrations apply tvmcp-relay --remote`, then `npm run deploy`. Verify owner row:
   `scripts/coupons.mjs users`.
4. Rollback: code revert + redeploy is enough (new tables unused). Full undo SQL:
   `DROP TABLE audit_log; DROP TABLE coupon_redemptions; DROP TABLE coupons; DROP TABLE entitlements;` and delete
   the `0002` row from `d1_migrations`. DO class removal needs a `deleted_classes` migration tag. D1 Time Travel
   restore is the safety net (take note of the bookmark before applying).
- Existing users: Free (no row). Owner: Pro lifetime (migration insert).

## Phase 2: payments
Recommend **Lemon Squeezy** (merchant of record): handles global VAT/sales tax and invoicing for a solo owner;
Stripe is cheaper (~2.9%+30¢ vs ~5%+50¢) but makes the owner the seller of record (tax registration). If Stripe,
use Stripe Tax / Managed Payments. Design: plug-in `plans/providers/lemonsqueezy.ts` behind `POST /billing/webhook` (signature-verified, idempotent on event id stored
in `audit_log.detail`; no new table), maps `subscription_created/updated/expired` → upsert
``grant(user, 'lemonsqueezy', subId, until renews_at + grace)``. Checkout link carries
`user_id` as custom data. Nothing else changes: enforcement reads `entitlements` only.

## 7. Cost (Cloudflare)
- Workers Free: 100k req/day, DO on free plan allowed (SQLite DOs), D1 free 5M reads/100k writes/day. Each tool call
  ≈ 1 Worker req + 2 DO req (TvLink + UsageMeter) + 1–2 D1 reads, 0 D1 writes. TV WebSockets use DO duration.
- Fits Free until ~30k tool calls/day. **Workers Paid ($5/mo)** recommended once friends use it: 10M req, 1M DO req,
  D1 25B reads/50M writes included; realistic usage stays inside, so ≈ $5/mo flat. Paid also lifts CPU limits.

## Open questions for the owner
1. Limits OK (Free 1 TV / 200 calls/day; Pro 5 TVs / 5,000)? Count failed/offline calls?
2. Over-limit TVs after Pro lapses: serve oldest N (proposed) or block all until user unlinks?
3. Revoke a code: only stop future redemptions (proposed) or also cut existing grants?
4. Coupon on top of a paid sub: extend after the sub, or refuse?
5. Admin: CLI only (proposed) or also an owner-only web page?
6. Code format `PRO-XXXX-XXXX-XXXX` fine? Pepper secret wanted?
7. Pricing for phase 2 and Lemon Squeezy vs Stripe.
8. Move to Workers Paid now or when usage nears Free limits?
