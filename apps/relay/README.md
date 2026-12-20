# Relay

Developer README for `apps/relay`: layout, develop, test.

## Purpose

Cloudflare Worker: chat apps (Claude, ChatGPT, Gemini; web/phone) drive paired Android TV from anywhere. Design:
[remote relay](../../docs/architecture/remote-relay.md). TV wire contract: [protocol/relay.md](../../protocol/relay.md).
Deploy: [deploy the relay](../../docs/guides/deploy-relay.md). Use: [connect chat apps](../../docs/getting-started/connect-chat-apps.md).

- `/mcp`: MCP Streamable HTTP (stateless, JSON), OAuth 2.1 bearer tokens. Tools = TV contract (`protocol/bundle.py`) + optional `tv` arg, plus `list_tvs`. Tool errors: `tv-offline`, `contract-mismatch`, `unknown-tv`, `timeout`, `plan-limit`. `initialize` ignores `MCP-Protocol-Version` header (Gemini sends `2025-11-25`; ChatGPT's first request sends `2026-07-28`, gets 400, falls back to `2025-06-18`).
- IR remotes: accounts linking a Tuya cloud project (account page `#ir`) also get `ir_remotes`, `ir_send`, `ir_channel`, `ir_ac`, run by relay against Tuya's IR Control Hub API. Off unless Worker secret `TUYA_KEY_SECRET` set (`wrangler secret put TUYA_KEY_SECRET`, 32+ random chars); seals stored Access Secrets, so changing it = users re-enter keys.
- OAuth (`@cloudflare/workers-oauth-provider`): `/register` (DCR), `/authorize` (own consent page), `/token` (PKCE, refresh), Client ID Metadata Documents, RFC 9728 metadata under `/.well-known/`. `/register`: 60/h per IP, then 429. Access tokens 1 h; grant ends 90 days after last refresh.
- Consent: every app on a remote host gets red warning + required "I started this connection" checkbox. Self-registered app (DCR: Gemini) named by redirect host; CIMD app (Claude, ChatGPT) by name + domain. No host exempt: domain proves who publishes an app, not that its name is honest.
- Pages: `/` signed out (landing) or signed in (account: next step, TVs, AI apps with MCP URL, Plan with redeem form + subscription, Security with passkeys (add, list, remove), sign out, sign out everywhere, delete account), `/pair` (link TV by code), `/authorize` (consent), `/pricing`, `/privacy`, `/terms`, `/.well-known/security.txt` (contact: `CONTACT_EMAIL`, `src/pages/brand.ts`). Delete account, add/remove passkey, approve AI app need sign-in from last 10 min (`RECENT_MINUTES`, `src/sessions.ts`); removing a passkey (never the last) signs out other browsers. Signing in replaces browser's old session. Revoked tokens may work ~1 min more elsewhere (KV eventually consistent). Sign-in = passkeys (WebAuthn, user verification required). Per IP: 10 sign-up starts/day, 60 sign-in starts/h, then 429.
- `/pair`: code in URL (TV's QR) cut to first half by redirect; person types last 4 letters from TV. Then review (model, pairing age, warning) and Link TV / Not my TV. 10 wrong codes per user block 15 min.
- Daily Cron Trigger (`wrangler.jsonc`): deletes expired pairings, challenges, sessions, rate-limit counters; checks overdue subscriptions.
- `POST /paypal/webhook`: PayPal subscription events, verified with PayPal.
- TV endpoints: `POST /tv/init`, `POST /tv/token`, `POST /tv/unpair`, `GET /tv/connect` (WebSocket).
- `TvLink` Durable Object (SQLite-backed, one per `tv_id`) holds TV socket (hibernation API).
- D1: users, passkeys, sessions, WebAuthn challenges, tvs, user_tvs, pairings, rate limits, coupons, coupon redemptions, subscriptions, Tuya links (`migrations/`). KV `OAUTH_KV`: OAuth clients, grants, tokens (hashed by library).

Sign-up: first account ever may register; after that only with `ALLOW_SIGNUP` = `"true"` (`wrangler.jsonc` `vars`). Secrets at rest = SHA-256 hashes (device codes, device secrets, session ids). Logs: tool name, `tv_id`, duration, outcome only.

## Layout

| Path | What |
|---|---|
| `src/index.ts` | Router; wraps all in OAuth provider |
| `src/oauth.ts` | OAuthProvider setup (one per origin) |
| `src/mcp.ts` | `/mcp` handler, tool list, `tv` resolution |
| `src/tvlink.ts` | `TvLink` Durable Object |
| `src/pairing.ts` | `/tv/*` endpoints, pairing approval |
| `src/cleanup.ts` | Daily clean-up of expired rows |
| `src/plans.ts` | Free limit, who has Pro, redeeming coupons |
| `src/subscriptions.ts` | Paid Pro: on sale or not, PayPal sync, cancel |
| `src/paypal.ts`, `src/paypal-webhook.ts` | PayPal REST client; webhook endpoint |
| `src/coupon-code.ts` | Coupon code format + hash, shared with `scripts/coupons.mjs` |
| `src/grants.ts` | User's OAuth grants: connected apps, revoking |
| `src/passkeys.ts`, `src/sessions.ts` | WebAuthn ceremonies, cookie sessions, Origin check |
| `src/db.ts` | D1 queries, slugs, rate limits |
| `src/tuya.ts`, `src/tuya-link.ts`, `src/ir.ts` | Tuya cloud client (signing, IR API); user's sealed Tuya keys; IR tools |
| `src/pages/` | Server-rendered pages, one file each (`legal.ts`: privacy, terms); `brand.ts`: name, tagline, description, prices, support, refund rule |
| `src/pages/shell.ts`, `components.ts`, `icons.ts` | Page frame + message page; shared pieces; our mark + icons |
| `src/pages/hero.ts` | Landing page's animated scene: SVG + its Web Animations part of `/app.js` |
| `src/pages/styles.ts`, `script.ts`, `assets.ts` | Stylesheet ([frosted glass](../../docs/reference/design-language.md); one `GLASS` list of panes), script, versioned URLs |
| `src/pages/security.ts` | Security headers (CSP: nothing inline, SVG included; Cloudflare visit counting on public pages only) |
| `src/generated/tools.json` | `protocol/bundle.py` output (committed; `npm run gen` refreshes) |
| `src/generated/tokens.ts` | Colours + glass: `design/generate.py` output from `design/tokens.json` (committed) |
| `scripts/coupons.mjs` | Owner tool: coupons, Pro grants |
| `scripts/paypal-setup.mjs` | Owner tool: product, plans, webhook in PayPal |
| `migrations/` | D1 schema |
| `test/` | vitest in workerd (`@cloudflare/vitest-plugin`), fake TV WebSocket client |

## Plans and coupons

Free: daily relay-call limit (`FREE_CALLS_PER_DAY`, `src/plans.ts`); Pro: none. Rules: [plans](../../docs/architecture/subscriptions-proposal.md). Owner tool works on D1 via wrangler; needs Node 24.2+, always `--local` or `--remote`:

```
node scripts/coupons.mjs mint --days 30 --uses 1 --count 5 --redeem-by 2027-01-31 --label "reddit" --local
node scripts/coupons.mjs list --local
node scripts/coupons.mjs revoke <coupon id> --local      # stops new uses; redeemed Pro stays
node scripts/coupons.mjs users --local                   # user ids for grant
node scripts/coupons.mjs grant <user id> lifetime --local
```

`mint` prints codes once; only hashes stored. Apply new migration to remote D1 **before** deploying code needing it: [deploy order](../../docs/guides/deploy-relay.md#update).

Paid Pro (PayPal) on sale only while its settings present: [setup](../../docs/guides/deploy-relay.md#paid-pro-paypal). Tests never use `.dev.vars` PayPal settings (`vitest.config.ts` blanks them), mock PayPal.

## Develop and test

```
cd apps/relay
npm ci
npm test          # tools.json freshness, tsc, vitest (D1 migrations applied in tests)
npm run gen       # after changing protocol/: regenerate src/generated/tools.json, commit it
npm run dev       # local: wrangler dev on http://localhost:8787 (local D1/KV; apply migrations first:
                  #   npx wrangler d1 migrations apply tvmcp-relay --local)
```

`./test.sh` does same; run by repo's `scripts/test.sh`.
