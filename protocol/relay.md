# Relay wire contract, relay version 1

Contract between TV server (`apps/androidtv-mcp-server`) and relay (`apps/relay`). Design and reasons:
[docs/architecture/remote-relay.md](../docs/architecture/remote-relay.md). `<relay>` = relay base URL (`https://…`),
configured on TV.

Bodies JSON, UTF-8. HTTP endpoint errors: `{"error": "<code>", "error_description": "…"}`.

## 1. Pairing (RFC 8628 device authorization grant, adapted)

### `POST <relay>/tv/init`

Request: `{"model": "MiTV-MOOQ0", "contract": "0.4.2", "server": "0.4.2"}`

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
`user_code`: 8 chars from `BCDFGHJKLMNPQRSTVWXZ`, shown `XXXX-XXXX`; input case- and dash-insensitive.
Rate limit (10 codes an hour per IP): 429 `{"error": "slow_down"}`. `interval`: 3 s (TVs accept up to 60 s). One code
per owner request: the TV never asks for another by itself.

TVs before contract 0.3.5 (or sending none) renew codes by themselves, by their own clock, so they never see
`expired_token`. Their codes still unapproved 9 min after `/tv/init` are answered `access_denied`, which stops them.

### `POST <relay>/tv/token`

Request: `{"device_code": "…"}`. Poll no faster than `interval` s.

- 400 `{"error": "authorization_pending"}`: keep polling.
- 400 `{"error": "slow_down"}`: interval +5 s, keep polling.
- 400 `{"error": "expired_token"}`: stop pairing; a new `/tv/init` only when the owner asks.
- 400 `{"error": "access_denied"}`: user refused; restart only when owner asks.
- 200 (returned **once**; pairing row deleted):
  ```json
  {"tv_id": "tv_<26 chars>", "device_secret": "<43 chars base64url>", "name": "Living Room",
   "account_label": "<user's display name>"}
  ```

### `POST <relay>/tv/unpair`

Header `Authorization: Bearer <tv_id>.<device_secret>`. Response 204. Relay deletes TV, secret hash, links; closes its
WebSocket with 4401. TV deletes stored credentials either way.

## 2. The TV's connection: `GET <relay>/tv/connect` (WebSocket)

- Upgrade header `Authorization: Bearer <tv_id>.<device_secret>`.
- Bad/unknown credentials: HTTP 401 before upgrade. TV getting 401 (or later close 4401) = unpaired: deletes
  credentials, shows "Not paired". Any other failure: reconnect with backoff 1, 2, 4 … 60 s (with jitter), forever,
  while remote control on.
- New connection for same `tv_id` replaces old (relay closes old with 4000).
- Text frames only, one JSON object per frame, except keepalive strings below.

### Messages

TV → relay, first frame after upgrade:
```json
{"type": "hello", "relay_version": 1, "contract": "0.4.2", "server": "0.4.2", "model": "MiTV-MOOQ0"}
```

Relay → TV, tool call or other MCP request:
```json
{"type": "rpc", "id": "req_<random>", "rpc": {"jsonrpc": "2.0", "id": 7, "method": "tools/call", "params": {…}}}
```
`rpc` = JSON-RPC 2.0 message exactly as LAN `/mcp` would receive it (relay already removed its own `tv` argument). TV
runs it through same dispatcher as `/mcp`, same safety floor.

TV → relay, answer:
```json
{"type": "rpc_result", "id": "req_<same>", "rpc": {"jsonrpc": "2.0", "id": 7, "result": {…}}}
```
Notification (`rpc` has no `id`): TV sends `{"type": "rpc_result", "id": "…", "rpc": null}`. TV may answer several
requests concurrently, any order.

Relay → TV, after each hello and whenever the owner renames the TV:
```json
{"type": "name", "name": "Living Room"}
```
Relay's name is the only one: TV stores it over the one from pairing and shows it. TVs up to 0.4.2 ignore this frame.

Relay → TV: `{"type": "unpaired"}` then close 4401 (user unpaired TV on relay).

Keepalive: TV sends text frame `ping` every 30 s; relay answers `pong` (Durable Object auto-response, no wake-up). No
`pong` within 60 s → TV closes and reconnects. Relay hears nothing (`ping` or message) for 90 s → TV counts as offline;
relay closes with 4001 at the next call or status check, TV reconnects if alive.

Frame max 8 MiB. Screenshots (MCP image content, JPEG) stay well under.

## 3. What the relay serves to MCP clients

`<relay>/mcp`: MCP Streamable HTTP (stateless, JSON responses), OAuth 2.1 bearer tokens. `tools/list` = bundled
contract (`protocol/bundle.py`) with optional `tv` string property added to every tool, plus relay tool `list_tvs`.
`guide` is answered by the relay itself, with its own
section added, even when the TV is offline. `media` and `volume`: `action` is sent on to the TV as `cmd`, which every TV
version understands.

Tool errors, besides the TV's own:
- `tv-offline` (retryable): TV off, asleep, silent too long, or its connection dropped during the call (outcome unknown).
- `timeout` (retryable): no answer in 30 s (`wait_for`: its `timeout_s` + 5 s); outcome unknown.
- `unknown-tv`: no TV paired, no such name, or several TVs and no `tv`; `details.tvs` lists the names.
- TV contract minor differs from relay's bundle: `contract-mismatch` (0.4 relay also serves 0.3 TVs).
- Account over daily relay calls: `plan-limit`, not retryable, `details` = `{"limit": 100, "resets_at": "<ISO 8601>"}`;
  call never reaches TV ([plans](../docs/architecture/plans-and-payments.md)).

IR remotes: account that linked a Tuya (Smart Life) cloud project on account page also gets relay tools `ir_remotes`,
`ir_send`, `ir_channel`, `ir_ac`. Relay runs them itself against Tuya's IR Control Hub API: never reach TV, work
while it is off. No `tv` argument. Sending ones count against daily limit like TV tools. Tool errors:
`ir-not-linked`, `ir-unknown-remote`, `ir-unknown-key`, `ir-use-ac`, `ir-not-ac`, `ir-offline` (retryable),
`ir-permission`, `ir-unreachable` (retryable), `ir-error` (`details.tuya_code`).

## 4. App updates: `HEAD <relay>/askremote.apk`

200 with `X-App-Version: <MAJOR.MINOR.PATCH>` = version of the APK that a `GET` downloads; header absent: unknown.
TV asks each time its own screen opens, with no credentials or device details, and offers a newer version there. Never
downloads by itself. `<relay>/apk` = same file and header, short to type; Downloader starts a download from an opened
link only when it ends in `.apk`.
