# Remote relay

How chat apps (Claude, ChatGPT, Gemini; web/phone) drive the TV from anywhere. Why this shape:
[decisions](decisions.md). Wire contract: [protocol/relay.md](../../protocol/relay.md). Setup:
[connect chat apps](../getting-started/connect-chat-apps.md), [deploy the relay](../guides/deploy-relay.md).

Chat apps need a public HTTPS MCP server with OAuth 2.1; the TV server is plain HTTP on the LAN. The relay bridges: the
TV opens an **outbound** connection, so no port forwarding and no computer in between. Second way in beside the LAN, off
until the TV is paired.

## Shape

```
 Chat app (web, phone)              Cloudflare                                    TV (LAN)
 ─────────────────────              ──────────                                    ────────
 MCP client ──HTTPS, OAuth 2.1──►   Worker: /mcp, /authorize, /token,  ◄──wss──   Android TV MCP server
                                    /pair, /tv/*                      (outbound)  relay client → same
                                      │                                           dispatcher as LAN /mcp
                                      ├─ TvLink Durable Object, one per TV:
                                      │    holds the TV's WebSocket (hibernation),
                                      │    forwards JSON-RPC, knows online/offline
                                      ├─ D1: accounts, TVs, pairings, plans, Tuya links
                                      └─ KV: OAuth clients, grants, tokens
```

- **Worker** (`apps/relay/`): `workers-oauth-provider` does OAuth 2.1. `/mcp`: access token → user → TV → its Durable
  Object.
- **TvLink**: matches answers to requests by id. Answers `tv-offline` at once when no socket is open or the TV was silent
  too long ([keepalive](../../protocol/relay.md#messages)).
- **TV side**: a relay client in the server app runs each incoming JSON-RPC message through the same dispatcher as LAN
  `/mcp`: same safety floor, refs, epochs, confirmations. [Internals](../reference/server-internals.md#relay-client).

## Pair a TV with an account

Separate from connecting an AI app: the TV is paired once to an account; an AI app signs in to that account and sees its
TVs. RFC 8628 device grant:

1. Owner opens the app on an unpaired TV: it shows one code and a QR; **New code** asks for another. Nothing pairs at boot
   or in the background.
2. QR opens `/pair` on the phone: sign in, type the last 4 letters from the TV (the link alone must not link a stranger's
   TV), check model + pairing age, name the TV, **Link TV** or **Not my TV**.
3. The TV's next poll returns `tv_id` + device secret once (relay keeps only the hash). TV stores them, connects, and
   reconnects by itself after a reboot.

Codes: 10 min, single use, limited per IP; 10 wrong codes per user block 15 min. Expired or refused: pairing ends until
the owner asks again. Unpair on the TV or the account page: both delete link and secret, the socket closes.

## Sign-in

WebAuthn passkeys only, user verification required: no passwords to leak or phish, no third-party identity provider.

- First account ever may register; later ones need `ALLOW_SIGNUP` = `"true"`.
- Session: random id (hashed in D1), `__Host-` cookie, HttpOnly, Secure, SameSite=Lax, 30 days. State-changing POSTs
  check `Origin`. Signing in replaces the browser's old session.
- Delete account, add/remove passkey, approve an AI app: need a sign-in from the last 10 min. Removing a passkey (never the
  last) signs out other browsers.
- Per IP: 10 sign-up starts/day, 60 sign-in starts/h.

## Connect an AI app (OAuth 2.1)

1. User adds `https://<relay>/mcp` as custom connector.
2. The app identifies itself by Client ID Metadata Document (CIMD) or registers itself (DCR, 60/h per IP), opens
   `/authorize`; user signs in, approves.
3. It gets access + refresh token bound to the user. Access tokens 1 h; a grant ends 90 days after its last refresh.
   Revoked tokens may work ~1 min more elsewhere (KV is eventually consistent).

Consent: every app on a remote host gets a warning + required "I started this connection" checkbox. A self-registered app
is named by redirect host, a CIMD app by name + domain. No host exempt: a domain proves who publishes an app, not that its
name is honest.

## A tool call

1. App: `tools/call` `screenshot` `{ "tv": "living_room" }` with bearer token.
2. Worker: token → user → TV (the only one if `tv` is absent; several: error listing names) → daily limit
   ([plans](plans-and-payments.md)) → `TvLink`.
3. TvLink forwards the JSON-RPC message without `tv` and waits: `tv_wait_for` its `timeout_s` + 5 s, all else 30 s.
4. TV runs it, answers; Worker returns the result as is, images included.

Tools = TV contract's (bundled at build) with optional `tv`, plus `list_tvs`. `tv` is a free string, not an enum: clients
cache `tools/list`, so a newly paired TV would not appear. Instructions = `protocol/guide.md` + a short relay section.

IR remotes: an account that linked a Tuya cloud project also gets IR tools, which the relay runs itself.

## Safety and privacy

- Floor runs on the TV: remote calls get the same refusals and `needs-confirmation`.
- Screenshots and screen text pass through Cloudflare. Relay never stores or logs them; logs: tool name, `tv_id`,
  duration, outcome.
- Secrets at rest are SHA-256 hashes (device codes, device secrets, session ids); Tuya secrets are sealed (AES-GCM).
- The TV's screen edges glow while an AI uses it; remote control can be turned off there.
- TV and AI apps are revoked independently (unpair; disconnect the app).
