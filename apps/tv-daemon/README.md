# TVPilot TV daemon (`apps/tv-daemon`)

A sideloaded Android TV app, `app.tvpilot.daemon` (label **TVPilot**), that runs the `tv_*` MCP server on the
TV: MCP Streamable HTTP at `http://<tv-ip>:8765/mcp`, implementing the contract in
[`protocol/README.md`](../../protocol/README.md). Java, no Gradle, no third-party libraries (decision A19).

## Status: stage 1

| Area | State |
|---|---|
| Transport | Done: v0.1 minimum of protocol/README.md section 3 (POST JSON-RPC with plain JSON replies, notifications 202, GET/DELETE 405, Origin 403, `/.well-known/*` 404, bearer auth 401, `MCP-Protocol-Version` 400, bodies over 1 MiB 413) |
| MCP methods | Done: `initialize` (2025-06-18, falls back to 2025-03-26), `notifications/*`, `ping`, `tools/list` (exactly `protocol/bundle.py` output, 16 tools), `tools/call` |
| `tv_guide` | Works: `guide.md` verbatim |
| `tv_info` | Works: device, contract version, limits; every capability reports `false`; `epoch` is 1 and `app.package` is `""` because there is no foreground-app tracking yet |
| The other 14 tools | Listed, but return a tool error `action-unsupported` ("not implemented in this daemon build yet") |
| Not yet | AccessibilityService, local ADB, IME, MediaSession, screenshots, safety floor, mDNS, token regeneration on the TV, `notifications/cancelled` handling (accepted with 202, nothing is cancellable) |

## Layout

| Path | What |
|---|---|
| `src/app/tvpilot/daemon/core/` | Pure Java (no `android.*`): strict JSON (`Json`), HTTP/1.1 server (`HttpServer`), `BearerAuth`, MCP dispatch (`McpServer`, `McpHttpHandler`), tool registry and result builders, `tv_guide`/`tv_info`, token and install-id storage (`Secrets`). Runs and is tested on the Mac JVM |
| `src/app/tvpilot/daemon/android/` | Foreground `DaemonService` hosting the server, `MainActivity` (status screen), `BootReceiver`, `DeviceInfoProvider` (tv_info facts) |
| `AndroidManifest.xml`, `res/` | minSdk 26, targetSdk 34 (Play Protect blocks low targetSdk), Leanback + normal launcher, vector banner |
| `build.sh` | Builds `build/tvpilot-daemon.apk` |
| `test.sh` | Mac JVM tests for core, plus the contract check |
| `tests/` | Java tests (main-based runner, no JUnit), `ContractDump`, `test_daemon_contract.py` |

HTTP server notes: bodies need `Content-Length`; any `Transfer-Encoding` (chunked) gets 411, which MCP clients
never hit (they send small JSON bodies with a length). `Expect: 100-continue` is honoured. Keep-alive is on, with
a 15 s read timeout, a 30 s whole-request deadline, 8 worker threads (503 when all are busy), request line 8 KiB,
headers 32 KiB. Bound to `0.0.0.0:8765`.

## Build

Needs only what is already installed (nothing is downloaded): Homebrew `openjdk@17`, `~/Android/sdk-min`
(`android-14` = build-tools 34, `android-10/android.jar` = platform 29), `python3`, `zip`.

```
apps/tv-daemon/build.sh
```

Steps: `protocol/bundle.py` → `assets/tools.json`; aapt2 compile/link (versionName from `protocol/VERSION`,
versionCode `major*10000 + minor*100 + patch`); javac (`-source/-target 8` against `android.jar`); d8
`--min-api 26`; zipalign; apksigner. The signing key lives **outside the repo** at
`~/.android-keys/tvpilot-debug.keystore` (alias `tvpilot`, password `android`) and is created on first build.
Override paths with `TVPILOT_JDK`, `TVPILOT_ANDROID_SDK`, `TVPILOT_KEYSTORE`.

## Install and run

```
adb -s 192.168.8.102:5555 install -r apps/tv-daemon/build/tvpilot-daemon.apk
adb -s 192.168.8.102:5555 shell am start -n app.tvpilot.daemon/.android.MainActivity
```

The activity starts the foreground service and shows status, the LAN URL, the token and the registration line.
The service also starts on boot and after an `install -r` update, and keeps running after leaving the activity.
Logs: `adb logcat -s TVPilot` (tokens and tool arguments are never logged).

## Token

Created on first start: 32 bytes from `SecureRandom`, base64url without padding (43 chars), stored in the app's
private `files/auth_token` and reused after. Shown on the TV screen, and (this is a debuggable development
build) readable over ADB:

```
adb -s 192.168.8.102:5555 shell run-as app.tvpilot.daemon cat files/auth_token
```

## Register in Claude Code (decision A22)

```
claude mcp add --transport http tv http://192.168.8.102:8765/mcp --header "Authorization: Bearer <token>"
```

Keep the token in Claude's own config or an environment variable, never in the repo.

## Test

```
apps/tv-daemon/test.sh      # also run by scripts/test.sh
```

Compiles core and tests with `javac --release 8` and runs them on the Mac JVM: JSON (strictness, Arabic,
surrogates), MCP dispatch (initialize negotiation, tools/list, tools/call happy and error paths), bearer auth,
and HTTP over real sockets (401, 403, 404, 405, 411, 413, 202, keep-alive, 100-continue). Then `ContractDump`
writes the daemon's real responses, and `tests/test_daemon_contract.py` checks them with the validator from
`protocol/tests/test_contract.py`: `tools/list` must equal `bundle.py` output exactly and every tool result
must satisfy its `outputSchema`.

Manual check against the TV (read the token as above into `$TOKEN`):

```
curl -s -X POST http://192.168.8.102:8765/mcp -H "Authorization: Bearer $TOKEN" \
     -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"tv_info","arguments":{}}}'
```

## Caveats

- Android 14+ devices would need `android:foregroundServiceType` (not in platform 29's `android.jar`); the target
  TV runs Android 10.
- `android:debuggable="true"` is for development only (it allows `run-as`). Plain HTTP: the token is sniffable on
  the LAN (protocol/README.md section 5 lists the hardening still to do).
