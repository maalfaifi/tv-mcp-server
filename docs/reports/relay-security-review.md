# Relay security review (pre-launch, 2026-12-11)

Scope: `apps/relay` (Worker, OAuth via `@cloudflare/workers-oauth-provider` 1.4.0, passkeys, sessions, pairing, `TvLink` DO, `/mcp`, `/apk`, pages), TV side (`core/relay/`, auth token). Code read only, nothing run.

Verdict: core design solid (hashed secrets, single-use device codes, constant-time compare, escaped HTML + CSP + frame DENY, Origin checks on every POST, `global_fetch_strictly_public` for CIMD, https-only relay URL on TV, tool-call logs without arguments). Launch blockers were debuggable APK, consent phishing via DCR, missing grant/account management.

## High

H1. Debuggable public APK. Fixed 2026-12-12. `apps/androidtv-mcp-server/AndroidManifest.xml:34` had `android:debuggable="true"`. Anyone with ADB to TV ("Allow full access" turns ADB on) could `run-as` app: read `files/auth_token` (LAN MCP token, full control), attach debugger and pull relay device secret after Keystore unwrap, or inject code.
Fixed: release build not debuggable, `build.sh` enforces it ([builds](../guides/build-and-install.md#release-and-debug-builds)); live at `/apk` since 2026-12-12.

H2. Consent phishing via open DCR. Fixed 2026-12-12. `src/oauth.ts:22` (`/register` open), `src/pages/authorize.ts:13-22`. Attacker registers client named "Claude" with redirect `https://evil.example/cb`, sends victim an `/authorize` link; one "Allow" gives attacker token for all victim's TVs (screen, typing, apps). DCR clients have no `clientDomain`. Page said "not verified" and showed host, in small muted text. Proposed: allowlist redirect hosts of known AI clients (claude.ai, chatgpt.com, gemini/google), typed confirmation otherwise: not done.
Fixed: red warning + required checkbox for every remote app (DCR and CIMD), host as heading for DCR, `/register` 60/h/IP.

H3. No way to see or revoke AI grants. Fixed 2026-12-12. `src/pages/authorize.ts:85` (`revokeExistingGrants: false`), `src/pages/account.ts` (no grant list). Leaked/stolen OAuth token or phished grant (H2) stayed valid until refresh expiry; unpairing TV or signing out did not touch it. Used `OAUTH_PROVIDER.listUserGrants`/`revokeGrant`; explicit `accessTokenTTL` and refresh TTL.
Fixed: "Connected apps" + Disconnect, "Sign out everywhere"; access tokens 1 h, grants 90 days idle.

H4. No account deletion. Fixed 2026-12-12. Nothing deleted `users` rows (cascade removes passkeys, sessions, links) or user's OAuth grants in KV. Needed for privacy policy (GDPR/CCPA erasure). Delete = sameOrigin POST + recent passkey re-auth: revoke grants, unpair each TV (DO `unpair()`), `DELETE FROM users`.
Fixed: "Delete account" on account page, needs sign-in from last 10 min.

## Medium

M1. Pairing hijack by link (reverse pairing). Fixed 2026-12-12; one gap left. `src/pages/pair.ts:27-60`. Attacker starts `/tv/init` on own device, sends `/pair?code=XXXX` ("link your TV"); signed-in victim taps "Link TV" (name prefilled "Living Room"). Attacker's fake TV is then in victim's account: gets victim's AI tool calls (typed text, links, search terms), returns crafted screen text (prompt injection into victim's agent). Proposed also: requesting IP country, warn when account already has a TV (not done).
Fixed: code from URL keeps only first half, person types last 4 letters from TV (wrong ones count toward failure limit); then review with model, pairing age, warning. Left: someone talked into typing letters a stranger sends them; only the warning covers that.

M2. Sign-up abuse, no rate limits on account/OAuth endpoints. Fixed 2026-12-12, with deliberate omissions. `ALLOW_SIGNUP: "true"` (`wrangler.jsonc`), `src/passkeys.ts:128,160` (each options call writes a D1 row), `/auth/*/options`, `/register` (KV), `/mcp` (per-user call rate), `/tv/token` (per-IP). Software authenticators make passkey signup scriptable. Limits via `rateLimit` helper. Cleanup of `rate_limits`/`webauthn_challenges` had run only on `/tv/init` and new challenges.
Fixed: per IP (IPv6: per /64 network), sign-up starts 10/day, sign-in starts 60/h; daily Cron Trigger clean-up (`src/cleanup.ts`). Deliberately not done:
- Per-user `/mcp` burst cap: Free capped at 100 calls/day, Pro granted by owner.
- TV cap per account: owner decision, no TV limits.
- `/tv/token` limit: unknown codes are 256-bit, cost one indexed read; limiter would cost more than it saves.
- Turnstile: add if sign-up abuse shows up.

M3. LAN endpoint plain HTTP with static bearer token. Open. `http://<tv>:8765/mcp`; token in `files/auth_token` (`core/Secrets.java:19`). Anyone on Wi-Fi can sniff it once and control TV. Fix: document "trusted LAN only", toggle to turn LAN endpoint off when relay used, token rotation button; longer term pin TLS or bind to localhost when relay-only. Exists: **New token** button on TV. Left: the rest.

M4. SafetyFloor confirmation answered by the AI, not a human. Open. `core/Confirmations.java` accepts any `confirmed: true` retry matching a server-issued needs-confirmation. Via relay the human is never on the TV; prompt-injected or careless agent can confirm purchases itself. Relay does not bypass the floor (forwards calls verbatim, `src/mcp.ts:149`), but "The TV still asks before purchases" (`authorize.ts:31`) overstates it. Fix: for purchase/sign-out class confirmations require on-TV press or relay-side human approval (push to account page / passkey tap); reword consent text until then. Consent text since reworded (says AI confirms, not you). Left: human approval.

## Low

L1. Session lifetime 30 days, not rotated, no idle timeout (`src/sessions.ts:6`). Partly fixed 2026-12-13. Fix proposed: 7-day sliding, rotate on login, re-auth for sensitive actions (delete account, add passkey).
Fixed: sign-in replaces browser's old session; delete account, add passkey, remove passkey, approve AI app need sign-in from last 10 min (consent shows "Sign in again" first; Deny always works). Left: 30-day lifetime, no idle timeout.
L8. Cannot remove one passkey; stolen session cookie could add attacker passkey or approve attacker's AI app. Found and fixed 2026-12-13: a lost passkey stayed valid. Account page lists passkeys with Remove (never the last; signs out other browsers; AI apps listed there to review); step-up as in L1.
L2. `sameOrigin` trusts `Sec-Fetch-Site` when Origin missing (`src/sessions.ts:52-57`). Open, accepted: fine for browsers; non-browser clients have no cookie. Keep. Consider CSRF token for `/tvs/unpair` and `/authorize` POST anyway.
L3. Pair code in URL (`?code=`) lands in Workers observability logs (and, until M1 fix redirected it, browser history) (`wrangler.jsonc` `observability`). Open, accepted: short-lived (10 min). Set log retention; never log `Authorization` or bodies (none logged now: `src/mcp.ts:135-137` logs tool, tv_id, ms, outcome only).
L4. CIMD fetch: `global_fetch_strictly_public` blocks private ranges; relies on library for size/time limits. Open: verify library caps response size and timeout; pin library version.
L5. TV `hello` fields (model/server) TV-controlled, rendered on pages: escaped (`pages/account.ts:28`), OK.
L6. `/apk` served without integrity info. Open: publish SHA-256 and signing-cert fingerprint on site so Downloader users can verify; keep HTTPS-only.
L7. `notifications/cancelled` fans out to all of a user's TVs (`src/mcp.ts:170-173`). Open: harmless, minor waste.

## Checked, no issue found
XSS: all interpolations through `escapeHtml`, CSP + `X-Frame-Options: DENY`. Open redirect: only provider-validated `redirectTo` (`authorize.ts:36,88`) and fixed `/`. Device code 256-bit, hashed, single use (`pairing.ts:106`); user code 20^8 with per-user failure limit. TV secret hashed, constant-time compare (`db.ts:94-99`). TV pins hostname and https (`core/relay/RelayStore.java:111`, `WebSocketClient.java:81`). Device secret wrapped with Android Keystore; `allowBackup=false`. Tenant isolation: every TV lookup scoped by `user_id` (`db.ts:28-37`, `userOwnsTv`). DumpReceiver gated by `android.permission.DUMP`.
