# TVPilot TV daemon (`apps/tv-daemon`)

A sideloaded Android TV app, `app.tvpilot.daemon` (label **TVPilot**), that runs the `tv_*` MCP server on the
TV: MCP Streamable HTTP at `http://<tv-ip>:8765/mcp`, implementing the contract in
[`protocol/README.md`](../../protocol/README.md). Java, no Gradle, no third-party libraries (decision A19).

## Status: stage 3a (local ADB, keys, screenshots)

| Area | State |
|---|---|
| Transport | Done: v0.1 minimum of protocol/README.md section 3 (POST JSON-RPC with plain JSON replies, notifications 202, GET/DELETE 405, Origin 403, `/.well-known/*` 404, bearer auth 401, `MCP-Protocol-Version` 400, bodies over 1 MiB 413) |
| MCP methods | Done: `initialize` (2025-06-18, falls back to 2025-03-26), `notifications/*`, `ping`, `tools/list` (exactly `protocol/bundle.py` output, 16 tools), `tools/call` |
| AccessibilityService | `TvAccessibilityService`: all interactive windows (app, IME, system dialogs; the daemon's own excluded), view ids, not-important views, all event types; no key filtering. Window-state events of real activities give the epoch (no key injection, no shell) |
| Snapshot pipeline | In core (Mac-tested): elements, labels, roles, rows (collection/scrollable parent, else y-band; Leanback row titles), texts, focus, masked text fields, perception, priority order and caps, refs/epochs (`RefRegistry`), nonce-wrapped text, `ChangeSummary` |
| Working tools | `tv_guide`, `tv_info` (accessibility reported live, current epoch and app), `tv_snapshot` (`screenshot: true` answers capture `unavailable`), `tv_list_apps` (LEANBACK_LAUNCHER + LAUNCHER, system apps included; works without accessibility), `tv_launch` (package or exact label), `tv_open_link` (VIEW intent; settings/purchase/subscription/sign-in/account-switch links return `needs-confirmation`), `tv_back`/`tv_home` (accessibility global actions), `tv_wait_for` (settled, app, text, text_gone, ime_shown, ime_hidden) |
| Without the service | The server keeps running; tree/action tools return `permission-missing` (`details.permission: accessibility`) |
| Local ADB (stage 3a) | `core/adb/`: ADB wire protocol (CNXN/AUTH/OPEN/OKAY/WRTE/CLSE, checksums, max payload), AUTH with the daemon's own 2048-bit RSA key (mincrypt public-key format, SHA-1 DigestInfo signature), many concurrent streams on one connection with flow control and timeouts. `LocalAdbLink` connects lazily to `127.0.0.1:5555` (started by `tv_info`, `tv_key`, screenshots), states `connected` / `connecting` / `waiting-for-user` / `unauthorized` / `unavailable`; it never re-sends AUTH while the TV's prompt is up, waits 60 s after a refused prompt, and reconnects silently with the same key |
| `tv_key` | Contract keys to Android keycodes (no POWER/SLEEP). Keys go to `KeyServer` (`shell/`), a helper the daemon starts once from its own APK with `app_process` in the shell user's context and feeds one line per key; if it cannot start, `input keyevent` (one command per call, `times` batched, `--longpress`). Settle: arrows 120 ms quiet (max 0.8 s), HOME until the launcher, others 300 ms (max 3 s). `committed` says whether a key may have been sent. CENTER passes `TvState.commitGuard`, empty until the stage-3b safety floor |
| Screenshots | `tv_screenshot`, and `screenshot: true` on `tv_snapshot` and the action tools: raw `exec:screencap` (debug-line prefix skipped; `screencap -p` as fallback), `blocked` when there is no image data, `black` when 98% of a 64x36 grid is near-black (no image sent), else box-scaled to `max_side` (default 960) and JPEG 70 (or PNG), sent as an MCP image block; the status becomes the epoch's `perception.capture` |
| Without local ADB | `tv_key` and `tv_screenshot` return `permission-missing` with `details.permission: local_adb` and a message saying what the user must do (accept the prompt, or turn on network debugging); `screenshot: true` answers capture `unavailable`; `tv_info` shows `local_adb: false` and the link state in its text |
| Not yet (stage 3b/4) | `tv_focus`, `tv_select`, `tv_type`, `tv_media`, `tv_volume` (`action-unsupported`); the key part of the safety floor; `tv_back`/`tv_home` still use accessibility global actions; `tv_wait_for` playing/paused; IME, MediaSession, mDNS, token regeneration on the TV, `notifications/cancelled` |

Measured on the MiTV: `tv_snapshot` over HTTP from the Mac 70-180 ms on the launcher, 30-110 ms in YouTube and
Netflix; `tv_launch` 1-3.5 s; `tv_open_link` to a YouTube search about 3.4 s; `tv_home` 0.8-3.6 s.

Measured over adb from the Mac (stage 3a design inputs): `input keyevent` ~0.76 s per call whatever the key
count (app_process start); `screencap -p` ~2.1 s on the TV, raw `screencap` ~0.3 s.

Measured over HTTP from the Mac (stage 3a, on the MiTV): `tv_key` arrows 0.5-0.6 s per call with the change
summary (settle ~0.37 s; the KeyServer helper starts once in ~1 s, then a key costs milliseconds); `tv_key HOME`
from an app 1.4-2 s; `tv_screenshot` 1.0-1.2 s at 960 px (screencap and the 8 MB transfer over adbd ~0.7 s,
scaling and JPEG ~0.15 s; 1.2-1.5 s while live video plays), ~0.36 s when blocked. Netflix is `blocked`
(screencap returns no data); YouTube screenshots work; Xiaomi TV+ live video is sometimes captured (when its
channel overlay forces GPU composition) and sometimes `black` (hardware video overlay). A screenshot attached
to `tv_launch` of YouTube can be `black`: it settles on YouTube's black splash. Further speed-up left for
later: capture and scale in the shell-side helper (as scrcpy does) instead of moving 8 MB through adbd.

## Local ADB and the one-time prompt

The daemon sends keys and takes screenshots through the TV's own adbd on `127.0.0.1:5555` (decision A6), with
its own key pair, generated on the first connect and kept in its private storage (`files/adb/`, never logged).
The first connect makes the TV show **"Allow USB debugging?"** with the key's fingerprint. Accept it with the
remote, with **"Always allow from this computer"** ticked; until then `tv_info` reports
`local_adb: waiting-for-user` and the key/screenshot tools explain this to the model. The daemon keeps that one
connection waiting and does not ask again; if the prompt is denied or dismissed, a later `tv_info` (after a
minute) shows it once more. This TV's adbd never answers the waiting connection after "Allow", so while
waiting, every `tv_info` (at most every 5 s) also tries a silent probe connection that only signs the token and
never sends the public key, which cannot show a second prompt. The prompt opens under the screensaver if one is running: wake the TV to see it.
Network debugging must stay on (it is what the Mac's adb uses too).

To revoke: Settings > Device Preferences > Developer options > **Revoke USB debugging authorizations**. That
revokes every allowed key, **the Mac's adb key included**, so the Mac then needs its own prompt accepted again.
Deleting the daemon's app data makes it generate a new key (and a new prompt).

## Layout

| Path | What |
|---|---|
| `src/app/tvpilot/daemon/core/` | Pure Java (no `android.*`): strict JSON (`Json`), HTTP/1.1 server (`HttpServer`), `BearerAuth`, MCP dispatch (`McpServer`, `McpHttpHandler`), tool registry and result builders, `tv_guide`/`tv_info`, token and install-id storage (`Secrets`). Runs and is tested on the Mac JVM |
| `src/app/tvpilot/daemon/core/adb/` | ADB client: `AdbMessage` (framing), `AdbKeys` (key format, signature), `AdbConnection` (handshake, streams), `AdbKeyStore`, `LocalAdbLink` (the lazy link and its states) |
| `src/app/tvpilot/daemon/shell/` | `KeyServer`: runs in the shell user's context via `app_process`, injects keys with `InputManager` |
| `src/app/tvpilot/daemon/android/` | Foreground `DaemonService` hosting the server, `MainActivity` (status screen), `BootReceiver`, `DeviceInfoProvider` (tv_info facts), `TvAccessibilityService`, `NodeCapture` (node trees to the core model, password/PIN text masked here), `AndroidDevice` (core `Device`: tree, global actions, app and link starts), `DumpReceiver` (debug node dumps) |
| `AndroidManifest.xml`, `res/` | minSdk 26, targetSdk 34 (Play Protect blocks low targetSdk), Leanback + normal launcher, vector banner |
| `build.sh` | Builds `build/tvpilot-daemon.apk` |
| `test.sh` | Mac JVM tests for core, plus the contract check |
| `tests/` | Java tests (main-based runner, no JUnit), `ContractDump`, `test_daemon_contract.py`, `fixtures/` (real node dumps from the TV, redacted) |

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

## Accessibility service

Enable it on the TV (Settings > Device Preferences > Accessibility > TVPilot) or over adb. Append to the
existing list rather than overwrite it, and note the old values so they can be restored:

```
adb -s 192.168.8.102:5555 shell settings get secure enabled_accessibility_services   # keep this value
adb -s 192.168.8.102:5555 shell settings put secure enabled_accessibility_services \
    "<old value>:app.tvpilot.daemon/app.tvpilot.daemon.android.TvAccessibilityService"   # just ours if old is null
adb -s 192.168.8.102:5555 shell settings put secure accessibility_enabled 1
```

It stays enabled across `install -r` updates.

## Node dumps (debug)

`DumpReceiver` writes the current screen's plain node model as JSON (the fixture format), guarded by
`android.permission.DUMP`, which adb's shell holds and ordinary apps cannot get. Redact names, accounts and
network names before committing a dump as a fixture.

```
adb -s 192.168.8.102:5555 shell am broadcast -n app.tvpilot.daemon/.android.DumpReceiver --es name launcher
adb -s 192.168.8.102:5555 shell run-as app.tvpilot.daemon cat files/dumps/launcher.json > launcher.json
```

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
HTTP over real sockets (401, 403, 404, 405, 411, 413, 202, keep-alive, 100-continue), the snapshot pipeline on
synthetic trees and on the real dumps in `tests/fixtures`, and the tools against `FakeTv`, a fake TV
that replays those dumps. Stage 3a adds ADB framing, checksums, the key encoding and a signature round trip
(`AdbWireTest`), the client and `LocalAdbLink` against `FakeAdbd`, a small adbd on a real socket (prompt once,
silent reconnect, refusal back-off, chunked and concurrent streams, timeouts), `tv_key`, the key helper client,
and raw-screencap parsing, black detection and scaling with fake frames (`ScreenshotTest`). Then `ContractDump`
writes the daemon's real responses, and `tests/test_daemon_contract.py` checks them with the validator from
`protocol/tests/test_contract.py`: `tools/list` must equal `bundle.py` output exactly and every tool result
(61 responses, including launch, back, home, deep link, needs-confirmation, waits, keys, screenshots ok/black/
blocked, local ADB waiting-for-user, key timeout and accessibility-off cases)
must satisfy its canonical `outputSchema`.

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
