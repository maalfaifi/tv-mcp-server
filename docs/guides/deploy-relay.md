# Deploy the relay

Set up, deploy and update the Cloudflare Worker relay in `apps/relay/`. Development and tests:
[relay README](../../apps/relay/README.md). Design: [remote relay](../architecture/remote-relay.md).

## Current deployment

`https://tvmcp-relay.mohda1415.workers.dev` (2026-12-07). D1 `tvmcp-relay` and KV `OAUTH_KV` ids are in
`wrangler.jsonc`. The first account exists; `ALLOW_SIGNUP` stays `"false"`.

## Update

```
cd apps/relay
npm run deploy
npx wrangler d1 migrations apply tvmcp-relay --remote   # schema changes only
```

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
