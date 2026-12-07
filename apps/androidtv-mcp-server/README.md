# Android TV MCP server at `apps/androidtv-mcp-server`

A sideloaded Android TV app, `app.androidtv.mcpserver` (label **TV MCP Server**), that runs the `tv_*` MCP server on the
TV: MCP Streamable HTTP at `http://<tv-ip>:8765/mcp`, implementing the contract in
[`protocol/README.md`](../../protocol/README.md). Java, no Gradle, no third-party libraries (decision A19).

## Status: milestone 1 complete (stages 1-4)

| Area | State |
|---|---|
| Transport | Done: v0.1 minimum of protocol/README.md section 3 (POST JSON-RPC with plain JSON replies, notifications 202, GET/DELETE 405, Origin 403, `/.well-known/*` 404, bearer auth 401, `MCP-Protocol-Version` 400, bodies over 1 MiB 413) |
| MCP methods | Done: `initialize` (2025-06-18, falls back to 2025-03-26), `notifications/*`, `ping`, `tools/list` (exactly `protocol/bundle.py` output, 16 tools, all implemented), `tools/call` |
| AccessibilityService | `TvAccessibilityService`: all interactive windows (app, IME, system dialogs; the server's own excluded), view ids, not-important views, all event types; no key filtering. Window-state events of real activities give the epoch (no key injection, no shell) |
| Snapshot pipeline | In core (Mac-tested): elements, labels (unlabeled elements under a quarter of the screen get `label_hint`, their view id in words, which counts as a label in perception and for the floor; the rendering adds a position hint), roles, rows (collection/scrollable parent, else y-band; Leanback row titles), texts, focus, masked text fields, perception, priority order and caps, refs/epochs (`RefRegistry`), nonce-wrapped text, `ChangeSummary` |
| Working tools | `tv_guide`, `tv_info` (accessibility reported live, current epoch and app), `tv_snapshot` (`screenshot: true` attaches an image, see Screenshots), `tv_list_apps` (LEANBACK_LAUNCHER + LAUNCHER, system apps included; works without accessibility), `tv_launch` (package or exact label), `tv_open_link` (VIEW intent; only `https`, `http`, `vnd.youtube`, `youtube`, `nflx`, `market` and `settings` links, others such as `intent:`, `content:`, `file:` get `bad-args`; settings/purchase/subscription/sign-in/account-switch links return `needs-confirmation`), `tv_back`/`tv_home` (accessibility global actions), `tv_wait_for` (settled, app, text, text_gone, ime_shown, ime_hidden), `tv_key`, `tv_screenshot`, `tv_focus`, `tv_select` |
| Without the service | The server keeps running; tree/action tools return `permission-missing` (`details.permission: accessibility`) |
| Local ADB (stage 3a) | `core/adb/`: ADB wire protocol (CNXN/AUTH/OPEN/OKAY/WRTE/CLSE, checksums, max payload), AUTH with the server's own 2048-bit RSA key (mincrypt public-key format, SHA-1 DigestInfo signature), many concurrent streams on one connection with flow control and timeouts. `LocalAdbLink` connects lazily to `127.0.0.1:5555` (started by `tv_info`, `tv_key`, screenshots), states `connected` / `connecting` / `waiting-for-user` / `unauthorized` / `unavailable`; it never re-sends AUTH while the TV's prompt is up, waits 60 s after a refused prompt, and reconnects silently with the same key |
| `tv_key` | Contract keys to Android keycodes (no POWER/SLEEP). Keys go to `KeyServer` (`shell/`), a helper the server starts once from its own APK with `app_process` in the shell user's context and feeds one line per key (arrows and CENTER with input source D-pad like a remote's, other keys keyboard: on the MiTV a keyboard-source DOWN never leaves MovieBoxPro's search field); if it cannot start, `input keyevent` (one command per call, `times` batched, `--longpress`). Settle: arrows 120 ms quiet (max 0.8 s), HOME until the launcher, others 300 ms (max 3 s). `committed` says whether a key may have been sent. CENTER is one press per call (`times` 1) and passes the safety floor's check on the focused element (`needs-confirmation`, nothing pressed). `keys` (contract 0.2.0): up to 10 keys in one call for transient overlays (players hide their controls ~3 s after a key), one helper command per key with 100 ms quiet (max 300 ms) between them, the last key's usual settle, one change summary (`Pressed DOWN, RIGHT x2, CENTER`); a CENTER only last, classified on a fresh look right before it (a refusal stops there: `needs-confirmation` with `committed: true` and the change of the earlier keys) |
| Screenshots | `tv_screenshot`, and `screenshot: true` on `tv_snapshot` and the action tools: raw `exec:screencap` (debug-line prefix skipped; `screencap -p` as fallback), `blocked` when there is no image data, `black` when 98% of a 64x36 grid is near-black (no image sent), else box-scaled to `max_side` (default 960) and JPEG 70 (or PNG), sent as an MCP image block; the status becomes the epoch's `perception.capture` |
| Without local ADB | `tv_key` and `tv_screenshot` return `permission-missing` with `details.permission: local_adb` and a message saying what the user must do (accept the prompt, or turn on network debugging); `screenshot: true` answers capture `unavailable`; `tv_info` shows `local_adb: false` and the link state in its text |
| `tv_focus` (stage 3b) | `core/Navigator` ladder: first, with keys, BACK when an on-screen keyboard is open (it takes the D-pad and CENTER even after `ACTION_FOCUS` moved input focus out of its field, seen with Gboard; `change.action` says so, `focus-failed` if it stays open); already focused; (a) `ACTION_FOCUS` (input focus; the server never uses accessibility focus) (settle 40/150 ms, one look; it counts only when the node has input focus in the window that has input focus); a DOWN to wake focus if none; (b) predicted path, up to 2 legs from row/column positions (a leg that changes nothing drops to (c)); (c) stepped, one key at a time, row first (but a target straight below/above or beside is approached only vertically/horizontally, so a wide search field never goes LEFT into a side bar toward a suggestion), relocating the target by label, loop guard, at most 25 presses. Failures are `focus-failed` naming refs only, with `details.presses`; the rung used is in `change.action` |
| `tv_select` (stage 3b) | Safety floor first (before any side effect), then `tv_focus`'s ladder, then a fresh look (input focus must still be on the target, in the input-focused window; else `focus-failed` and no CENTER: a player's overlay may have hidden), then CENTER through KeyServer (`ACTION_CLICK` only for elements that cannot take focus, or without local ADB; `FocusTools.CLICK_PACKAGES` is the per-app quirk list, empty). Launcher quirk: CENTER on an Android TV Home app card opens its card menu (Open / Move / Remove from favorites; same with `input keyevent`, ENTER and `ACTION_CLICK`), so when that menu appears with Open focused, `tv_select` presses CENTER once more and says so in `change.action`; `tv_key` stays raw |
| Safety floor (stage 3b) | `core/SafetyFloor` per protocol/README.md section 9: purchase, subscription, sign_in_out, account_switch, settings; English whole words, Arabic word starts with prefixes (و ف ب ل ك ال ...) and suffixes after normalization (tashkeel, tatweel, hamza carriers أ إ آ to ا, ئ to ي, ؤ to و (a bare ء stays, so شراء never prefixes شراب), ى/ي, ة/ه, Arabic-Indic digits); a phrase's later Arabic words may drop their ال (تسجيل دخول); beyond the spec's table also install/تثبيت, استأجر/تأجير, plans, try (it) free, log off, sign off, سجّل الدخول/الخروج, and خروج only as a whole label (so an app's own "خروج" exit button asks too, "خروج من التطبيق" does not); prices; context from row title, system dialogs, window titles and profile pickers. In Settings packages: toggles, sliders, checkables and rows containing a switch (`Item.control`, e.g. System sounds) are `settings`; destructive words anywhere; other categories only when the label starts with them, so menu entries that only open sub-pages (Accounts & Sign In) pass; OK/Yes/Continue read the page. Opaque and blind trees are never classified. `core/Confirmations`: one store for select, CENTER and links; 120 s; a confirmed retry must match epoch, ref, label and package (else `target-stale`), one press per confirmation. `SafetyFloor.typingBlocked` is the `policy-blocked` hook for `tv_type` |
| `tv_type` (stage 4) | `core/TypeTool` ladder: (a) `set_text` = accessibility `ACTION_SET_TEXT` when the field advertises it (append = current value + text), kept when the value changed; (b) `ime` = the server IME (`android/TvmcpIme`, no visible keys) commits the text (replace selects all first) for fields that refuse set_text. No `input text` rung (the contract's `field.method` has no value for it; it cannot type Arabic). `core/ImeSwitch` reads `default_input_method`, enables our IME once (`ime enable`), `ime set`s it for the call and always switches back in a `finally` (checked; `tv_info` also repairs a default left on ours after a crash). Password/PIN fields: `policy-blocked` before anything happens. `submit`: safety floor (`classifySubmit`) first, then the field's editor action through the IME (both rungs), else ENTER on the focused target. Typed text never goes over ADB, into logs or `change.action`. Debug knob: `DumpReceiver --es type_skip set_text` forces the IME rung (`none` resets) |
| Playback (stage 4) | `core/MediaDump` parses `dumpsys media_session` (owner declined the notification listener) run over the local ADB link (~40 ms on the TV): picked session, state, title/subtitle (MediaDescription split from the right), position extrapolated with `elapsedRealtime`, actions; `duration_ms` is always null (the dump has none). `core/PlaybackSource` caches a reading 1 s for snapshots; media actions and playback waits read afresh; the navigator's intermediate looks skip it. `ChangeSummary.playback_changed` compares state/package/title/subtitle. Titles render only inside the wrapper. No session playing: the foreground app's (never the launcher's) media players from `dumpsys audio`'s player list (`AudioDump.playerState`, by uid from PackageManager; started is playing, paused is paused; SoundPool and UI-sound usages ignored), `source: "audio"`, no title/position/actions (MovieBoxPro's player has no session) |
| `tv_media` (stage 4) | With a session: transport controls through the KeyServer helper (`media <pkg> <cmd> <ms>`: a `MediaController` built in the shell user's context, like the `media` command), `via: session`, seeking included; without a session or helper: media keys, `via: key`; seek without a seeking session → `action-unsupported`. Polls playback up to 1.5 s until play/pause/stop shows |
| `tv_volume` (stage 4) | `core/AudioDump` parses the music stream from `dumpsys audio` (level scaled 0-100, muted, fixed-volume outputs). up/down/mute/unmute are volume keys through the helper (the TV shows its bar; mute/unmute only press when the state needs it); set is `media volume --stream 3 --set` |
| `tv_wait_for` | All conditions, `playing`/`paused` from fresh playback readings (`action-unsupported` without the local ADB link). `settled`: no accessibility events for 500 ms; when the tree is opaque or none, the local ADB link is up and no session with transport actions plays, also a still screen (`core/ScreenStill`, below), else `timeout` |
| Still screen | `core/ScreenStill` over `ScreenCapture.signature()` (raw screencap reduced to a 64x36 mean-luma grid, no encoding). Settled when two grabs match over 600 ms (2.5 s on a sparse screen: loading pages are a spinner or splash on blank), or a small region (<= 20% of the cells) loops for 3 s on a page with content (a live preview on the focused card). Used by `tv_wait_for settled` and, for up to 6 s after the tree settled, by `tv_launch`/`tv_open_link` (`settled: false` if it never stops). Tree screens (launcher, Settings) take no screenshot. Needs the link connected (`tv_info` connects it) |
| mDNS (stage 4) | `android/Discovery`: NsdManager registers `_tvmcp._tcp` on 8765 with instance = device name and TXT `cv`, `name`, `model`, `id`, `path=/mcp`, `auth=bearer` |
| `tv_info` | `ime` and `media_session` are true when the build has them and the local ADB link is up (both work over it) |
| Not done | Events (contract 0.2). Done since stage 4: **New token** on the TV, `notifications/cancelled` (see Token and Caveats) |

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

Measured over HTTP from the Mac (stage 3b, on the MiTV launcher and Settings): rung (a) works on the launcher
(cards in every row, partly offscreen cards, tabs) and in Settings, 0 presses, 0.3-0.44 s in the server, 0.4-1.25 s
wall. With rungs skipped (debug knob below): predicted path to a far card DOWN x2 RIGHT x2, 1.5 s in the server,
1.9 s wall; stepped, same keys, 2.3 s / 2.6 s; tab bar RIGHT x2 0.8 s. `tv_select` of the YouTube card (focus,
CENTER, CENTER on Open) ~3 s wall including the KeyServer start; the launcher Settings button 1.6-1.9 s.
`needs-confirmation` answers in ~0.13 s with focus unchanged. `tv_home` 1.07-1.15 s vs `tv_key HOME` 1.04 s;
`tv_back` ~0.85 s vs `tv_key BACK` ~0.93 s. Tab refs go `target-stale` once the page scrolls (correct).

Measured over HTTP from the Mac (stage 4, on the MiTV): `tv_type` into the launcher's search field (Google
Assistant "Click to type", `keyboard_input` EditText): set_text "lofi" 1.1 s wall (0.5 s in the server), Arabic
"موسيقى هادئة" 1.6 s with a screenshot, both shown on screen; IME rung (forced) Arabic 2.9 s wall incl.
screenshot (1.1 s in the server), LatinIME back as default afterwards. YouTube: deep link to the lofi search 2.4 s,
DOWN + CENTER on a result, `tv_wait_for playing` met in 0.36 s (1.0 s wall); `tv_media` pause/play/seek_relative via
the media session 0.85-0.87 s each (state confirmed in the result); `tv_wait_for paused` 0.42 s. `tv_snapshot`
with playback 0.25-0.4 s wall. `tv_volume` up 0.94 s, down 0.68 s, set 1.28 s. That search field rotates its hint
(the label), so its ref changes every few seconds: type into the focused field without a ref there.

Measured over HTTP from the Mac (still-screen settle, on the MiTV, YouTube deep link to the lofi search; times
from the call, results judged from frames the TV captured itself every ~0.5 s): before, `tv_open_link` settled
after 1.1 s and `tv_wait_for settled` was met at 1.9 s while the spinner showed until 2.6 s and the results until
3.7 s. Now, warm: spinner until 3.5 s, results complete at 4.5 s, `tv_open_link` returns settled at 6.6 s (5.6-7.7 s
in runs without the frame capture); a following `tv_wait_for settled` 2.0-3.4 s (two grabs). Cold (YouTube
force-stopped): results complete at 12.4 s, `tv_open_link` returns `settled: false` at 9.5 s (6 s watch cap),
`tv_wait_for settled` met at 12.8 s. A grab costs ~1-1.4 s while YouTube loads (the 8 MB frame through adbd).
Launcher unchanged: `tv_home` 0.67-0.72 s in the server, `tv_wait_for settled` 0.5-0.73 s, no screenshot.
Known limit: a thumbnail that stalls for over a grab interval on an otherwise drawn page can pass as still.

Debug knob: `adb shell am broadcast -n app.androidtv.mcpserver/.android.DumpReceiver --es nav_skip accessibility`
(or `accessibility,predicted`) makes the navigator skip rungs; `--es nav_skip none` resets.

## Local ADB and the one-time prompt

The server sends keys and takes screenshots through the TV's own adbd on `127.0.0.1:5555` (decision A6), with
its own key pair, generated on the first connect and kept in its private storage (`files/adb/`, never logged).
The first connect makes the TV show **"Allow USB debugging?"** with the key's fingerprint. Accept it with the
remote, with **"Always allow from this computer"** ticked; until then `tv_info` reports
`local_adb: waiting-for-user` and the key/screenshot tools explain this to the model. The server keeps that one
connection waiting and does not ask again; if the prompt is denied or dismissed, a later `tv_info` (after a
minute) shows it once more. This TV's adbd never answers the waiting connection after "Allow", so while
waiting, every `tv_info` (at most every 5 s) also tries a silent probe connection that only signs the token and
never sends the public key, which cannot show a second prompt. The prompt opens under the screensaver if one is running: wake the TV to see it.
Network debugging must stay on (it is what the Mac's adb uses too).

To revoke: Settings > Device Preferences > Developer options > **Revoke USB debugging authorizations**. That
revokes every allowed key, **the Mac's adb key included**, so the Mac then needs its own prompt accepted again.
Deleting the server's app data makes it generate a new key (and a new prompt).

## Layout

| Path | What |
|---|---|
| `src/app/androidtv/mcpserver/core/` | Pure Java (no `android.*`): strict JSON (`Json`), HTTP/1.1 server (`HttpServer`), `BearerAuth`, MCP dispatch (`McpServer`, `McpHttpHandler`), tool registry and result builders, `tv_guide`/`tv_info`, token and install-id storage (`Secrets`). Runs and is tested on the Mac JVM |
| `src/app/androidtv/mcpserver/core/relay/` | Relay client (A25): `WebSocketClient` (RFC 6455), `RelayHttp`, `RelayPairing` (device grant), `RelayStore` (`files/relay/`), `RelaySession`/`RelayLink` (connection loop), `RelayStatus`, `QrCode` |
| `src/app/androidtv/mcpserver/core/adb/` | ADB client: `AdbMessage` (framing), `AdbKeys` (key format, signature), `AdbConnection` (handshake, streams), `AdbKeyStore`, `LocalAdbLink` (the lazy link and its states) |
| `src/app/androidtv/mcpserver/shell/` | `KeyServer`: runs in the shell user's context via `app_process`, injects keys with `InputManager` and sends media transport controls |
| `src/app/androidtv/mcpserver/android/` | Foreground `McpServerService` hosting the server, `MainActivity` (status screen), `BootReceiver`, `DeviceInfoProvider` (tv_info facts), `TvAccessibilityService`, `TvmcpIme` (the keyboard), `Discovery` (mDNS), `NodeCapture` (node trees to the core model, password/PIN text masked here), `AndroidDevice` (core `Device`: tree, global actions, app and link starts), `DumpReceiver` (debug node dumps) |
| `AndroidManifest.xml`, `res/` | minSdk 26, targetSdk 34 (Play Protect blocks low targetSdk), Leanback + normal launcher, vector banner |
| `build.sh` | Builds `build/androidtv-mcp-server.apk` |
| `test.sh` | Mac JVM tests for core, plus the contract check |
| `tests/` | Java tests (main-based runner, no JUnit), `ContractDump`, `test_server_contract.py`, `fixtures/` (real node dumps from the TV, redacted) |

HTTP server notes: bodies need `Content-Length`; any `Transfer-Encoding` (chunked) gets 411, which MCP clients
never hit (they send small JSON bodies with a length). `Expect: 100-continue` is honoured. Keep-alive is on
(`Keep-Alive: timeout=5`). Against slow or idle clients: a request's first byte must come within 5 s (new and
kept-alive connections), then a 5 s read timeout and a 10 s whole-request deadline; discarding an unread body
before closing stops after 2 s; at most 4 connections per client address and 8 worker threads (503 beyond).
Request line 8 KiB, headers 32 KiB. Bound to `0.0.0.0:8765`.

## Build

Needs only what is already installed (nothing is downloaded): Homebrew `openjdk@17`, `~/Android/sdk-min`
(`android-14` = build-tools 34, `android-10/android.jar` = platform 29), `python3`, `zip`.

```
apps/androidtv-mcp-server/build.sh
```

Steps: `protocol/bundle.py` → `assets/tools.json`; `TVMCP_RELAY_URL` → `assets/relay_url` (see Remote relay); aapt2 compile/link (versionName from `protocol/VERSION`,
versionCode `major*10000 + minor*100 + patch`); javac (`-source/-target 8` against `android.jar`); d8
`--min-api 26`; zipalign; apksigner. The signing key lives **outside the repo** at
`~/.android-keys/tvmcp-debug.keystore` (alias `tvmcp`, password `android`) and is created on first build.
Override paths with `TVMCP_JDK`, `TVMCP_ANDROID_SDK`, `TVMCP_KEYSTORE`.

## Install and run

```
adb -s 192.168.8.102:5555 install -r apps/androidtv-mcp-server/build/androidtv-mcp-server.apk
adb -s 192.168.8.102:5555 shell am start -n app.androidtv.mcpserver/.android.MainActivity
```

The activity starts the foreground service and shows status, the LAN URL, the token and the registration line.
The service also starts on boot and after an `install -r` update, and keeps running after leaving the activity.
Logs: `adb logcat -s Tvmcp` (tokens and tool arguments are never logged).

## Server keyboard (IME)

The server ships an input method, **the server keyboard** (`app.androidtv.mcpserver/.android.TvmcpIme`). It enables it
itself the first time `tv_type` needs it (`ime enable`), makes it the default only while it types, and switches
back to the previous default (a failed switch-back makes `tv_type` return an error saying so). While it is the
default, the previous id is kept in `files/ime_previous` (private storage); a server that starts with that file
present (a crash mid-typing) reconnects its local ADB link and switches back, and `tv_info` does the same when no
action is running. Before committing, the IME checks the editor it is attached to: never a password/PIN input type,
never another package than the target field's window, and the field with input focus must be the target (else
nothing is typed). Edits that miss their deadline are dropped (`core/Handoff`), so no text arrives after a timeout.
If the saved keyboard no longer exists, recovery falls back to the best enabled one (system keyboards first, then
others, keyless helpers last; never ours). On API 28+ the IME also switches itself away when a field starts input
and no `tv_type` is typing through it, which works without the ADB link. `tv_type` submit sends the field's own
editor action (search, go...) through the IME, falling back to ENTER (`DumpReceiver --es type_skip ime_submit`
forces ENTER; this fixed the launcher search overlay closing on ENTER, live task T9). On the MiTV the values before stage 4 were:

```
default_input_method  = com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME
enabled_input_methods = com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME:com.google.android.katniss/com.google.android.voicesearch.ime.VoiceInputMethodService:com.google.android.tv.remote.service/.ImeBridgeService
```

To restore by hand (e.g. after uninstalling the server mid-typing):

```
adb -s 192.168.8.102:5555 shell ime set com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME
adb -s 192.168.8.102:5555 shell ime disable app.androidtv.mcpserver/.android.TvmcpIme
```

## Accessibility service

Enable it on the TV (Settings > Device Preferences > Accessibility > TV MCP Server) or over adb. Append to the
existing list rather than overwrite it, and note the old values so they can be restored:

```
adb -s 192.168.8.102:5555 shell settings get secure enabled_accessibility_services   # keep this value
adb -s 192.168.8.102:5555 shell settings put secure enabled_accessibility_services \
    "<old value>:app.androidtv.mcpserver/app.androidtv.mcpserver.android.TvAccessibilityService"   # just ours if old is null
adb -s 192.168.8.102:5555 shell settings put secure accessibility_enabled 1
```

It stays enabled across `install -r` updates. To turn it off again (the value before was `null`, and
`accessibility_enabled` was `0`):

```
adb -s 192.168.8.102:5555 shell settings delete secure enabled_accessibility_services
adb -s 192.168.8.102:5555 shell settings put secure accessibility_enabled 0
```

## Node dumps (debug)

`DumpReceiver` writes the current screen's plain node model as JSON (the fixture format), guarded by
`android.permission.DUMP`, which adb's shell holds and ordinary apps cannot get. Redact names, accounts and
network names before committing a dump as a fixture.

```
adb -s 192.168.8.102:5555 shell am broadcast -n app.androidtv.mcpserver/.android.DumpReceiver --es name launcher
adb -s 192.168.8.102:5555 shell run-as app.androidtv.mcpserver cat files/dumps/launcher.json > launcher.json
```

## Token

Created on first start: 32 bytes from `SecureRandom`, base64url without padding (43 chars), stored in the app's
private `files/auth_token` and reused after. Shown on the TV screen, and (this is a debuggable development
build) readable over ADB:

```
adb -s 192.168.8.102:5555 shell run-as app.androidtv.mcpserver cat files/auth_token
```

To replace it, press **New token** twice within 5 s on the server's screen: a running server restarts with the new
token, and every client must be registered again.

## Register in Claude Code (decision A22)

```
claude mcp add --transport http tv http://192.168.8.102:8765/mcp --header "Authorization: Bearer <token>"
```

Keep the token in Claude's own config or an environment variable, never in the repo. For example, without
printing it:

```
claude mcp add --transport http tv http://192.168.8.102:8765/mcp \
    --header "Authorization: Bearer $(adb -s 192.168.8.102:5555 shell run-as app.androidtv.mcpserver cat files/auth_token | tr -d '\r\n')"
```

Then `claude mcp list` shows `tv`, and the model gets `protocol/guide.md` as the server instructions. The endpoint
is also discoverable: `dns-sd -B _tvmcp._tcp` then `dns-sd -L <instance> _tvmcp._tcp local`.

## Remote relay (A25)

A second way in, beside the LAN: the server opens an **outbound** WebSocket to the relay
([`docs/remote-relay.md`](../../docs/remote-relay.md), wire contract [`protocol/relay.md`](../../protocol/relay.md)), so
Claude on the phone can drive the TV from anywhere. Every incoming JSON-RPC message goes through the same
`McpServer` as `/mcp` (same tools, refs, safety floor and confirmations). Off by default; LAN mode is unchanged.

- **Relay URL**: built in with `TVMCP_RELAY_URL=https://… apps/androidtv-mcp-server/build.sh`, or set on the TV
  in `files/relay/url` (wins). Only `https://` (`http://` only to localhost). No URL: the section is hidden and no
  connection is made.
- **Pair**: on the server's screen, **Turn on remote control**. The TV calls `/tv/init` and shows the code
  (`XXXX-XXXX`), the address and a QR code of `verification_uri_complete`; approve on the phone. The TV polls
  `/tv/token` (`slow_down` +5 s, an expired code starts over, a refusal turns remote control off).
- **Stored** in private `files/relay/`: `credentials` (`tv_id`, name, account label, and the device secret wrapped
  with an AES-256-GCM key in the Android Keystore, alias `tvmcp-relay`), `enabled`, `url`. Never logged. After a
  reboot the service reconnects without pairing again.
- **Link**: `wss://<relay>/tv/connect` with `Authorization: Bearer <tv_id>.<device_secret>`, a `hello`, then
  `rpc` → `rpc_result` on up to 4 worker threads (32 queued; beyond that a JSON-RPC error "busy"); text `ping`
  every 30 s, no `pong` within 60 s → reconnect; reconnects back off 1, 2, 4 … 60 s (±25%). A 401, close code 4401 or
  `{"type":"unpaired"}` deletes the credentials and shows "Not paired".
- **Status** on the screen: Not paired / Pairing / Connecting / Connected as <name> / Offline: <reason> / Off.
  Also in logcat (`relay: …`, never the code or secret). `tv_info` does not show it: its `outputSchema` is strict
  (`additionalProperties: false`), so the contract is unchanged.
- **Turn off** keeps the pairing; **Unpair** (press twice within 5 s) deletes it here and calls `/tv/unpair`.
- Debug knobs (debuggable builds, through `DumpReceiver`):

```
adb shell am broadcast -n app.androidtv.mcpserver/.android.DumpReceiver --es relay_url https://relay.example.com   # none removes; restarts the server
adb shell am broadcast -n app.androidtv.mcpserver/.android.DumpReceiver --ez relay_on true    # or relay_off, relay_unpair
```

## Test

```
apps/androidtv-mcp-server/test.sh      # also run by scripts/test.sh
```

Compiles core and tests with `javac --release 8` and runs them on the Mac JVM: JSON (strictness, Arabic,
surrogates), MCP dispatch (initialize negotiation, tools/list, tools/call happy and error paths), bearer auth,
HTTP over real sockets (401, 403, 404, 405, 411, 413, 202, keep-alive, 100-continue), the snapshot pipeline on
synthetic trees and on the real dumps in `tests/fixtures`, and the tools against `FakeTv`, a fake TV
that replays those dumps. Stage 3a adds ADB framing, checksums, the key encoding and a signature round trip
(`AdbWireTest`), the client and `LocalAdbLink` against `FakeAdbd`, a small adbd on a real socket (prompt once,
silent reconnect, refusal back-off, chunked and concurrent streams, timeouts), `tv_key`, the key helper client,
and raw-screencap parsing, black detection and scaling with fake frames (`ScreenshotTest`). Stage 3b adds the
safety floor's classifier (`SafetyFloorTest`: English and Arabic, normalization, false positives, context, the
real launcher and Settings dumps), the navigator on `GridTv`, a fake Google TV home with tabs, fixed-focus and
row-memory rows, walls, dropped keys and the card menu (`NavigatorTest`, including the prototype's navigator
tests), and `tv_focus`/`tv_select` with the confirmation lifecycle (`FocusToolsTest`). Stage 4 adds the
`dumpsys media_session`/`audio` parsers on real dumps from the TV (`tests/fixtures/dumpsys`, `MediaDumpTest`),
playback in snapshots/changes/waits (`PlaybackTest`), `tv_media` (`MediaToolTest`), `tv_volume`
(`VolumeToolTest`), and `tv_type` on `FieldTv`, a fake search screen with set_text, IME-only and password fields
and the IME settings (`TypeToolTest`: ladder decisions, Arabic round trip, append, masking/policy-blocked, submit
and its confirmation, keyboard restored on failure, crash recovery). The relay client adds the WebSocket client
against `FakeWsServer`, a WebSocket server on a real socket (`WebSocketClientTest`: handshake and accept check, 401,
masking, 16/64-bit lengths, fragments with interleaved ping, close codes, 8 MiB limit, binary refused, read
timeout), `RelayHttpTest` against the server's own `HttpServer`, the device grant with a scripted relay
(`RelayPairingTest`), `RelayStoreTest`, `RelayLinkTest` end to end (pairing, hello, rpc through `McpServer`,
notifications, concurrent calls, no-pong reconnect, retries, 401/4401/`unpaired`, unpair, turn off) and
`QrCodeTest` (versions 1, 7 and 10 against macOS Core Image's encoder). Then `ContractDump`
writes the server's real responses, and `tests/test_server_contract.py` checks them with the validator from
`protocol/tests/test_contract.py`: `tools/list` must equal `bundle.py` output exactly and every tool result
(95 responses, including tv_type set_text/append/ime-Arabic/policy-blocked/submit confirmation, tv_media
session/key/seek, tv_volume, tv_wait_for playing, focus/select ok, focus-failed, needs-confirmation, target-stale, typing policy-blocked, launch, back, home, deep link, needs-confirmation, waits, keys, screenshots ok/black/
blocked, local ADB waiting-for-user, key timeout and accessibility-off cases)
must satisfy its canonical `outputSchema`.

Manual check against the TV (read the token as above into `$TOKEN`):

```
curl -s -X POST http://192.168.8.102:8765/mcp -H "Authorization: Bearer $TOKEN" \
     -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"info","arguments":{}}}'
```

## Caveats

- Known gap in the safety floor: LEFT/RIGHT on a focused Settings slider (volume, brightness, picture settings)
  changes the value directly and is not classified (arrows are never flagged, spec section 9.2). Only CENTER,
  `tv_select`, `tv_type` submit and links are commit actions.

- Android versions: the service declares `foregroundServiceType="connectedDevice"` (with
  `FOREGROUND_SERVICE_CONNECTED_DEVICE` and `CHANGE_NETWORK_STATE`) for Android 14+; `QUERY_ALL_PACKAGES` so app
  lists, launches and snapshot labels work on Android 11+ (sideloaded, so no Play policy applies);
  `ACCESS_NETWORK_STATE` for mDNS, which retries failed registrations with backoff and re-registers on a network
  change (`core/MdnsKeeper`). On Android 8.x pane titles and headings are missing (API 28 calls are guarded).
  Only Android 10 (the MiTV) has been run.
- Safety floor additions after the external review: Allow on permission prompts and the USB-debugging prompt is
  `settings`; a bare Continue/OK/متابعة outside Settings asks only when the page shows a price, plan, trial or
  sign-in; split 4-6 box PIN fields are sensitive; a CENTER confirmation covers one press kind (short or long); a
  link confirmation is tied to the app that opens it.
- `notifications/cancelled` stops `tv_wait_for` and actions that have not yet touched the TV (`core/Cancellation`).
- `android:debuggable="true"` is for development only (it allows `run-as`). Plain HTTP: the token is sniffable on
  the LAN (protocol/README.md section 5 lists the hardening still to do).
