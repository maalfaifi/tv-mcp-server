# Android TV MCP server

Dev README for `apps/androidtv-mcp-server`: layout, build, test.

Sideloaded Android TV app `app.androidtv.mcpserver` (label **AskRemote**), runs the `tv_*` MCP server on TV: MCP
Streamable HTTP at `http://<tv-ip>:8765/mcp`, implements [`protocol/README.md`](../../protocol/README.md), plus optional
outbound link to the [remote relay](../../docs/architecture/remote-relay.md). Java, no Gradle, no third-party libraries.

- How each area works: [server internals](../../docs/reference/server-internals.md)
- With/without USB debugging: [input paths](../../docs/architecture/input-paths.md),
  [capabilities](../../docs/reference/capabilities.md)
- Timings, TV quirks: [device notes](../../docs/reference/device-notes.md)

## Layout

Under `src/app/androidtv/mcpserver/`:

| Path | What |
|---|---|
| `core/` | Pure Java (no `android.*`), tested on the JVM: HTTP and MCP, tools (acting ones run as an `Action`, failures are thrown as `ToolFailure`), `ScreenReader` and snapshot pipeline, `Navigator`, `SafetyFloor`, `Platform` and `StandardPlatform`, `HomePage` (what the server's own screen shows) |
| `core/relay/` | Relay client: WebSocket, pairing, stored credentials, connection loop, QR code |
| `core/legacy/`, `core/legacy/adb/` | Everything ADB: `LegacyPlatform` and its capabilities, `AdbSetup`; the ADB client |
| `shell/legacy/` | `KeyServer`: runs as shell user via `app_process`, injects keys, sends media transport controls |
| `android/` | Android side: `McpServerService` (hosts the server), `TvAccessibilityService`, `AndroidDevice`, `AccessibilityInput`, `AccessibilityEditor`, `PlatformFactory` (the only chooser of the platform), `Discovery` (mDNS), `DumpReceiver` (debug), `MainActivity` (draws `HomePage`) with `TvUi`, `Glass`, generated `Tokens` ([design language](../../docs/reference/design-language.md)) |
| `android/legacy/` | `UsbDebuggingSetup`, `TvmcpIme` keyboard |

Beside it:

| Path | What |
|---|---|
| `AndroidManifest.xml`, `res/` | minSdk 26, targetSdk 34 (Play Protect blocks low targetSdk); `values/colors.xml` generated |
| `build.sh` | Release or debug APK: [build and install](../../docs/guides/build-and-install.md) |
| `android-tests/` | Tests of `android/` classes, and `fakes/`: small stand-ins for the Android classes they use |
| `tests/` | Java tests (main-based runner, no JUnit), `ContractDump`, `test_server_contract.py`, `fixtures/` (real TV node dumps and `dumpsys` output, redacted) |

`ArchitectureTest` fails on ADB outside `legacy/`.

## Test

```
apps/androidtv-mcp-server/test.sh      # also run by scripts/test.sh
```

1. Java tests: core + tests compiled with `javac --release 8`, run on the JVM, against fakes (`FakeTv` replaying real
   dumps, `GridTv` home screen, `FieldTv` search screen, `FakeAdbd` and `FakeWsServer` on real sockets).
2. Contract check: `ContractDump` writes server's real responses; `tests/test_server_contract.py` validates them.
   `tools/list` must equal `bundle.py` output exactly, every tool result its canonical `outputSchema`.
3. `test-android.sh`: `NodeCapture`, `TvAccessibilityService`, `AccessibilityEditor`, compiled against the real
   `android.jar`, run on the JVM against `android-tests/fakes`. Skipped, with a message, without the Android SDK. The
   rest of `android/` is only compiled (`build.sh`).

On a TV: [debugging](../../docs/guides/debugging.md), [live task suite](../../docs/guides/live-task-suite.md).
