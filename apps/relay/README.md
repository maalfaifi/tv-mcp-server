# apps/relay: remote relay (A25)

Cloudflare Worker that lets Claude (iPhone app, claude.ai custom connector) drive a paired Android TV from
anywhere. Design: [docs/remote-relay.md](../../docs/remote-relay.md). Wire contract with the TV:
[protocol/relay.md](../../protocol/relay.md).

- `/mcp`: MCP Streamable HTTP (stateless, JSON), OAuth 2.1 bearer tokens. Tools = the TV contract
  (`protocol/bundle.py`) with an optional `tv` argument, plus `list_tvs`. Tool errors: `tv-offline`,
  `contract-mismatch`, `unknown-tv`, `timeout`.
- OAuth (`@cloudflare/workers-oauth-provider`): `/register` (DCR), `/authorize` (our consent page), `/token`
  (PKCE, refresh), Client ID Metadata Documents, RFC 9728 metadata under `/.well-known/`.
- Pages: `/` (account: TVs, rename, unpair, add passkey, connector URL, sign out), `/pair` (approve a TV's
  code), `/authorize` (consent). Sign-in = passkeys (WebAuthn, user verification required).
- TV endpoints: `POST /tv/init`, `POST /tv/token`, `POST /tv/unpair`, `GET /tv/connect` (WebSocket).
- `TvLink` Durable Object (SQLite-backed, one per `tv_id`) holds the TV's socket (hibernation API).
- D1: users, passkeys, sessions, WebAuthn challenges, tvs, user_tvs, pairings, rate limits
  (`migrations/`). KV `OAUTH_KV`: OAuth clients, grants, tokens (hashed by the library).

Sign-up: the first account ever may register; after that only with `ALLOW_SIGNUP` = `"true"`
(`wrangler.jsonc` `vars`). Secrets at rest are SHA-256 hashes (device codes, device secrets, session ids). Logs
keep tool name, `tv_id`, duration and outcome only.

## Layout

| Path | What |
|---|---|
| `src/index.ts` | Router; wraps everything in the OAuth provider |
| `src/oauth.ts` | OAuthProvider setup (one per origin) |
| `src/mcp.ts` | `/mcp` handler, tool list, `tv` resolution |
| `src/tvlink.ts` | `TvLink` Durable Object |
| `src/pairing.ts` | `/tv/*` endpoints, pairing approval |
| `src/passkeys.ts`, `src/sessions.ts` | WebAuthn ceremonies, cookie sessions, Origin check |
| `src/db.ts` | D1 queries, slugs, rate limits |
| `src/pages/` | Server-rendered pages, the pages' script and stylesheet |
| `src/generated/tools.json` | Output of `protocol/bundle.py` (committed; `npm run gen` refreshes it) |
| `migrations/` | D1 schema |
| `test/` | vitest in workerd (`@cloudflare/vitest-plugin`), with a fake TV WebSocket client |

## Develop and test

```
cd apps/relay
npm ci
npm test          # tools.json freshness, tsc, vitest (D1 migrations applied in tests)
npm run gen       # after changing protocol/: regenerate src/generated/tools.json, commit it
npm run dev       # local: wrangler dev on http://localhost:8787 (local D1/KV; apply migrations first:
                  #   npx wrangler d1 migrations apply tvmcp-relay --local)
```

`./test.sh` does the same and is run by the repo's `scripts/test.sh`.

## Deployed

`https://tvmcp-relay.mohda1415.workers.dev` (2026-12-07). D1 `tvmcp-relay` and KV `OAUTH_KV` ids are in
`wrangler.jsonc`. Redeploy: `npm run deploy`; schema changes: `npx wrangler d1 migrations apply tvmcp-relay --remote`.

## Setup (one time, manual, for a new account)

1. Log in: `npx wrangler login`.
2. D1: `npx wrangler d1 create tvmcp-relay`; put the printed `database_id` in `wrangler.jsonc`
   (`database_id`).
3. KV: `npx wrangler kv namespace create OAUTH_KV`; put the printed `id` in `wrangler.jsonc`
   (`OAUTH_KV` `id`).
4. Schema: `npx wrangler d1 migrations apply tvmcp-relay --remote`.
5. Deploy: `npm run deploy`. Note the URL (`https://tvmcp-relay.<account>.workers.dev`) or add a custom
   domain in `wrangler.jsonc` (`routes` with `custom_domain: true`). The passkey rpID is the host, so pick the
   final host before creating the account.
6. Secrets: none are required. Optional later: `CONSENT_SECRET` if remembered consent is added
   (`npx wrangler secret put CONSENT_SECRET`).
7. Open the relay URL, create the first account with a passkey. Keep `ALLOW_SIGNUP` `"false"` afterwards.
8. On the TV: set the relay URL in the server app, turn on Remote control, scan the QR code, approve on `/pair`.
9. In Claude: Settings → Connectors → Add custom connector → `https://<relay>/mcp` → Connect → approve.
