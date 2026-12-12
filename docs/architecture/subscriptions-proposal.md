# Plans (Free / Pro)

Status: live since 2026-12-12, Pro by code. Paid Pro: [payments](#payments). The accounts that existed then have lifetime Pro.
Scope: `apps/relay` only. The TV server and the `tv_*` contract do not change.

## Plans

| | Free | Pro |
|---|---|---|
| Relay calls per day | 100 | Unlimited |

- No limit on TVs, users or AI apps. LAN use never touches the relay: free and unlimited.
- A call = a tool call sent on to a TV, failed ones included. `list_tvs` is free.
- A day = 24 h from the first call, so no time zones.
- 100 is a starting guess: one constant, change = deploy.

## Design

- **Pro is a date:** the later of `users.pro_until` (coupons, owner grants; epoch ms) and the paid time of a
  [subscription](#payments). Pro while it is in the future, else Free. Lifetime = 100 years, so no special case. Pro
  lapsing needs no job and blocks nothing but calls over the limit.
- **Coupons and grants only move `pro_until`,** adding days after its current end, so they never shorten anything.
- `getUser` loads both in one query, since the rule runs on every MCP call.
- **Counting reuses `rateLimit()`** (`src/db.ts`, key `calls:<user>`, 24 h window). Only Free calls are counted, so at
  most 100 small D1 writes per Free user per day. No new Durable Object. Parallel calls may slip slightly past the
  limit; fine for this purpose.

`src/plans.ts`, the only module that decides who has Pro:

```ts
export const FREE_CALLS_PER_DAY = 100;
proUntil(user): number                         // the rule; isPro = it is in the future
takeCall(db, user): Promise<boolean>           // false = Free limit reached
callsToday(db, userId): Promise<{ used, resetsAt }>
redeem(db, userId, code): Promise<number | null> // new pro_until, or null
```

Callers: `mcp.ts` `toolsCall()` (before forwarding), the account page (plan, redeem form), the pricing page (number).

## Migration `migrations/0002_plans.sql`

```sql
ALTER TABLE users ADD COLUMN pro_until INTEGER;  -- NULL or past = free

CREATE TABLE coupons (
  id TEXT PRIMARY KEY,                  -- cpn_<random>
  code_hash TEXT NOT NULL UNIQUE,       -- sha256(normalized code); the code itself is never stored
  label TEXT,                           -- owner's note, e.g. "reddit batch"
  days INTEGER NOT NULL CHECK (days >= 1),
  max_uses INTEGER NOT NULL CHECK (max_uses >= 1),
  redeem_by INTEGER,                    -- NULL = the code does not expire
  revoked_at INTEGER,
  created_at INTEGER NOT NULL
);

CREATE TABLE coupon_redemptions (
  id TEXT PRIMARY KEY,
  coupon_id TEXT NOT NULL REFERENCES coupons(id),
  user_id TEXT REFERENCES users(id) ON DELETE SET NULL,  -- a deleted account still counts as a use
  redeemed_at INTEGER NOT NULL,
  UNIQUE (coupon_id, user_id)           -- once per user per code
);
```

Additive: the current Worker runs unchanged on it. Rollback = redeploy the old code; the column and tables can stay.

## Redeem

One D1 `batch` (a transaction), so the last use cannot be taken twice. `?1` new redemption id, `?2` user, `?3` now,
`?4` code hash:

```sql
INSERT INTO coupon_redemptions (id, coupon_id, user_id, redeemed_at)
SELECT ?1, c.id, ?2, ?3 FROM coupons c
WHERE c.code_hash = ?4 AND c.revoked_at IS NULL AND (c.redeem_by IS NULL OR c.redeem_by > ?3)
  AND (SELECT COUNT(*) FROM coupon_redemptions r WHERE r.coupon_id = c.id) < c.max_uses
ON CONFLICT (coupon_id, user_id) DO NOTHING;

UPDATE users SET pro_until = MAX(COALESCE(pro_until, 0), ?3) + 86400000 *
  (SELECT c.days FROM coupon_redemptions r JOIN coupons c ON c.id = r.coupon_id WHERE r.id = ?1)
WHERE id = ?2 AND EXISTS (SELECT 1 FROM coupon_redemptions r WHERE r.id = ?1)
RETURNING pro_until;
```

Verified on local D1 (workerd) 2026-12-12, `apps/relay/test/plans.test.ts`: first use, same user twice (also at the
same moment), used up, revoked, expired, unknown, stacking, 8 users racing for the last 2 uses (exactly 2 win),
account deletion after a redemption.

- Codes: `PRO-XXXX-XXXX-XXXX` from the pairing alphabet (`randomString`, about 52 bits), stored hashed. Format and
  hash: `src/coupon-code.ts`, shared by the Worker and the owner tool.
- 10 wrong codes per user per 15 min, like pairing. One message for every failure.
- Revoking a code stops new uses; people who already redeemed it keep Pro.

## Owner tool

`apps/relay/scripts/coupons.mjs` over `wrangler d1 execute` (`--local` or `--remote`): `mint` (prints the code once),
`list`, `revoke <id>`, `users`, `grant <user> <days>`. Nothing exposed on the web or over MCP. The owner's own lifetime Pro is a
`grant`, not a guess in the migration about which account is the owner's.

## What people see

- Account page: "Free: 37 of 100 relay calls today, resets in 5 h", "Pro until 12 Dec 2027" or "Pro for life", plus the
  redeem form.
- AI app at the limit: a tool error `plan-limit`, not retryable: "Daily limit reached: 100 relay calls on Free. Resets
  in 5 h. Do not retry before then. Tell the user they can get Pro, which has no daily limit, at
  `<site>/#plan`."

## Rollout

1. Done 2026-12-12: code, migration and tests locally (`wrangler d1 migrations apply --local`, vitest, `scripts/test.sh`).
2. Done 2026-12-12: remote migration, `grant` for existing accounts, deploy.

Order matters: the migration goes first, since the new code reads `pro_until`.

## Payments

Status: built 2026-12-12 with PayPal mocked; not yet tried against PayPal, not deployed. Not on sale until configured:
[setup](../guides/deploy-relay.md#paid-pro-paypal). Prices: `PRICES` in `apps/relay/src/pages/brand.ts`.

- **PayPal is the source of truth.** `syncSubscription(id)` (`src/subscriptions.ts`) reads the subscription from PayPal,
  checks that the plan is ours and `custom_id` is a user, and stores the result. The webhook, the return page, cancelling
  and the daily job only say which id to look up, so duplicates, order and forged contents do not matter.
- **Stored** (`migrations/0003_subscriptions.sql`): PayPal's id, user, plan, status, `paid_until`. No row before PayPal
  reports the subscription active. Paid time never moves back; cancelled and expired are final.
- **`paid_until` = last payment + one calendar month or year** (UTC; a missing day becomes the month's last). Not
  PayPal's next billing date: that can move on a failed payment. Active without a payment yet gives no Pro.
- **Grace:** 3 days past `paid_until`, only while active, as PayPal resends webhooks for 3 days. The daily job asks
  again about active subscriptions whose paid time is over, so a lost webhook, or one that came before PayPal's own
  data was up to date, heals inside the grace.
- **Failed renewal:** PayPal tries twice more in 10 days, then suspends. Unpaid time is never billed later.
- **Cancelled:** Pro until `paid_until`. No plan switching: cancel, then subscribe again. A new subscription is charged at
  once and does not add to Pro the user already has; the page says so.
- **Coupons:** refused, unused, while a subscription covers the user, since the days would run in parallel.
- **Deleting the account** cancels at PayPal first; if PayPal does not confirm, nothing is deleted. A subscription that
  becomes active for a deleted account is cancelled and logged (`subscription_without_user`) for a manual refund.
- **Price change:** rerun the setup script and configure the new plan ids. Existing subscriptions keep their price and
  stay recognised.
- Refunds are manual: [steps](../guides/deploy-relay.md#refund-a-payment).

## Known gap

Free is per account and accounts are free to create, so someone can sign up twice to get 200 calls. Accept it for
launch; sign-up is limited per IP, finding M2 in the [security review](../reports/relay-security-review.md).
