# Android TV MCP server

Dev README for `apps/androidtv-mcp-server`: layout, build, test, debug.

## Purpose

Sideloaded Android TV app `app.androidtv.mcpserver` (label **AskRemote**), runs `tv_*` MCP server on TV: MCP Streamable
HTTP at `http://<tv-ip>:8765/mcp`, implements [`protocol/README.md`](../../protocol/README.md), plus optional outbound
link to [remote relay](../../docs/architecture/remote-relay.md). Java, no Gradle, no third-party libraries.

All 16 contract tools. Not built: events ([protocol/README.md](../../protocol/README.md) section 11).

- How each area works: [server internals](../../docs/reference/server-internals.md)
- With/without USB debugging: [capabilities](../../docs/reference/capabilities.md),
  [input paths](../../docs/architecture/input-paths.md)
- MiTV timings, quirks: [device notes](../../docs/reference/device-notes.md)

## Layout

| Path | What |
|---|---|
| `src/app/androidtv/mcpserver/core/` | Pure Java (no `android.*`), runs and tested on Mac JVM: strict JSON (`Json`), HTTP/1.1 server (`HttpServer`), `BearerAuth`, MCP dispatch (`McpServer`, `McpHttpHandler`), tool registry + result builders, tools, snapshot pipeline (`SnapshotBuilder` and one class per step), `Navigator`, `SafetyFloor`, `Confirmations`, `Platform` (`Keys`, `Media`, `Volume`, `Screenshots`, `Keyboard`) and `StandardPlatform`, token + install-id storage (`Secrets`) |
| `src/app/androidtv/mcpserver/core/legacy/` | Everything ADB: `LegacyPlatform` and its capabilities, USB debugging setup (`AdbSetup`) |
| `src/app/androidtv/mcpserver/core/legacy/adb/` | ADB client: `AdbMessage` (framing), `AdbKeys` (key format, signature), `AdbConnection` (handshake, streams), `AdbKeyStore`, `LocalAdbLink` (lazy link + states) |
| `src/app/androidtv/mcpserver/core/relay/` | Relay client: `WebSocketClient` (RFC 6455), `RelayHttp`, `RelayPairing` (device grant), `RelayStore` (`files/relay/`), `RelaySession`/`RelayLink` (connection loop), `RelayStatus`, `QrCode` |
| `src/app/androidtv/mcpserver/shell/legacy/` | `KeyServer`: runs as shell user via `app_process`, injects keys with `InputManager`, sends media transport controls |
| `src/app/androidtv/mcpserver/android/` | Foreground `McpServerService` hosts server; `MainActivity` (server's own screen: state, actions) + look: `TvUi` (view factories), `Glass` (backdrop, panes), generated `Tokens` ([design language](../../docs/reference/design-language.md)); `BootReceiver`; `DeviceInfoProvider` (tv_info facts); `TvAccessibilityService`; `AccessibilityInput` (accessibility path's global actions + AudioManager); `AccessibilityEditor` (types through the accessibility input method, API 33+); `Discovery` (mDNS); `NodeCapture` (node trees to core model, password/PIN text masked here); `AndroidDevice` (core `Device`: tree, global actions, app + link starts); `PlatformFactory` (the only chooser of the platform), `PlatformSetup` (what its setup shows on `MainActivity`), `SettingsPage` (opens the TV's Settings), `legacy/` (`UsbDebuggingSetup`, `TvmcpIme` keyboard); `DumpReceiver` (debug dumps, knobs) |
| `AndroidManifest.xml`, `res/` | minSdk 26, targetSdk 34 (Play Protect blocks low targetSdk), Leanback + normal launcher, vector banner; `values/colors.xml` generated |
| `build.sh` | Release APK `build/androidtv-mcp-server.apk`, or debug ([variants](../../docs/guides/build-and-install.md#release-and-debug-builds)) |
| `test.sh` | Mac JVM tests for core + contract check |
| `tests/` | Java tests (main-based runner, no JUnit), `ContractDump`, `test_server_contract.py`, `fixtures/` (real TV node dumps, redacted) |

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

1. Java tests: core + tests compiled with `javac --release 8`, run on Mac JVM.
2. Contract check: `ContractDump` writes server's real responses; `tests/test_server_contract.py` validates them.
   `tools/list` must equal `bundle.py` output exactly, every tool result its canonical `outputSchema`.

| Area | Tests | Runs against |
|---|---|---|
| JSON, MCP dispatch, auth, HTTP, snapshots, simple tools | `JsonTest`, `McpServerTest`, `BearerAuthTest`, `HttpServerTest`, `SnapshotTest`, `RealDumpsTest`, `ToolsTest` | real sockets; `FakeTv` replaying real dumps (`tests/fixtures/`) |
| ADB link, keys, screenshots | `AdbWireTest`, `LocalAdbTest`, `KeyToolTest`, `KeyServerClientTest`, `ScreencapTest`, `ScreenshotTest`, `ScreenStillTest` | `FakeAdbd`, small adbd on real socket |
| Safety floor (English, Arabic), own screen | `SafetyFloorTest`, `OwnScreenTest` | real launcher, Settings dumps |
| Focus, select, navigation | `NavigatorTest`, `FocusToolsTest`, `SearchNavigationTest` | `GridTv`, fake Google TV home |
| Playback, media, volume | `MediaDumpTest`, `PlaybackTest`, `MediaToolTest`, `VolumeToolTest` | real `dumpsys` output (`tests/fixtures/dumpsys`) |
| Typing | `TypeToolTest`, `ImeSwitchTest` | `FieldTv`, fake search screen |
| Input paths: choice, each path, same results on both | `LegacyPlatformTest`, `PlatformPathTest`, `ToolBehaviorTest` | `FakeTv`, `FakeInput` |
| ADB only in `legacy/` | `ArchitectureTest` | the sources |
| USB debugging setup | `AdbSetupTest` | scripted link |
| Relay client | `WebSocketClientTest`, `RelayHttpTest`, `RelayPairingTest`, `RelayStoreTest`, `RelayLinkTest` (end to end), `QrCodeTest` | `FakeWsServer` on real socket, scripted relay |

## Debug

Logs (`adb logcat -s Tvmcp`), node dumps, `DumpReceiver` knobs (`nav_skip`, `type_skip`, `input_backend`, `relay_*`):
[debugging](../../docs/guides/debugging.md).
