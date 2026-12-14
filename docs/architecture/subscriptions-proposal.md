# Plans (Free / Pro)

Pro from coupon, owner grant or [PayPal subscription](#payments). Pre-plans accounts have lifetime Pro.
Scope: `apps/relay` only; TV server and `tv_*` contract unchanged.

## Plans

| | Free | Pro |
|---|---|---|
| Relay calls per day | 100 | Unlimited |

- No limit on TVs, users, AI apps. LAN use never touches relay: free, unlimited.
- Call = tool call sent on to a TV, failed ones included. `list_tvs` free.
- Day = 24 h from first call (no time zones).
- 100 = starting guess: one constant, change = deploy.

## Design

- **Pro is a date:** later of `users.pro_until` (coupons, owner grants; epoch ms) and paid time of a [subscription](#payments). Pro while in future, else Free. Lifetime = 100 years (no special case). Lapse needs no job, blocks only calls over limit.
- **Coupons/grants only move `pro_until`**, adding days after its current end: never shorten.
- `getUser` loads both in one query (rule runs on every MCP call).
- **Counting reuses `rateLimit()`** (`src/db.ts`, key `calls:<user>`, 24 h window). Only Free calls counted: max 100 small D1 writes per Free user/day. No new Durable Object. Parallel calls may slip slightly past limit; fine.

`src/plans.ts`, only module deciding who has Pro:

```ts
export const FREE_CALLS_PER_DAY = 100;
proUntil(user): number                         // the rule; isPro = it is in the future
takeCall(db, user): Promise<boolean>           // false = Free limit reached
callsToday(db, userId): Promise<{ used, resetsAt }>
redeem(db, userId, code): Promise<number | null> // new pro_until, or null
```

Callers: `mcp.ts` `toolsCall()` (before forwarding), account page (plan, redeem form), pricing page (number).

## Migration `migrations/0002_plans.sql`

Schema: [`apps/relay/migrations/0002_plans.sql`](../../apps/relay/migrations/0002_plans.sql). `users.pro_until INTEGER` (NULL or past = free). `coupons`: `id` (`cpn_<random>`), `code_hash` unique (sha256 of normalized code; code never stored), `label` (owner note), `days` >= 1, `max_uses` >= 1, `redeem_by` (NULL = no expiry), `revoked_at`, `created_at`. `coupon_redemptions`: `coupon_id`, `user_id` (`ON DELETE SET NULL`: deleted account still counts as a use), `redeemed_at`, `UNIQUE (coupon_id, user_id)` = once per user per code.

Additive: current Worker runs unchanged on it. Rollback = redeploy old code; column and tables can stay.

## Redeem

One D1 `batch` (transaction), so last use cannot be taken twice. Source: `redeem()` in [`src/plans.ts`](../../apps/relay/src/plans.ts). Two statements:

1. `INSERT` redemption selecting coupon where `code_hash` matches, not revoked, `redeem_by` null or in future, and redemption count < `max_uses`; `ON CONFLICT (coupon_id, user_id) DO NOTHING`.
2. `UPDATE users SET pro_until = MAX(COALESCE(pro_until, 0), now) + 86400000 * days`, only if step 1 inserted a row; `RETURNING pro_until`.

Verified on local D1 (workerd), `apps/relay/test/plans.test.ts`: first use, same user twice (also at same moment), used up, revoked, expired, unknown, stacking, 8 users racing for last 2 uses (exactly 2 win), account deletion after redemption.

- Codes: `PRO-XXXX-XXXX-XXXX` from pairing alphabet (`randomString`, ~52 bits), stored hashed. Format + hash: `src/coupon-code.ts`, shared by Worker and owner tool.
- 10 wrong codes per user per 15 min (like pairing). One message for every failure.
- Revoking stops new uses; people who already redeemed keep Pro.

## Owner tool

`apps/relay/scripts/coupons.mjs` over `wrangler d1 execute` (`--local` or `--remote`): `mint` (prints code once), `list`, `revoke <id>`, `users`, `grant <user> <days>`. Nothing on web or MCP. Owner's own lifetime Pro = a `grant`, not a migration guess about which account is the owner's.

## What people see

- Account page: "Free: 37 of 100 relay calls today, resets in 5 h", "Pro until 12 Dec 2027" or "Pro for life", plus redeem form.
- AI app at limit: tool error `plan-limit`, not retryable: "Daily limit reached: 100 relay calls on Free. Resets in 5 h. Do not retry before then. Tell the user they can get Pro, which has no daily limit, at `<site>/#plan`."

## Payments

On sale only while configured: [setup](../guides/deploy-relay.md#paid-pro-paypal). Prices: `PRICES` in `apps/relay/src/pages/brand.ts`.

- **PayPal = source of truth.** `syncSubscription(id)` (`src/subscriptions.ts`) reads subscription from PayPal, checks plan is ours and `custom_id` is a user, stores result. Webhook, return page, cancelling, daily job only say which id to look up: duplicates, order, forged contents don't matter.
- **Stored** (`migrations/0003_subscriptions.sql`): PayPal id, user, plan, status, `paid_until`. No row before PayPal reports subscription active. Paid time never moves back; cancelled and expired final.
- **`paid_until` = last payment + one calendar month or year** (UTC; missing day becomes month's last). Not PayPal's next billing date (moves on failed payment). Active without payment yet = no Pro.
- **Grace:** 3 days past `paid_until`, only while active (PayPal resends webhooks 3 days). Daily job re-asks about active subscriptions past paid time: lost webhook, or one arriving before PayPal's data was current, heals within grace.
- **Failed renewal:** PayPal retries twice more in 10 days, then suspends. Unpaid time never billed later.
- **Cancelled:** Pro until `paid_until`. No plan switching: cancel, subscribe again. New subscription charged at once, does not add to Pro user already has; page says so.
- **Coupons:** refused, unused, while a subscription covers user (days would run in parallel).
- **Deleting account** cancels at PayPal first; if PayPal doesn't confirm, nothing deleted. Subscription becoming active for a deleted account is cancelled and logged (`subscription_without_user`) for manual refund.
- **Price change:** rerun setup script, configure new plan ids. Existing subscriptions keep price, stay recognised.
- Refunds manual: [steps](../guides/deploy-relay.md#refund-a-payment).

## Known gap

Free is per account, accounts free: sign up twice = 200 calls. Accepted for launch; sign-up limited per IP (see sign-up abuse in [security review](../reports/relay-security-review.md)).
