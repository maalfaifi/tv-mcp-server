# Deploy the relay

Set up, deploy and update the Cloudflare Worker relay in `apps/relay/`. Development and tests:
[relay README](../../apps/relay/README.md). Design: [remote relay](../architecture/remote-relay.md).

## Current deployment

~~`https://remote-tv.wild-fire-burn.link`~~ `https://askremote.app` (custom domains, `routes` in `wrangler.jsonc`; `workers_dev` off). The old
address, up since 2026-12-08, still works: same Worker, accounts and TVs, so paired TVs and connected apps keep using it.
A passkey only works on the domain where it was created: accounts made on the old one sign in there. First deployed 2026-12-07 on workers.dev. D1 `tvmcp-relay` and KV `OAUTH_KV` ids are in
`wrangler.jsonc`. D1/KV were cleared on the move: the first account created on the new address becomes the owner. `ALLOW_SIGNUP` is `"true"` (since 2026-12-08: friends register their own accounts).

## Update

```
cd apps/relay
npx wrangler d1 migrations apply tvmcp-relay --remote   # schema changes only, always BEFORE the deploy
npm run deploy
```

Migrations are additive, so the old code runs on the new schema; new code may not run on the old one. Remote D1 has
`0002_plans.sql` since 2026-12-12. `0003_subscriptions.sql` is not applied yet: the next deploy needs it, PayPal or not.

## Paid Pro (PayPal)

How it works: [payments](../architecture/subscriptions-proposal.md#payments). Blank settings = not on sale.

### Try it in the sandbox

1. On developer.paypal.com make a sandbox app. Put its `PAYPAL_CLIENT_ID` and `PAYPAL_CLIENT_SECRET` in
   `apps/relay/.dev.vars` (gitignored).
2. In `apps/relay`:
   ```
   node scripts/paypal-setup.mjs --sandbox      # prints 4 more settings: add them to .dev.vars
   npx wrangler d1 migrations apply tvmcp-relay --local
   npm run dev
   ```
3. Open `http://localhost:8787`, subscribe and pay with the sandbox buyer account.

PayPal cannot send webhooks to localhost: the return page stores the subscription instead. To test webhooks, expose the
dev server at a public https address and rerun the script with `--webhook https://<address>`. Never set sandbox values on
the deployed relay: test money would buy real Pro.

### Go live

1. Check `SALES` in `src/pages/brand.ts` (support address, refund rule). Live sales stay closed without both.
2. Migration: `npx wrangler d1 migrations apply tvmcp-relay --remote`.
3. With the live app's `PAYPAL_CLIENT_ID` and `PAYPAL_CLIENT_SECRET` in the environment (not on the command line):
   `node scripts/paypal-setup.mjs --live --webhook https://askremote.app`.
   The live webhook was made for ~~`https://remote-tv.wild-fire-burn.link`~~ and keeps working there. Plans are
   found by name, brand included: a rerun after the rename to AskRemote makes new plans and, for the new address, a
   new webhook, so set all the printed ids.
4. Secrets: `npx wrangler secret put` for `PAYPAL_CLIENT_ID`, `PAYPAL_CLIENT_SECRET` and the printed
   `PAYPAL_WEBHOOK_ID`. Each one takes effect at once; nothing is on sale yet.
5. Put the printed `PAYPAL_ENV`, `PAYPAL_PLAN_MONTHLY` and `PAYPAL_PLAN_YEARLY` in `wrangler.jsonc` `vars`.
6. `npm run deploy`. Subscribe once with a real account, then cancel and refund it.

Stop selling: set `SALES.refundRule` to null and deploy. Keep the PayPal settings, so that subscribers still renew and
can cancel.

### Refund a payment

1. In PayPal, open the payment (Activity) and choose Refund.
2. If the subscription is still active, cancel it there too (Pay & Get Paid › Subscriptions), or it renews.

The relay does not react to refunds: Pro stays until the paid date. Payments logged as `subscription_without_user`
(Workers logs, kept 7 days) belong to deleted accounts: find the subscription id in PayPal and refund it; it is already
cancelled.

## TV APK at `/apk`

The relay serves the TV server APK at `GET /apk` (Workers static assets, `public/`, binding `ASSETS`;
`run_worker_first` so assets never shadow routes). `npm run deploy` runs `npm run copy-apk`, which copies
`apps/androidtv-mcp-server/build/androidtv-mcp-server.apk` into `apps/relay/public/` (gitignored). Build it first
with the relay URL ([build and install](build-and-install.md)); without it, the deploy keeps going and `/apk`
answers 404. Check: `curl -sI https://<relay>/apk` shows 200 and `application/vnd.android.package-archive`.

## Set up on a new Cloudflare account (one time)

1. Log in: `npx wrangler login`.
2. D1: `npx wrangler d1 create tvmcp-relay`; put the printed `database_id` in `wrangler.jsonc` (`database_id`).
3. KV: `npx wrangler kv namespace create OAUTH_KV`; put the printed `id` in `wrangler.jsonc` (`OAUTH_KV` `id`).
4. Schema: `npx wrangler d1 migrations apply tvmcp-relay --remote`.
5. Deploy: `npm run deploy`. Note the URL (`https://tvmcp-relay.<account>.workers.dev`) or add a custom domain in
   `wrangler.jsonc` (`routes` with `custom_domain: true`). The passkey rpID is the host, so pick the final host
   before creating the account.
6. Secrets: none are required. For paid Pro: [PayPal](#paid-pro-paypal). Optional later: `CONSENT_SECRET` if remembered consent is added
   (`npx wrangler secret put CONSENT_SECRET`).
7. Open the relay URL and create the first account with a passkey. Keep `ALLOW_SIGNUP` `"false"` afterwards
   (`wrangler.jsonc` `vars`; only the first account ever may register without it).
8. Build the TV app with `TVMCP_RELAY_URL=https://<relay>` ([build and install](build-and-install.md)), then pair
   and connect chat apps: [connect chat apps](../getting-started/connect-chat-apps.md).

Clearing D1/KV deletes every account, pairing and grant (see
[reconnect after a relay reset](../getting-started/connect-chat-apps.md#reconnect-after-a-relay-reset)).
