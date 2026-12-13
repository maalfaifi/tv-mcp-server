# Relay security review (pre-launch, 2026-12-11)

Scope: `apps/relay` (Worker, OAuth via `@cloudflare/workers-oauth-provider` 1.4.0, passkeys, sessions, pairing,
`TvLink` DO, `/mcp`, `/apk`, pages) and the TV side (`core/relay/`, auth token). Code read only, nothing run.

Verdict: core design solid (hashed secrets, single-use device codes, constant-time compare, escaped HTML + CSP +
frame DENY, Origin checks on every POST, `global_fetch_strictly_public` for CIMD, https-only relay URL on the TV,
tool-call logs without arguments). Launch blockers are the debuggable APK, consent phishing via DCR, and the missing
grant/account management.

## High

H1. Public APK is `android:debuggable="true"`. `apps/androidtv-mcp-server/AndroidManifest.xml:34`.
Anyone with ADB to the TV (and "Allow full access" turns ADB on) can `run-as` the app: read `files/auth_token`
(LAN MCP token, full control), attach a debugger and pull the relay device secret after Keystore unwrap, or inject
code. Fix: release build without `debuggable`; a debug variant for dev only; build.sh flag; move dev token readout
to an on-screen/QR path.
**Fixed 2026-12-12**: release build is not debuggable, `build.sh` enforces it ([builds](../guides/build-and-install.md#release-and-debug-builds)); live at `/apk` since 2026-12-12.

H2. Consent phishing through open DCR. `src/oauth.ts:22` (`/register` open), `src/pages/authorize.ts:13-22`.
Anyone registers a client named "Claude" with redirect `https://evil.example/cb`, sends the victim an
`/authorize` link; one "Allow" gives the attacker a token for all the victim's TVs (screen, typing, apps).
The page says "not verified" and shows the host, but in small muted text. Fix: for DCR clients (no
`clientDomain`) show a red warning naming the redirect host as the destination, and do not render the
self-claimed name as the heading (use the host); optionally allowlist redirect hosts of known AI clients
(claude.ai, chatgpt.com, gemini/google) and require a typed confirmation otherwise; rate-limit `/register`.
Fixed 2026-12-12: red warning + required checkbox for every remote app (DCR and CIMD), host as heading for DCR, `/register` 60/h/IP.

H3. No way to see or revoke AI grants; grants never revoked. `src/pages/authorize.ts:85`
(`revokeExistingGrants: false`), `src/pages/account.ts` (no grant list). A leaked/stolen OAuth token or a phished
grant (H2) stays valid until refresh expiry; unpairing a TV or signing out does not touch it. Fix: account page
"Connected apps" list via `OAUTH_PROVIDER.listUserGrants`/`revokeGrant`; "Sign out everywhere" (delete all
sessions + grants); set explicit short `accessTokenTTL` and a refresh TTL.
Fixed 2026-12-12: "Connected apps" + Disconnect, "Sign out everywhere"; access tokens 1 h, grants 90 days idle.

H4. No account deletion. Nothing deletes `users` rows (cascade would remove passkeys, sessions, links) or the
user's OAuth grants in KV. Needed for the privacy policy (GDPR/CCPA erasure). Fix: "Delete account" POST
(sameOrigin + recent passkey re-auth): revoke grants, unpair each TV (DO `unpair()`), `DELETE FROM users`.
Fixed 2026-12-12: "Delete account" on the account page, needs a sign-in from the last 10 minutes.

## Medium

M1. Pairing hijack by link (reverse pairing). `src/pages/pair.ts:27-60`. An attacker starts `/tv/init` on their
own device and sends `/pair?code=XXXX` ("link your TV"); a signed-in victim taps "Link TV" (name prefilled
"Living Room"). The attacker's fake TV is now in the victim's account: it receives the victim's AI tool calls
(typed text, links, search terms) and returns crafted screen text (prompt injection into the victim's agent).
Fix: show TV model + pairing age + requesting IP country; require the user to type the code shown on the TV
(do not prefill from the URL, or prefill only half); warn when an account already has a TV.
Fixed 2026-12-12: a code from a URL keeps only its first half, the person types the last 4 letters from the TV (wrong
ones count toward the failure limit); then a review with model, pairing age and a warning. Left: someone talked into
typing letters a stranger sends them; only the warning covers that.

M2. Signup abuse, no rate limits on account/OAuth endpoints. `ALLOW_SIGNUP: "true"` (`wrangler.jsonc`),
`src/passkeys.ts:128,160` (each options call writes a D1 row), `/register` (KV), `/mcp` (per-user call rate),
`/tv/token` (per-IP). Software authenticators make passkey signup scriptable. Fix: Cloudflare rate-limit rules or
the `rateLimit` helper per IP on `/auth/*/options`, `/register`, `/tv/token`; per-user cap on `/mcp` calls and
on TVs per account; Turnstile on signup; periodic cleanup of `rate_limits`/`webauthn_challenges` (today only on
`/tv/init` and on new challenges).
Fixed 2026-12-12: per IP (IPv6: per /64 network), sign-up starts 10/day and sign-in starts 60/h; daily Cron Trigger clean-up
(`src/cleanup.ts`). Deliberately not done:
- Per-user `/mcp` burst cap: Free is capped at 100 calls/day, Pro is granted by the owner.
- TV cap per account: owner decision, no TV limits.
- `/tv/token` limit: unknown codes are 256-bit and cost one indexed read; the limiter would cost more than it saves.
- Turnstile: add it if sign-up abuse shows up.

M3. LAN MCP endpoint is plain HTTP with a static bearer token. `http://<tv>:8765/mcp`; token in
`files/auth_token` (`core/Secrets.java:19`). Anyone on the Wi-Fi can sniff it once and control the TV. Fix:
document "trusted LAN only", add a toggle to turn the LAN endpoint off when the relay is used, token rotation
button; longer term pin TLS or bind to localhost when relay-only.

M4. SafetyFloor confirmation is answered by the AI, not a human. `core/Confirmations.java` accepts any
`confirmed: true` retry matching a server-issued needs-confirmation. Through the relay the human is never on the
TV; a prompt-injected or careless agent can confirm purchases itself. The relay does not bypass the floor (it
forwards calls verbatim, `src/mcp.ts:149`), but "The TV still asks before purchases" (`authorize.ts:31`) overstates
it. Fix: for purchase/sign-out class confirmations require an on-TV press or a relay-side human approval
(push to account page / passkey tap); reword consent text until then.

## Low

L1. Session lifetime 30 days, not rotated, no idle timeout (`src/sessions.ts:6`). Fix: 7-day sliding, rotate on
login, re-auth for sensitive actions (delete account, add passkey).
Fixed 2026-12-13: sign-in replaces the browser's old session; delete account, add a passkey, remove a passkey and
approve an AI app need a sign-in from the last 10 minutes (consent shows "Sign in again" first; Deny always works).
Left: 30-day lifetime, no idle timeout.
L8. Found 2026-12-13: no way to remove one passkey (a lost one stayed valid), and a stolen session cookie could add an
attacker passkey or approve an attacker's AI app. Fixed 2026-12-13: account page lists passkeys with Remove (never the
last; signs out other browsers; AI apps listed there to review); step-up as in L1.
L2. `sameOrigin` trusts `Sec-Fetch-Site` when Origin is missing (`src/sessions.ts:52-57`): fine for browsers;
non-browser clients have no cookie. Keep. Consider a CSRF token for `/tvs/unpair` and `/authorize` POST anyway.
L3. Pair code in URL (`?code=`) lands in Workers observability logs (and, until the M1 fix redirected it, browser history) (`wrangler.jsonc`
`observability`). Short-lived (10 min); acceptable. Set log retention; never log `Authorization` or bodies (today
none are logged: `src/mcp.ts:135-137` logs tool, tv_id, ms, outcome only).
L4. CIMD fetch: `global_fetch_strictly_public` blocks private ranges; relies on the library for size/time limits.
Verify library caps response size and timeout; pin library version.
L5. TV `hello` fields (model/server) are TV-controlled and rendered on pages: escaped (`pages/account.ts:28`), OK.
L6. `/apk` served without integrity info. Publish SHA-256 and signing-cert fingerprint on the site so users of
Downloader can verify; keep HTTPS-only.
L7. `notifications/cancelled` fans out to all of a user's TVs (`src/mcp.ts:170-173`): harmless, minor waste.

## Checked, no issue found
XSS: all interpolations through `escapeHtml`, CSP + `X-Frame-Options: DENY`. Open redirect: only provider-validated
`redirectTo` (`authorize.ts:36,88`) and fixed `/`. Device code 256-bit, hashed, single use (`pairing.ts:106`);
user code 20^8 with per-user failure limit. TV secret hashed, constant-time compare (`db.ts:94-99`). TV pins
hostname and https (`core/relay/RelayStore.java:111`, `WebSocketClient.java:81`). Device secret wrapped with
Android Keystore; `allowBackup=false`. Tenant isolation: every TV lookup is scoped by `user_id`
(`db.ts:28-37`, `userOwnsTv`). DumpReceiver gated by `android.permission.DUMP`.
