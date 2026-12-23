# Deploy the relay

Set up, deploy, update Cloudflare Worker relay in `apps/relay/`. Dev/tests: [relay README](../../apps/relay/README.md). Design: [remote relay](../architecture/remote-relay.md).

## Current deployment

`https://askremote.app` (custom domains, `routes` in `wrangler.jsonc`; `workers_dev` off). Old address still works: same Worker, accounts, TVs; paired TVs and connected apps keep using it. Passkey works only on domain where created: accounts made on old one sign in there. D1 `tvmcp-relay` and KV `OAUTH_KV` ids in `wrangler.jsonc`. `ALLOW_SIGNUP` is `"true"`: anyone can register.

## Update

```
cd apps/relay
npx wrangler d1 migrations apply tvmcp-relay --remote   # schema changes only, always BEFORE the deploy
npm run deploy
```

Migrations additive: old code runs on new schema, new code may not run on old. Pending: `npx wrangler d1 migrations list tvmcp-relay --remote`.

## Paid Pro (PayPal)

How it works: [payments](../architecture/plans-and-payments.md#payments). Blank settings = not on sale.

### Try it in the sandbox

1. On developer.paypal.com make sandbox app. Put its `PAYPAL_CLIENT_ID`, `PAYPAL_CLIENT_SECRET` in `apps/relay/.dev.vars` (gitignored).
2. In `apps/relay`:
   ```
   node scripts/paypal-setup.mjs --sandbox      # prints 4 more settings: add them to .dev.vars
   npx wrangler d1 migrations apply tvmcp-relay --local
   npm run dev
   ```
3. Open `http://localhost:8787`, subscribe, pay with sandbox buyer account.

PayPal can't send webhooks to localhost: return page stores subscription instead. To test webhooks, expose dev server at public https address, rerun script with `--webhook https://<address>`. Never set sandbox values on deployed relay: test money would buy real Pro.

### Go live

1. Check `SALES` in `src/pages/brand.ts` (support address, refund rule). Live sales stay closed without both.
2. Migration: `npx wrangler d1 migrations apply tvmcp-relay --remote`.
3. With live app's `PAYPAL_CLIENT_ID`, `PAYPAL_CLIENT_SECRET` in environment (not on command line): `node scripts/paypal-setup.mjs --live --webhook https://askremote.app`.
   Live webhook was made for the old address and keeps working there. Plans found by name, brand included: rerun after rename to AskRemote makes new plans and, for new address, new webhook: set all printed ids.
4. Secrets: `npx wrangler secret put` for `PAYPAL_CLIENT_ID`, `PAYPAL_CLIENT_SECRET`, printed `PAYPAL_WEBHOOK_ID`. Each takes effect at once; nothing on sale yet.
5. Put printed `PAYPAL_ENV`, `PAYPAL_PLAN_MONTHLY`, `PAYPAL_PLAN_YEARLY` in `wrangler.jsonc` `vars`.
6. `npm run deploy`. Subscribe once with real account, then cancel and refund.

Stop selling: set `SALES.refundRule` to null, deploy. Keep PayPal settings so subscribers still renew and can cancel.

### Refund a payment

1. In PayPal open payment (Activity), choose Refund.
2. If subscription still active, cancel there too (Pay & Get Paid › Subscriptions), or it renews.

Relay ignores refunds: Pro stays until paid date. Payments logged `subscription_without_user` (Workers logs, kept 7 days) belong to deleted accounts: find subscription id in PayPal, refund; already cancelled.

## TV APK at `/apk`

Relay serves TV server APK at `GET /apk` (Workers static assets, `public/`, binding `ASSETS`; `run_worker_first` so assets never shadow routes). `npm run deploy` runs `npm run copy-apk`: copies `apps/androidtv-mcp-server/build/androidtv-mcp-server.apk` into `apps/relay/public/` (gitignored), its version beside it (`X-App-Version` header: TVs then offer that update, so deploy only a released APK). Build first with relay URL ([build and install](build-and-install.md)); without it deploy continues with the APK already in `public/`, else `/apk` returns 404. Check: `curl -sI https://<relay>/apk` shows 200 and `application/vnd.android.package-archive`.

## Set up on a new Cloudflare account (one time)

1. Log in: `npx wrangler login`.
2. D1: `npx wrangler d1 create tvmcp-relay`; put printed `database_id` in `wrangler.jsonc` (`database_id`).
3. KV: `npx wrangler kv namespace create OAUTH_KV`; put printed `id` in `wrangler.jsonc` (`OAUTH_KV` `id`).
4. Schema: `npx wrangler d1 migrations apply tvmcp-relay --remote`.
5. Address: in `wrangler.jsonc` replace the `routes` with your own domain (`custom_domain: true`), or remove them and set `workers_dev` to `true` for `https://tvmcp-relay.<account>.workers.dev`. Also blank the `PAYPAL_*` `vars` (they are askremote.app's). Passkey works only on the host where it was made: pick the final one first. Then `npm run deploy`.
6. Secrets: none required. Paid Pro: [PayPal](#paid-pro-paypal). IR remotes: `npx wrangler secret put TUYA_KEY_SECRET` (32+ random chars; changing it = users re-enter Tuya keys).
7. Open relay URL, create first account with passkey. Keep `ALLOW_SIGNUP` `"false"` afterwards (`wrangler.jsonc` `vars`; only first account ever may register without it).
8. Build TV app with `TVMCP_RELAY_URL=https://<relay>` ([build and install](build-and-install.md)), pair, connect chat apps: [connect chat apps](../getting-started/connect-chat-apps.md).

Clearing D1/KV deletes every account, pairing, grant (see [reconnect after a relay reset](../getting-started/connect-chat-apps.md#reconnect-after-a-relay-reset)).
