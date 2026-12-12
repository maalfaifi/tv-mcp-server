# Deploy the relay

Set up, deploy and update the Cloudflare Worker relay in `apps/relay/`. Development and tests:
[relay README](../../apps/relay/README.md). Design: [remote relay](../architecture/remote-relay.md).

## Current deployment

`https://remote-tv.wild-fire-burn.link` (custom domain, `routes` in `wrangler.jsonc`, since 2026-12-08; `workers_dev` off). First deployed 2026-12-07 on workers.dev. D1 `tvmcp-relay` and KV `OAUTH_KV` ids are in
`wrangler.jsonc`. D1/KV were cleared on the move: the first account created on the new address becomes the owner. `ALLOW_SIGNUP` is `"true"` (since 2026-12-08: friends register their own accounts).

## Update

```
cd apps/relay
npx wrangler d1 migrations apply tvmcp-relay --remote   # schema changes only, always BEFORE the deploy
npm run deploy
```

Migrations are additive, so the old code runs on the new schema; new code may not run on the old one. Remote D1 has
`0002_plans.sql` since 2026-12-12.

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
6. Secrets: none are required. Optional later: `CONSENT_SECRET` if remembered consent is added
   (`npx wrangler secret put CONSENT_SECRET`).
7. Open the relay URL and create the first account with a passkey. Keep `ALLOW_SIGNUP` `"false"` afterwards
   (`wrangler.jsonc` `vars`; only the first account ever may register without it).
8. Build the TV app with `TVMCP_RELAY_URL=https://<relay>` ([build and install](build-and-install.md)), then pair
   and connect chat apps: [connect chat apps](../getting-started/connect-chat-apps.md).

Clearing D1/KV deletes every account, pairing and grant (see
[reconnect after a relay reset](../getting-started/connect-chat-apps.md#reconnect-after-a-relay-reset)).
