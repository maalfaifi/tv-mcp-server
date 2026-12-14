# Android TV MCP server

Developer README for `apps/androidtv-mcp-server`: what is where, how to build, test and debug it.

## Purpose

A sideloaded Android TV app, `app.androidtv.mcpserver` (label **AskRemote**), that runs the `tv_*` MCP server on
the TV: MCP Streamable HTTP at `http://<tv-ip>:8765/mcp`, implementing the contract in
[`protocol/README.md`](../../protocol/README.md), plus an optional outbound link to the
[remote relay](../../docs/architecture/remote-relay.md). Java, no Gradle, no third-party libraries (decision A19).

All 16 tools of the contract. Not built: events ([protocol/README.md](../../protocol/README.md) section 11).

- How each area works: [server internals](../../docs/reference/server-internals.md)
- With and without USB debugging: [capabilities](../../docs/reference/capabilities.md),
  [input paths](../../docs/architecture/input-paths.md)
- Timings and quirks on the MiTV: [device notes](../../docs/reference/device-notes.md)

## Layout

| Path | What |
|---|---|
| `src/app/androidtv/mcpserver/core/` | Pure Java (no `android.*`): strict JSON (`Json`), HTTP/1.1 server (`HttpServer`), `BearerAuth`, MCP dispatch (`McpServer`, `McpHttpHandler`), tool registry and result builders, the tools, snapshot pipeline, `Navigator`, `SafetyFloor`, `Confirmations`, the two input paths (`Keys`, `Media`, `Volume`, `Screenshots`, `Keyboard`, picked by `Backends`), token and install-id storage (`Secrets`), "Allow full access" (`FullAccessSetup`, `FullAccessLabels`, `FullAccessDevice`). Runs and is tested on the Mac JVM |
| `src/app/androidtv/mcpserver/core/adb/` | ADB client: `AdbMessage` (framing), `AdbKeys` (key format, signature), `AdbConnection` (handshake, streams), `AdbKeyStore`, `LocalAdbLink` (the lazy link and its states) |
| `src/app/androidtv/mcpserver/core/relay/` | Relay client (A25): `WebSocketClient` (RFC 6455), `RelayHttp`, `RelayPairing` (device grant), `RelayStore` (`files/relay/`), `RelaySession`/`RelayLink` (connection loop), `RelayStatus`, `QrCode` |
| `src/app/androidtv/mcpserver/shell/` | `KeyServer`: runs in the shell user's context via `app_process`, injects keys with `InputManager` and sends media transport controls |
| `src/app/androidtv/mcpserver/android/` | Foreground `McpServerService` hosting the server, `MainActivity` (the server's own screen: state and actions) and its look: `TvUi` (view factories), `Glass` (backdrop, panes) and the generated `Tokens` ([design language](../../docs/reference/design-language.md)), `BootReceiver`, `DeviceInfoProvider` (tv_info facts), `TvAccessibilityService`, `AccessibilityInput` (the accessibility path's global actions and AudioManager), `TvmcpIme` (the keyboard), `Discovery` (mDNS), `NodeCapture` (node trees to the core model, password/PIN text masked here), `AndroidDevice` (core `Device`: tree, global actions, app and link starts), `AndroidFullAccessDevice` and `FullAccessRunner` ("Allow full access"), `DumpReceiver` (debug dumps and knobs) |
| `AndroidManifest.xml`, `res/` | minSdk 26, targetSdk 34 (Play Protect blocks low targetSdk), Leanback + normal launcher, vector banner; `values/colors.xml` is generated |
| `build.sh` | Builds the release APK `build/androidtv-mcp-server.apk`, or the debug one ([variants](../../docs/guides/build-and-install.md#release-and-debug-builds)) |
| `test.sh` | Mac JVM tests for core, plus the contract check |
| `tests/` | Java tests (main-based runner, no JUnit), `ContractDump`, `test_server_contract.py`, `fixtures/` (real node dumps from the TV, redacted) |

## Build and run

```
apps/androidtv-mcp-server/build.sh
adb -s <tv-ip>:5555 install -r apps/androidtv-mcp-server/build/androidtv-mcp-server.apk
adb -s <tv-ip>:5555 shell am start -n app.androidtv.mcpserver/.android.MainActivity
```

Toolchain, signing key, relay URL, accessibility over adb: [build and install](../../docs/guides/build-and-install.md).

## Test

```
apps/androidtv-mcp-server/test.sh      # also run by scripts/test.sh
```

Compiles core and tests with `javac --release 8` and runs them on the Mac JVM. Then `ContractDump` writes the
server's real responses, and `tests/test_server_contract.py` checks them with the validator from
`protocol/tests/test_contract.py`: `tools/list` must equal `bundle.py` output exactly and every tool result
(including tv_type set_text/append/ime-Arabic/policy-blocked/submit confirmation, tv_media
session/key/seek, tv_volume, tv_wait_for playing, focus/select ok, focus-failed, needs-confirmation, target-stale,
typing policy-blocked, launch, back, home, deep link, waits, keys, screenshots ok/black/blocked, local ADB
waiting-for-user, key timeout and accessibility-off cases) must satisfy its canonical `outputSchema`.

What the Java tests cover:

- **Base**: JSON (strictness, Arabic, surrogates), MCP dispatch (initialize negotiation, tools/list, tools/call
  happy and error paths), bearer auth, HTTP over real sockets (401, 403, 404, 405, 411, 413, 202, keep-alive,
  100-continue), the snapshot pipeline on synthetic trees and on the real dumps in `tests/fixtures`, and the tools
  against `FakeTv`, a fake TV that replays those dumps.
- **Stage 3a**: ADB framing, checksums, the key encoding and a signature round trip (`AdbWireTest`); the client and
  `LocalAdbLink` against `FakeAdbd`, a small adbd on a real socket (prompt once, silent reconnect, refusal back-off,
  chunked and concurrent streams, timeouts); `tv_key`, the key helper client; raw-screencap parsing, black detection
  and scaling with fake frames (`ScreenshotTest`).
- **Stage 3b**: the safety floor's classifier (`SafetyFloorTest`: English and Arabic, normalization, false
  positives, context, the real launcher and Settings dumps); the navigator on `GridTv`, a fake Google TV home with
  tabs, fixed-focus and row-memory rows, walls, dropped keys and the card menu (`NavigatorTest`, including the
  prototype's navigator tests); `tv_focus`/`tv_select` with the confirmation lifecycle (`FocusToolsTest`).
- **Stage 4**: the `dumpsys media_session`/`audio` parsers on real dumps from the TV (`tests/fixtures/dumpsys`,
  `MediaDumpTest`); playback in snapshots/changes/waits (`PlaybackTest`); `tv_media` (`MediaToolTest`); `tv_volume`
  (`VolumeToolTest`); `tv_type` on `FieldTv`, a fake search screen with set_text, IME-only and password fields and
  the IME settings (`TypeToolTest`: ladder decisions, Arabic round trip, append, masking/policy-blocked, submit and
  its confirmation, keyboard restored on failure, crash recovery).
- **Input paths**: the resolver and the accessibility path (`BackendsTest`).
- **Allow full access**: labels (EN/AR), the key fingerprint against a Python-computed vector, and the step
  machine on `SettingsTv`, a scripted Settings + prompt + link (`FullAccessTest`: shortcuts, 7 presses, fallback
  navigation, scrolling, dialogs, fingerprint mismatch/unreadable, PIN, other app, cancel, timeouts, no port).
- **Relay client**: the WebSocket client against `FakeWsServer`, a WebSocket server on a real socket
  (`WebSocketClientTest`: handshake and accept check, 401, masking, 16/64-bit lengths, fragments with interleaved
  ping, close codes, 8 MiB limit, binary refused, read timeout); `RelayHttpTest` against the server's own
  `HttpServer`; the device grant with a scripted relay (`RelayPairingTest`); `RelayStoreTest`; `RelayLinkTest` end
  to end (pairing, hello, rpc through `McpServer`, notifications, concurrent calls, no-pong reconnect, retries,
  401/4401/`unpaired`, unpair, turn off); `QrCodeTest` (versions 1, 7 and 10 against macOS Core Image's encoder).

## Debug

Logs (`adb logcat -s Tvmcp`), node dumps and the `DumpReceiver` knobs (`nav_skip`, `type_skip`, `input_backend`,
`relay_*`): [debugging](../../docs/guides/debugging.md).
