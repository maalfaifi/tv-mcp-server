# Relay wire contract (A25), relay version 1

The contract between the TV server (`apps/androidtv-mcp-server`) and the relay (`apps/relay`). Design and
reasons: [docs/architecture/remote-relay.md](../docs/architecture/remote-relay.md). `<relay>` is the relay's base URL
(`https://…`), configured on the TV.

All bodies are JSON, UTF-8. Errors from HTTP endpoints: `{"error": "<code>", "error_description": "…"}`.

## 1. Pairing (RFC 8628 device authorization grant, adapted)

### `POST <relay>/tv/init`

Request: `{"model": "MiTV-MOOQ0", "contract": "0.3.0", "server": "<versionName>"}`

Response 200:
```json
{
  "device_code": "<43 chars base64url, secret>",
  "user_code": "BCDF-GHJK",
  "verification_uri": "https://<relay>/pair",
  "verification_uri_complete": "https://<relay>/pair?code=BCDFGHJK",
  "expires_in": 600,
  "interval": 3
}
```
`user_code`: 8 characters from `BCDFGHJKLMNPQRSTVWXZ`, shown as `XXXX-XXXX`; input is case- and dash-insensitive.
Rate limit: 429 `{"error": "slow_down"}`.

### `POST <relay>/tv/token`

Request: `{"device_code": "…"}`. Poll no faster than `interval` seconds.

- 400 `{"error": "authorization_pending"}`: keep polling.
- 400 `{"error": "slow_down"}`: add 5 s to the interval, keep polling.
- 400 `{"error": "expired_token"}`: start over with `/tv/init`.
- 400 `{"error": "access_denied"}`: the user refused; start over only when the owner asks.
- 200 (returned **once**; the pairing row is deleted):
  ```json
  {"tv_id": "tv_<26 chars>", "device_secret": "<43 chars base64url>", "name": "Living Room",
   "account_label": "<user's display name>"}
  ```

### `POST <relay>/tv/unpair`

Header `Authorization: Bearer <tv_id>.<device_secret>`. Response 204. The relay deletes the TV, its secret
hash and its links, and closes its WebSocket with code 4401. The TV deletes its stored credentials either way.

## 2. The TV's connection: `GET <relay>/tv/connect` (WebSocket)

- Upgrade request header `Authorization: Bearer <tv_id>.<device_secret>`.
- Bad or unknown credentials: HTTP 401 before the upgrade. A TV that gets 401 (or close code 4401 later) has been
  unpaired: it deletes its credentials and shows "Not paired". Any other failure: reconnect with backoff
  1, 2, 4 … 60 s (with jitter), forever, while remote control is on.
- A new connection for the same `tv_id` replaces the old one (the relay closes the old one with 4000).
- Text frames only, one JSON object per frame, except the keepalive strings below.

### Messages

TV → relay, first frame after the upgrade:
```json
{"type": "hello", "relay_version": 1, "contract": "0.3.0", "server": "0.3.0", "model": "MiTV-MOOQ0"}
```

Relay → TV, a tool call or any other MCP request:
```json
{"type": "rpc", "id": "req_<random>", "rpc": {"jsonrpc": "2.0", "id": 7, "method": "tools/call", "params": {…}}}
```
`rpc` is a JSON-RPC 2.0 message exactly as the LAN `/mcp` endpoint would receive it (the relay has already removed
its own `tv` argument). The TV runs it through the same dispatcher as `/mcp`, with the same safety floor.

TV → relay, the answer:
```json
{"type": "rpc_result", "id": "req_<same>", "rpc": {"jsonrpc": "2.0", "id": 7, "result": {…}}}
```
For a notification (`rpc` has no `id`) the TV sends `{"type": "rpc_result", "id": "…", "rpc": null}`.
A TV may answer several requests concurrently, in any order.

Relay → TV: `{"type": "unpaired"}` then close 4401 (the user unpaired the TV on the relay).

Keepalive: the TV sends the text frame `ping` every 30 s; the relay answers `pong` (a Durable Object
auto-response, no wake-up). No `pong` within 60 s → the TV closes and reconnects.

Size: a frame is at most 8 MiB. Screenshots (MCP image content, JPEG) stay well under it.

## 3. What the relay serves to MCP clients

`<relay>/mcp`, MCP Streamable HTTP (stateless, JSON responses), OAuth 2.1 bearer tokens. `tools/list` = the
bundled contract (`protocol/bundle.py`) with an optional `tv` string property added to every tool, plus the
relay tool `list_tvs`. Calls to an offline TV: tool error `tv-offline`. TV contract minor version different from
the relay's bundle: tool error `contract-mismatch`. Account over its daily relay calls: tool error `plan-limit`, not
retryable, `details` = `{"limit": 100, "resets_at": "<ISO 8601>"}`; the call never reaches the TV
([plans](../docs/architecture/subscriptions-proposal.md)).

IR remotes (A26): an account that linked a Tuya (Smart Life) cloud project on the account page also gets the relay
tools `ir_remotes`, `ir_send`, `ir_channel` and `ir_ac`. The relay runs them itself against Tuya's IR Control Hub API,
so they never reach the TV and work while it is off. They have no `tv` argument. Sending ones count against the daily
limit like TV tools. Tool errors: `ir-not-linked`, `ir-unknown-remote`, `ir-unknown-key`, `ir-use-ac`, `ir-not-ac`,
`ir-offline` (retryable), `ir-permission`, `ir-unreachable` (retryable), `ir-error` (`details.tuya_code`).
