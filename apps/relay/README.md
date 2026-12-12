# Relay

Developer README for `apps/relay`: what is where, how to develop and test it.

## Purpose

Cloudflare Worker (decision A25) that lets chat apps (Claude, ChatGPT, Gemini; web and phone) drive a paired Android
TV from anywhere. Design: [remote relay](../../docs/architecture/remote-relay.md). Wire contract with the TV:
[protocol/relay.md](../../protocol/relay.md). Deploying: [deploy the relay](../../docs/guides/deploy-relay.md). Using
it: [connect chat apps](../../docs/getting-started/connect-chat-apps.md).

- `/mcp`: MCP Streamable HTTP (stateless, JSON), OAuth 2.1 bearer tokens. Tools = the TV contract
  (`protocol/bundle.py`) with an optional `tv` argument, plus `list_tvs`. Tool errors: `tv-offline`,
  `contract-mismatch`, `unknown-tv`, `timeout`. `initialize` ignores the `MCP-Protocol-Version` header (Gemini sends
  `2025-11-25`); ChatGPT's first request sends `2026-07-28`, gets 400, then falls back to `2025-06-18`.
- OAuth (`@cloudflare/workers-oauth-provider`): `/register` (DCR), `/authorize` (our consent page), `/token`
  (PKCE, refresh), Client ID Metadata Documents, RFC 9728 metadata under `/.well-known/`. `/register` allows 60
  registrations per hour per IP, then 429. Access tokens last 1 hour; a grant ends 90 days after its last refresh.
- Consent: every app on a remote host gets a red warning and a required "I started this connection" checkbox. A
  self-registered app (DCR: Gemini) is named by its redirect host, a Client ID Metadata Document app (Claude,
  ChatGPT) by name + domain. No host is exempt: a domain proves who publishes an app, not that its name is honest.
- Pages: `/` (account: TVs, rename, unpair, connected apps, add passkey, connector URL, sign out, sign out
  everywhere, delete account), `/pair` (approve a TV's code), `/authorize` (consent). Deleting needs a sign-in from
  the last 10 minutes. Revoked tokens can work for about a minute more elsewhere (KV is eventually consistent).
  Sign-in = passkeys (WebAuthn, user verification required).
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
| `src/grants.ts` | The user's OAuth grants: connected apps, revoking |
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
