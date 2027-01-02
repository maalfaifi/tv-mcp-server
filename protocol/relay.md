# Relay wire contract, relay version 1

Contract between TV server (`apps/androidtv-mcp-server`) and relay (`apps/relay`). Design and reasons:
[docs/architecture/remote-relay.md](../docs/architecture/remote-relay.md). `<relay>` = relay base URL (`https://…`),
configured on TV.

Bodies JSON, UTF-8. HTTP endpoint errors: `{"error": "<code>", "error_description": "…"}`.

## 1. Pairing (RFC 8628 device authorization grant, adapted)

### `POST <relay>/tv/init`

Request: `{"model": "MiTV-MOOQ0", "contract": "0.4.6", "server": "0.4.6"}`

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
{"type": "hello", "relay_version": 1, "contract": "0.4.6", "server": "0.4.6", "model": "MiTV-MOOQ0"}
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
contract (`protocol/bundle.py`) with optional `tv` string property added to every tool, plus relay tools `list_tvs`,
[`run_script`](#run_script) and [`show_details`](#show_details), which comes with the only
resource (`resources/list`, `resources/read`). `guide` is answered by the relay itself, even when the TV is offline: the text of its
`instructions`, which is [`guide.md`](guide.md) with the relay's sections between its essentials and its details
(`apps/relay/src/guide.ts`). `media` and `volume`: `action` is sent on to the TV as `cmd`, which every TV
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

### `run_script`

Runs JavaScript written by the AI app; the script calls tools as `await tv.<tool>(args)`. Free and Pro. Relay only: not
in the TV contract.

Input: `code` (string, 1-10,000 chars, required), `tv` (as other tools). One TV per script. Annotations:
`readOnlyHint: false`, `destructiveHint: true`, `idempotentHint: false`, `openWorldHint: true` (IR tools are). The
relay's guide says when to choose it and how to work with it. The description, enough without the guide, says what it
is for (3+ predictable steps in an app the TV can read), where a run stops, the functions and how results look, with one
short example.

**Functions.**
- Every TV contract tool except `screenshot` and `guide`. A call returns the tool's `structuredContent`
  ([section 7.2](README.md#72-structuredcontent)); a success without it: `{text}`. `media` and `volume` map `action` to
  `cmd` as in normal calls. Calls run one at a time, under `Promise.all` too.
- IR tools, for an account with Tuya linked: `ir_remotes`, `ir_channel`, `ir_ac`, and `ir_send` for these keys only:
  power, volume up/down, mute, channel up/down, digits. All other keys (`ok`, arrows, menu, learned names...) are
  refused (`policy-blocked`, nothing sent): IR bypasses the TV's safety floor, so an unseen `ok` could buy something.
  Checked on the key the name resolves to. IR works while the TV is offline. Without a linked project they are not
  functions of `tv`.
- `tv.wait_online({timeout_s})`: waits until the TV is connected to the relay (after IR power), default 30 s; returns
  `{online}`. Not counted as a call.
- A `screenshot` or `tv` argument inside a call: `bad-args`. `confirmed`, whatever its value: `policy-blocked`, ends the
  run.

**Blind presses.** Before a press the TV would classify (`select`, `key` with `CENTER`, `type` with `submit`), the
screen must be readable: `perception.tree` `good` or `partial`. The relay uses the snapshot the script's previous call
returned, else takes one itself. Anything else, no snapshot included, ends the run (`blind-press`).

**Limits.** 25 calls per run (all but `wait_online`). No new call after 35 s; script stopped at 40 s; the answer always by 45 s (ChatGPT gives
up at about 60 s, Claude at 240 s). A call's timeout never passes the 40 s mark. The relay never retries a call. Memory
and computation are capped too.

**Errors.** These end the run, and the script cannot catch them: `needs-confirmation`, `plan-limit`, `tv-offline`,
`timeout` (the relay's: outcome unknown), `contract-mismatch`, `policy-blocked` for `confirmed`, `blind-press`,
`script-limit` (call cap or time limit), `cancelled`. Other tool errors (`target-stale`, `bad-args`, the TV's own
`timeout` of `wait_for`...) are thrown into the script with `code` and `message`; uncaught, the run fails with that code.
`script-error`: the script threw or misbehaved. On `needs-confirmation` the result names the call and the TV's summary,
and tells the AI app to ask the user, then repeat that one call as a normal call with `confirmed: true`.

**Cancel.** `notifications/cancelled` stops the run with that request id before its next call; presses already made stay
made. The script's calls carry that id, so the TV cancels the one it is running as for a normal call.

**One run per TV.** A second `run_script` on the same TV gets `script-busy`. Normal calls still go through.

**Result.** Text and images only: no `structuredContent`, no `outputSchema` (Claude Code and Codex would show it instead
of the text). `isError: true` when the run did not finish. Problems before the run starts (bad arguments, unknown TV,
busy) are ordinary tool errors. Content blocks:
1. Server text: done, failed or stopped, why, what to do next; the steps (number, tool, `ok` or error code; no timings or
   ids). The script's return value (JSON, cut at about 8,000 chars with a note) and any text from the screen or the script
   sit inside the untrusted `<screen_content nonce=...>` wrapper
   ([section 7.4](README.md#74-text-content-block)).
2. The TV's state after the run, success or failure: a fresh `snapshot` as the TV renders it. `perception.tree`
   `opaque` or `none`: taken again with `screenshot: true`, so an image comes along. TV offline: says so. No state in
   time: says it is unknown and to call `snapshot`.

### `show_details`

Shows the user a card about a title: what plays on the TV, or one they ask about. The AI app supplies the details (from
`snapshot`, its own knowledge, web search); the relay checks and returns them, the AI app draws the card
([MCP Apps](https://github.com/modelcontextprotocol/ext-apps), spec 2026-01-26). Never contacts a TV, so works while it is
off; no `tv` argument. Relay only: not in the TV contract.

Input: `kind` (`movie`, `series`, `music`, `video`, `live`, `other`) and `title` required; `subtitle`, `year`, `app`,
`image_url`, `summary`, `rating`, `cast` (max 12), `facts` (max 8) optional. Shapes and lengths: `inputSchema`
(`apps/relay/src/details-tool.ts`), enforced: anything else is `bad-args`. Blank optional fields count as absent.

**Picture.** `image_url` must be `https` on a host from the tool's list (`IMAGE_ORIGINS`), which the card's content policy
also names. Any other is dropped: the card shows a placeholder, the text says so. The AI app loads the picture, not the
relay.

**Result.** `structuredContent` = the checked details, always sent: the card draws from it. Text: the same in words, for
the model and for AI apps without cards, then a note to the model.

**Card.** `_meta.ui.resourceUri` of the tool names `ui://askremote/details.html`, `text/html;profile=mcp-app`: one
self-contained page, the same for every call. AI apps may cache it by that address.

## 4. App updates: `HEAD <relay>/askremote.apk`

200 with `X-App-Version: <MAJOR.MINOR.PATCH>` = version of the APK that a `GET` downloads; header absent: unknown.
TV asks each time its own screen opens, with no credentials or device details, and offers a newer version there. Never
downloads by itself. `<relay>/apk` = same file and header, short to type; Downloader starts a download from an opened
link only when it ends in `.apk`.
