# Plans and payments (Free / Pro)

Relay only; LAN use never touches it: free, unlimited. Owner commands: [relay README](../../apps/relay/README.md#plans-and-coupons).

| | Free | Pro |
|---|---|---|
| Relay calls per day | 100 (`FREE_CALLS_PER_DAY`, `src/plans.ts`) | Unlimited |

- No limit on TVs, users, AI apps.
- Call = tool call sent on to a TV (failed ones included) or an IR command, made by the AI app or by its script
  ([`run_script`](../../protocol/relay.md#run_script)). Free: `list_tvs`, `guide`, `show_details`, `run_script` itself and the snapshots
  the relay takes for it (blind-press check, final state).
- Day = 24 h from first call (no time zones).
- At the limit: tool error `plan-limit`, not retryable, says when it resets and where to get Pro.
- Known gap: Free is per account and accounts are free, so signing up twice doubles it. Accepted; sign-up limited per IP.

## Who has Pro

`src/plans.ts` is the only module that decides.

- **Pro is a date:** later of `users.pro_until` (coupons, owner grants) and paid time of a [subscription](#payments). Pro
  while in future, else Free. Lifetime = 100 years (no special case). Lapse needs no job.
- **Coupons/grants only move `pro_until`**, adding days after its current end: never shorten.
- **Counting reuses `rateLimit()`** (`src/db.ts`): only Free calls counted. Parallel calls may slip slightly past the
  limit; fine.

## Coupons

- Codes `PRO-XXXX-XXXX-XXXX` (~52 bits), stored hashed. Format + hash: `src/coupon-code.ts`, shared by Worker and owner
  tool.
- Days, number of uses, optional redeem-by date. Once per user per code; a deleted account still counts as a use.
- Redeeming is one D1 `batch` (transaction): the last use cannot be taken twice, a use always comes with its days.
- 10 wrong codes per user per 15 min. One message for every failure.
- Revoking stops new uses; people who already redeemed keep Pro.
- Owner tool runs over wrangler; nothing on web or MCP.

## Payments

On sale only while configured: [setup](../guides/deploy-relay.md#paid-pro-paypal). Prices: `PRICES` in `apps/relay/src/pages/brand.ts`.

- **PayPal = source of truth.** `syncSubscription(id)` (`src/subscriptions.ts`) reads subscription from PayPal, checks plan is ours and `custom_id` is a user, stores result. Webhook, return page, cancelling, daily job only say which id to look up: duplicates, order, forged contents don't matter.
- **Stored:** PayPal id, user, plan, status, `paid_until`. No row before PayPal reports subscription active. Paid time never moves back; cancelled and expired final.
- **`paid_until` = last payment + one calendar month or year** (UTC; missing day becomes month's last). Not PayPal's next billing date (moves on failed payment). Active without payment yet = no Pro.
- **Grace:** 3 days past `paid_until`, only while active (PayPal resends webhooks 3 days). Daily job re-asks about active subscriptions past paid time: lost webhook, or one arriving before PayPal's data was current, heals within grace.
- **Failed renewal:** PayPal retries twice more in 10 days, then suspends. Unpaid time never billed later.
- **Cancelled:** Pro until `paid_until`. No plan switching: cancel, subscribe again. New subscription charged at once, does not add to Pro user already has; page says so.
- **Coupons:** refused, unused, while a subscription covers user (days would run in parallel).
- **Deleting account** cancels at PayPal first; if PayPal doesn't confirm, nothing deleted. Subscription becoming active for a deleted account is cancelled and logged (`subscription_without_user`) for manual refund.
- **Price change:** rerun setup script, configure new plan ids. Existing subscriptions keep price, stay recognised.
- Refunds manual: [steps](../guides/deploy-relay.md#refund-a-payment).
