# Remote relay

Relay design: chat apps (Claude, ChatGPT, Gemini; web/phone) drive the TV from anywhere.

Decisions: [decisions](decisions.md). Setup: [connect chat apps](../getting-started/connect-chat-apps.md), [deploy the relay](../guides/deploy-relay.md).

## Goal

Claude on phone (iOS app, claude.ai custom connector) drives TV from anywhere. Claude connectors need public HTTPS MCP server with OAuth 2.1; TV server reachable only on LAN (plain HTTP, bearer token). Cloudflare relay bridges. TV opens **outbound** connection: no port forwarding, no Mac tunnel.

LAN mode unchanged. Relay = second way in, off until TV paired.

## Shape

```
 Claude (iPhone / claude.ai)                 Cloudflare                              TV (LAN)
 ───────────────────────────                 ──────────                              ────────
 MCP client  ──HTTPS, OAuth 2.1──►  Worker  /mcp, /authorize, /token,  ◄──wss (outbound)──  Android TV MCP server
                                    /pair, /tv/init, /tv/token                        relay client → same
                                      │                                               tool dispatcher as /mcp
                                      ├─ TvLink Durable Object (one per TV):
                                      │    holds the TV's WebSocket (hibernation),
                                      │    forwards JSON-RPC, tracks online/offline
                                      ├─ D1: users, tvs, user_tvs, pairings
                                      └─ KV: OAuth grants/tokens (workers-oauth-provider)
```

