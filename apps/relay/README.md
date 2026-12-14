# Relay

Developer README for `apps/relay`: what is where, how to develop and test it.

## Purpose

Cloudflare Worker (decision A25) that lets chat apps (Claude, ChatGPT, Gemini; web and phone) drive a paired Android
TV from anywhere. Design: [remote relay](../../docs/architecture/remote-relay.md). Wire contract with the TV:
[protocol/relay.md](../../protocol/relay.md). Deploying: [deploy the relay](../../docs/guides/deploy-relay.md). Using
it: [connect chat apps](../../docs/getting-started/connect-chat-apps.md).

- `/mcp`: MCP Streamable HTTP (stateless, JSON), OAuth 2.1 bearer tokens. Tools = the TV contract
  (`protocol/bundle.py`) with an optional `tv` argument, plus `list_tvs`. Tool errors: `tv-offline`,
  `contract-mismatch`, `unknown-tv`, `timeout`, `plan-limit`. `initialize` ignores the `MCP-Protocol-Version` header (Gemini sends
  `2025-11-25`); ChatGPT's first request sends `2026-07-28`, gets 400, then falls back to `2025-06-18`.
- IR remotes (A26): accounts that link a Tuya cloud project on the account page (`#ir`) also get `ir_remotes`,
  `ir_send`, `ir_channel`, `ir_ac`, which the relay runs against Tuya's IR Control Hub API. Off unless the Worker
  secret `TUYA_KEY_SECRET` is set (`wrangler secret put TUYA_KEY_SECRET`, 32+ random characters); it seals the stored
  Access Secrets, so changing it makes users enter their keys again.
- OAuth (`@cloudflare/workers-oauth-provider`): `/register` (DCR), `/authorize` (our consent page), `/token`
  (PKCE, refresh), Client ID Metadata Documents, RFC 9728 metadata under `/.well-known/`. `/register` allows 60
  registrations per hour per IP, then 429. Access tokens last 1 hour; a grant ends 90 days after its last refresh.
- Consent: every app on a remote host gets a red warning and a required "I started this connection" checkbox. A
  self-registered app (DCR: Gemini) is named by its redirect host, a Client ID Metadata Document app (Claude,
  ChatGPT) by name + domain. No host is exempt: a domain proves who publishes an app, not that its name is honest.
- Pages: `/` signed out (landing) or signed in (account: next step, then TVs, AI apps with the MCP URL, Plan with the
  redeem form and subscription, Security with passkeys (add, list, remove), sign out, sign out everywhere, delete account), `/pair` (link a TV by its
  code), `/authorize` (consent), `/pricing`, `/privacy`, `/terms`. Deleting the account, adding or removing a passkey
  and approving an AI app need a sign-in from the last 10 minutes (`RECENT_MINUTES`, `src/sessions.ts`); removing a
  passkey (never the last) signs out the other browsers. Signing in replaces the browser's old session. Revoked tokens can work for about a minute more elsewhere (KV is eventually consistent).
  Sign-in = passkeys (WebAuthn, user verification required). Per IP: 10 sign-up starts per day, 60 sign-in starts per
  hour, then 429.
- `/pair`: a code in the URL (the TV's QR code) is cut to its first half by a redirect; the person types the last 4
  letters from the TV. Then a review (model, pairing age, warning) and Link TV / Not my TV. 10 wrong codes per user
  block it for 15 minutes.
- Daily Cron Trigger (`wrangler.jsonc`): deletes expired pairings, challenges, sessions and rate-limit counters;
  checks overdue subscriptions.
- `POST /paypal/webhook`: PayPal's subscription events, verified with PayPal.
- TV endpoints: `POST /tv/init`, `POST /tv/token`, `POST /tv/unpair`, `GET /tv/connect` (WebSocket).
- `TvLink` Durable Object (SQLite-backed, one per `tv_id`) holds the TV's socket (hibernation API).
- D1: users, passkeys, sessions, WebAuthn challenges, tvs, user_tvs, pairings, rate limits, coupons, coupon
  redemptions, subscriptions, Tuya links (`migrations/`). KV `OAUTH_KV`: OAuth clients, grants, tokens (hashed by the library).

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
| `src/cleanup.ts` | Daily clean-up of expired rows |
| `src/plans.ts` | Free limit, who has Pro, redeeming coupons |
| `src/subscriptions.ts` | Paid Pro: when it is on sale, syncing from PayPal, cancelling |
| `src/paypal.ts`, `src/paypal-webhook.ts` | PayPal REST client; the webhook endpoint |
| `src/coupon-code.ts` | Coupon code format and hash, shared with `scripts/coupons.mjs` |
| `src/grants.ts` | The user's OAuth grants: connected apps, revoking |
| `src/passkeys.ts`, `src/sessions.ts` | WebAuthn ceremonies, cookie sessions, Origin check |
| `src/db.ts` | D1 queries, slugs, rate limits |
| `src/tuya.ts`, `src/tuya-link.ts`, `src/ir.ts` | Tuya cloud client (signing, IR API); a user's sealed Tuya keys; the IR tools |
| `src/pages/` | Server-rendered pages, one file each (`legal.ts`: privacy and terms); `brand.ts`: name, tagline, prices, support and refund rule |
| `src/pages/shell.ts`, `components.ts`, `icons.ts` | Page frame and message page; shared pieces; our mark and icons |
| `src/pages/styles.ts`, `script.ts`, `assets.ts` | Stylesheet ([frosted glass](../../docs/reference/design-language.md); one `GLASS` list of panes), script, their versioned URLs |
| `src/pages/security.ts` | Security headers (CSP: nothing inline, SVG included) |
| `src/generated/tools.json` | Output of `protocol/bundle.py` (committed; `npm run gen` refreshes it) |
| `src/generated/tokens.ts` | Colours and glass: output of `design/generate.py` from `design/tokens.json` (committed) |
| `scripts/coupons.mjs` | Owner tool: coupons and Pro grants |
| `scripts/paypal-setup.mjs` | Owner tool: product, plans and webhook in PayPal |
| `migrations/` | D1 schema |
| `test/` | vitest in workerd (`@cloudflare/vitest-plugin`), with a fake TV WebSocket client |

## Plans and coupons

Free has a daily limit of relay calls (`FREE_CALLS_PER_DAY` in `src/plans.ts`), Pro has none. Design and rules:
[plans](../../docs/architecture/subscriptions-proposal.md). The owner's tool works on D1 through wrangler; it needs
Node 24.2+ and always `--local` or `--remote`:

```
node scripts/coupons.mjs mint --days 30 --uses 1 --count 5 --redeem-by 2027-01-31 --label "reddit" --local
node scripts/coupons.mjs list --local
node scripts/coupons.mjs revoke <coupon id> --local      # stops new uses; redeemed Pro stays
node scripts/coupons.mjs users --local                   # user ids for grant
node scripts/coupons.mjs grant <user id> lifetime --local
```

`mint` prints the codes once; only hashes are stored. Apply a new migration to the remote D1 **before** deploying the
code that needs it: [deploy order](../../docs/guides/deploy-relay.md#update).

Paid Pro through PayPal is on sale only while its settings are present: [setup](../../docs/guides/deploy-relay.md#paid-pro-paypal). Tests never
use `.dev.vars` PayPal settings (`vitest.config.ts` blanks them) and mock PayPal.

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
