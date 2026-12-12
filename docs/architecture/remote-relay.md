# Remote relay

Design of the relay that lets chat apps (Claude, ChatGPT, Gemini; web and phone) drive the TV from anywhere.

Status: **built and working 2026-12-07**: `apps/relay/` deployed, MiTV paired, Claude on the iPhone drives it. Decision A25 in [decisions](decisions.md). Setup: [connect chat apps](../getting-started/connect-chat-apps.md), [deploy the relay](../guides/deploy-relay.md).

## Goal

Claude on the phone (iOS app, claude.ai custom connector) drives the TV from anywhere. Claude
connectors need a public HTTPS MCP server with OAuth 2.1, and the TV's server can only be reached on the LAN
(plain HTTP, bearer token, A22). A relay on Cloudflare connects the two. The TV opens an **outbound**
connection to the relay, so there is no port forwarding and no tunnel on a Mac.

LAN mode (A22) stays as it is. The relay is a second way in, off until the TV is paired.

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

- **Worker** (`apps/relay/`, TypeScript, wrangler): `workers-oauth-provider` handles OAuth 2.1, PKCE, dynamic
  client registration, `/token` and refresh, the things Claude connectors expect. The `/mcp` handler resolves the
  user from the access token, picks the TV, and forwards the call to that TV's Durable Object.
- **TvLink Durable Object**, one per TV (id = `tv_id`): accepts the TV's WebSocket with the hibernation API,
  matches requests and responses by id, and answers `tv-offline` at once when no socket is open.
- **TV side**: a relay client in the server app opens `wss://<relay>/tv/connect`, authenticates with its
  device secret, and runs every incoming JSON-RPC message through the same dispatcher the LAN `/mcp` uses. The
  safety floor (A21), refs, epochs and confirmations are unchanged. A19 still holds (no third-party libraries):
  a small RFC 6455 client over `SSLSocket`, as the HTTP server is hand-written over `ServerSocket`.

## Why not Upstash Pub/Sub + BLPOP (the first sketch)

- `PUBLISH` only reaches subscribers connected at that moment. A TV that is reconnecting its SSE drops the
  command, and the caller waits out the timeout.
- Fixed `BLPOP` timeout (10 s) is too short for `tv_wait_for`, `tv_type` and screenshots during playback, and
  an offline TV costs the full timeout instead of a fast error.
- One scoped ACL user per TV in a third-party store is more moving parts than one Durable Object per TV.