- **Worker** (`apps/relay/`, TypeScript, wrangler): `workers-oauth-provider` does OAuth 2.1, PKCE, dynamic client registration, `/token`, refresh (what Claude connectors expect). `/mcp` handler: access token → user, picks TV, forwards to that TV's Durable Object.
- **TvLink Durable Object**, one per TV (id = `tv_id`): accepts TV WebSocket (hibernation API), matches requests/responses by id, answers `tv-offline` at once when no socket open or TV silent too long ([keepalive](../../protocol/relay.md#messages)).
- **TV side**: relay client in server app opens `wss://<relay>/tv/connect`, authenticates with device secret, runs each incoming JSON-RPC through same dispatcher as LAN `/mcp`. Safety floor, refs, epochs, confirmations unchanged. No third-party libraries: small RFC 6455 client over `SSLSocket`, as HTTP server is hand-written over `ServerSocket`.

## Why not Upstash Pub/Sub + BLPOP (the first sketch)

- `PUBLISH` reaches only currently connected subscribers. TV reconnecting its SSE drops the command; caller waits out timeout.
- Fixed `BLPOP` timeout (10 s) too short for `tv_wait_for`, `tv_type`, screenshots during playback; offline TV costs full timeout, not fast error.
- One scoped ACL user per TV in third-party store = more moving parts than one Durable Object per TV.

Also rejected: `cloudflared` tunnel (needs always-on Mac/box; hard on TV), router port forwarding (exposes TV's plain-HTTP server).

## Flow 1: pair a TV with an account (RFC 8628 device grant)

Pairing **separate from** connecting Claude. TV paired once to account; Claude's OAuth signs in to that account, sees its TVs.

1. Owner opens server's screen on TV. A TV that is not paired shows one code; **New code** asks for another. Pairing is an action, never stored state: nothing pairs at boot or in the background. TV calls `POST /tv/init` → Worker stores pairing row (`device_code`, `user_code` like `BCDF-GHJK`, expires 10 min, single use), returns them with `verification_uri_complete` = `https://<relay>/pair?code=BCDFGHJK`.
2. TV shows QR + typed code, polls `POST /tv/token` (see [relay.md](../../protocol/relay.md)) (`authorization_pending` / `slow_down` / `expired_token` as RFC 8628). Expired or refused code: pairing ends; the owner presses New code for another. (Up to 0.3.4 pairing was part of "remote control on", so it was stored and resumed: 0.3.4 renewed codes forever, even off screen and after boot. The relay refuses (`access_denied`) codes from those versions still unapproved after 9 min, which stops them.)
3. On phone, QR opens `/pair`: sign in with passkey (see Sign-in), type last 4 letters from TV (link alone must not link a stranger's TV), check model + pairing age, name TV ("Living Room"), Link TV.
4. Worker creates `tv_id` + 32-byte `device_secret` (stores only hash), links TV to user, marks pairing done. Next poll returns `tv_id` + `device_secret` once.
5. TV stores both in private storage (`files/relay/`, like `auth_token`; key wrapped with Android Keystore), shows "Paired with <account label> as Living Room", opens WebSocket.

Reboot: server starts, reads `files/relay/`, reconnects. No re-pairing.
Unpair: on TV (server screen) or relay account page. Both delete link + secret hash; Durable Object closes socket.

## Sign-in: passkeys

Relay pages (account, `/pair`, `/authorize`) sign in with WebAuthn passkeys (Face ID / Touch ID). Why: no passwords to leak/phish, no third-party identity provider to register. First account may register freely; later sign-ups need `ALLOW_SIGNUP=true`. Sessions: random id (hashed in D1), `__Host-` cookie, HttpOnly, Secure, SameSite=Lax; state-changing POSTs check `Origin`. TV wire contract: [protocol/relay.md](../../protocol/relay.md).

## Flow 2: connect Claude (OAuth 2.1)

1. User adds `https://<relay>/mcp` as custom connector in Claude, taps Connect.
2. Claude registers itself (DCR), opens `/authorize`; user signs in with passkey, approves. No QR scan.
3. Claude gets access + refresh token bound to user; refreshes at `/token`.

## Flow 3: a tool call

1. Claude: `tools/call` `screenshot` `{ "tv": "living_room" }` with bearer token.
2. Worker: token → user → `tv_id` (user's only TV if `tv` absent; error listing names if ambiguous) → `TvLink(tv_id)`.
3. Durable Object: no live socket → `tv-offline` error at once ("TV is off or asleep"). Else sends `{ "id": "req_777", "rpc": <JSON-RPC with "tv" removed> }`, awaits reply with per-tool timeout.
4. TV dispatches locally (local ADB screencap, ~1.0-1.4 s), replies `{ "id": "req_777", "rpc": <result> }`.
5. Worker returns TV's JSON-RPC result unchanged (image content included).

Timeouts: `tv_wait_for` = its `timeout_s` + 5 s; all else 30 s. Awaiting in a Durable Object costs wall time, not CPU time.

## MCP surface at the relay

- **Tools**: TV contract's tools unchanged (bundled from `protocol/bundle.py` at build), each with optional `tv` string property added, plus relay-only `list_tvs` (names, online/offline, contract version). `tv` is free string, not enum: clients cache `tools/list`, so a newly paired TV would not appear.
- **Instructions**: `protocol/guide.md` + short relay paragraph (`tv` argument, `list_tvs`, `tv-offline`).
- **Versions**: TV sends contract version in first WebSocket message. Different minor (0.x) than relay's bundle (0.4 relay also serves 0.3 TVs) → calls to that TV fail `contract-mismatch` until one side updated.

## Safety and privacy

- Floor runs on TV: remote calls get same refusals and `needs-confirmation` flow; Claude asks user, repeats call with `confirmed: true`.
- New exposure: control from outside home; screenshots/screen text pass through Cloudflare. Relay never stores/logs tool results; logs: tool name, `tv_id`, duration, outcome.
- No call reaches a TV before pairing. Pairing starts on TV, where remote control can also be turned off. TV shows small indicator while a remote call runs (proposed).
- Pairing codes: 10 min, single use, rate-limited per IP; approving page shows code, asks TV name before linking.
- Device secret and OAuth tokens revocable independently (unpair TV; disconnect Claude).

## Open questions

- Free-plan limits for Durable Objects (SQLite-backed) and WebSocket message size for full-size screenshots.
- Several users per TV (household), per-user policy (kids/guests): later, with the host.
- Whether `apps/ios` still needed once Claude on phone works through relay.
