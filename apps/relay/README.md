# Relay

Developer README for `apps/relay`: layout, develop, test.

Cloudflare Worker: chat apps (Claude, ChatGPT, Gemini; web/phone) drive a paired Android TV from anywhere.

- How it works, sign-in, consent, limits: [remote relay](../../docs/architecture/remote-relay.md)
- Free/Pro, coupons, PayPal: [plans and payments](../../docs/architecture/plans-and-payments.md)
- TV endpoints, tool errors: [protocol/relay.md](../../protocol/relay.md)
- Set up, deploy, secrets: [deploy the relay](../../docs/guides/deploy-relay.md)
- Use: [connect chat apps](../../docs/getting-started/connect-chat-apps.md)

## Routes

| Route | What |
|---|---|
| `/mcp` | MCP Streamable HTTP (stateless, JSON), OAuth 2.1 bearer tokens. `initialize` ignores the `MCP-Protocol-Version` header (Gemini sends `2025-11-25`); other methods answer 400 to an unknown one (ChatGPT's first request sends `2026-07-28`, then falls back to `2025-06-18`) |
| `/authorize`, `/register`, `/token`, `/.well-known/*` | OAuth (`@cloudflare/workers-oauth-provider`), own consent page |
| `/` | Signed out: landing. Signed in: account (TVs, AI apps, plan, IR remotes, security) |
| `/pair` | Link a TV by code |
| `/pricing`, `/privacy`, `/terms`, `/.well-known/security.txt`, `/apk` | Public pages, TV app download |
| `/tv/*` | TV: pairing, unpairing, WebSocket |
| `/paypal/webhook` | PayPal subscription events, verified with PayPal |

Daily Cron Trigger: deletes expired pairings, challenges, sessions, rate-limit counters; checks overdue subscriptions.

## Layout

| Path | What |
|---|---|
| `src/index.ts` | Router; wraps all in OAuth provider |
| `src/oauth.ts` | OAuthProvider setup (one per origin) |
| `src/mcp.ts` | `/mcp` handler, tool list |
| `src/guide.ts` | The model guide as the relay serves it |
| `src/tool-call.ts` | One tool call: `tv` resolution, Free limit, forwarding or IR, log |
| `src/contract.ts`, `src/tool-result.ts` | Bundled TV contract; the relay's own tool errors |
| `src/script-tool.ts` | `run_script`: what the model reads, arguments, which instance runs it |
| `src/script-run.ts`, `src/script-result.ts` | One run: what a script may call, when it ends, limits; its answer |
| `src/details-tool.ts` | `show_details`: input, checks, allowed picture hosts, result |
| `src/resources.ts` | MCP resources: the details card |
| `src/tvlink.ts` | `TvLink` Durable Object: a TV's socket; a second instance runs its scripts |
| `src/sandbox.ts` | QuickJS sandbox for AI-written JavaScript ([scripts](../../docs/architecture/remote-relay.md#scripts)) |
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
| `src/pages/details-card.ts` | The [details card](../../docs/architecture/remote-relay.md#details-card) AI apps show: a page of its own, inline styles and script |
| `src/pages/styles.ts`, `script.ts`, `assets.ts` | Stylesheet ([frosted glass](../../docs/reference/design-language.md); one `GLASS` list of panes), script, versioned URLs |
| `src/pages/security.ts` | Security headers (CSP: nothing inline, SVG included; Cloudflare visit counting on public pages only) |
| `src/generated/tools.json` | `protocol/bundle.py` output (committed; `npm run gen` refreshes) |
| `src/generated/tokens.ts` | Colours + glass: `design/generate.py` output from `design/tokens.json` (committed) |
| `scripts/coupons.mjs` | Owner tool: coupons, Pro grants |
| `scripts/paypal-setup.mjs` | Owner tool: product, plans, webhook in PayPal |
| `migrations/` | D1 schema |
| `test/` | vitest in workerd (`@cloudflare/vitest-plugin`), fake TV WebSocket client, fake Tuya cloud |

## Plans and coupons

Free: daily relay-call limit (`FREE_CALLS_PER_DAY`, `src/plans.ts`); Pro: none. Rules: [plans](../../docs/architecture/plans-and-payments.md). Owner tool works on D1 via wrangler; needs Node 24.2+, always `--local` or `--remote`:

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