Also rejected: a `cloudflared` tunnel (needs a Mac or other box always on; can't run on the TV easily) and router
port forwarding (exposes the TV's plain-HTTP server).

## Flow 1: pair a TV with an account (RFC 8628 device grant)

Pairing is **separate from** connecting Claude. A TV is paired once to an account; Claude's OAuth then signs in
to that account and sees its TVs.

1. The owner turns on "Remote control" on the server's own screen. The TV calls `POST /tv/init` → the Worker
   stores a pairing row (`device_code`, `user_code` like `BCDF-GHJK`, expires in 10 min, single use) and returns
   them with `verification_uri_complete` = `https://<relay>/pair?code=BCDFGHJK`.
2. The TV shows the QR code and the typed code, and polls `POST /tv/token` (see [relay.md](../../protocol/relay.md))
   (`authorization_pending` / `slow_down` / `expired_token` as in RFC 8628).
3. On the phone, the QR opens `/pair`: sign in with a passkey (see Sign-in), type the last 4 letters from the
   TV (a link alone must not link a stranger's TV), check the model and pairing age, name the TV ("Living Room"),
   Link TV.
4. The Worker creates `tv_id` + a 32-byte `device_secret` (stores only its hash), links the TV to the user, and
   marks the pairing done. The next poll returns `tv_id` + `device_secret` once.
5. The TV stores both in its private storage (`files/relay/`, like `auth_token`; key wrapped with the Android
   Keystore), shows "Paired with <account label> as Living Room", and opens the WebSocket.

Reboot: the server starts, reads `files/relay/`, reconnects. No re-pairing.
Unpair: on the TV (server screen) or on the relay's account page. Both delete the link and the secret hash; the
Durable Object closes the socket.

## Sign-in: passkeys

Relay pages (account, `/pair`, `/authorize`) sign in with WebAuthn passkeys (Face ID / Touch ID), decided
2026-12-07: no passwords to leak or phish, no third-party identity provider to register. The first account may
register freely; later sign-ups need `ALLOW_SIGNUP=true`. Sessions: random id (hashed in D1), `__Host-` cookie,
HttpOnly, Secure, SameSite=Lax; state-changing POSTs check `Origin`. Wire contract with the TV:
[protocol/relay.md](../../protocol/relay.md).

## Flow 2: connect Claude (OAuth 2.1)

1. The user adds `https://<relay>/mcp` as a custom connector in Claude and taps Connect.
2. Claude registers itself (DCR), opens `/authorize`; the user signs in with a passkey and
   approves. No QR scanning in this flow.
3. Claude gets an access token + refresh token bound to the user. Expiry: Claude refreshes at `/token`.

## Flow 3: a tool call

1. Claude: `tools/call` `screenshot` `{ "tv": "living_room" }` with the bearer token.
2. Worker: token → user → `tv_id` (the user's only TV if `tv` is absent; error listing names if ambiguous)
   → `TvLink(tv_id)`.
3. Durable Object: no socket → `tv-offline` error at once ("TV is off or asleep"). Else it sends
   `{ "id": "req_777", "rpc": <JSON-RPC with "tv" removed> }` and awaits the reply with a per-tool timeout.
4. TV: dispatches locally (local ADB screencap, ~1.0-1.4 s), replies `{ "id": "req_777", "rpc": <result> }`.
5. Worker returns the TV's JSON-RPC result unchanged (image content included).

Timeouts: `tv_wait_for` = its `timeout_s` + 5 s; everything else 30 s. Awaiting in a Durable Object costs wall
time, not CPU time.

## MCP surface at the relay

- **Tools**: the TV contract's tools, unchanged (bundled from `protocol/bundle.py` at build time), each with an
  optional `tv` string property added, plus a relay-only `list_tvs` (names, online/offline, contract version).
  `tv` is a free string, not an enum: clients cache `tools/list`, so a newly paired TV would not appear.
- **Instructions**: `protocol/guide.md` plus a short relay paragraph (`tv` argument, `list_tvs`, `tv-offline`).
- **Versions**: the TV sends its contract version in its first WebSocket message. A different minor (0.x) than
  the relay's bundle → calls to that TV fail with `contract-mismatch` until one side is updated.

## Safety and privacy

- The floor runs on the TV, so remote calls get the same refusals and `needs-confirmation` flow (A21); Claude
  asks the user, then repeats the call with `confirmed: true`.
- New exposure: control from outside the home, and screenshots/screen text pass through Cloudflare. The relay
  never stores or logs tool results; logs keep only tool name, `tv_id`, duration, outcome.
- Remote control is off by default; turning it on and pairing happen only on the TV. The TV shows a small
  indicator while a remote call runs (proposed).
- Pairing codes: 10 min, single use, rate-limited per IP; the approving page shows the code and asks for the TV's
  name before linking.
- Device secret and OAuth tokens are revocable independently (unpair TV; disconnect Claude).

## Open questions

- Domain and Cloudflare account; free plan limits for Durable Objects (SQLite-backed) and WebSocket message
  size for full-size screenshots.
- Several users per TV (household) and per-user policy (kids/guests, A15): later, with the host.
- Whether `apps/ios` (A1, A3) is still needed once Claude on the phone works through the relay.

## Work, in order

1. `apps/relay/`: Worker + OAuth provider + D1 schema + pairing pages + TvLink DO; a fake TV client for tests.
2. Server: relay client, pairing UI on the server screen, `files/relay/` storage, unpair. Tests on the Mac JVM.
3. Live: pair the MiTV, connect Claude on the iPhone, run the live suite through the relay.
