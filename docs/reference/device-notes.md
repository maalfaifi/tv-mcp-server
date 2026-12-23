# Device notes

Facts, measurements, quirks of the TVs the server has run on: Xiaomi MiTV, and the TCL in its own section at the end. Use to judge timings and restore TV by hand.

## The TV

- Xiaomi MiTV, `Build.MODEL` `MiTV-MOOQ0`, Android 10 / API 29, 1920x1080.
- Launcher: classic "Android TV Home" UI, `com.google.android.tvlauncher` (tabs Home/Shop/Apps, rows "Favorite Apps",
  ...).
- Screensaver: full-screen system window `com.mitv.dream`; HOME wakes it. System dialogs ("Allow USB debugging?") open
  *under* a running screensaver: wake TV to see them.
- Asleep TV: `adb connect` says "No route to host"; wake, retry.
- Play Protect blocks APKs with low targetSdk: build targetSdk 34.
- Owner already sideloaded `local.tvhelper` (Bluetooth remote fix, same no-Gradle build). Never touch it.
- mDNS instance name: `MiTV-MOOQ0`.

## Values to restore

Accessibility, before the server (restore with commands in
[build and install](../guides/build-and-install.md#accessibility-service)):

```
enabled_accessibility_services = null
accessibility_enabled          = 0
```

`am force-stop` on server app clears both: re-enable service afterwards.

Keyboard, before the server's keyboard (restore with commands in [debugging](../guides/debugging.md#restore-the-keyboard)):

```
default_input_method  = com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME
enabled_input_methods = com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME:com.google.android.katniss/com.google.android.voicesearch.ime.VoiceInputMethodService:com.google.android.tv.remote.service/.ImeBridgeService
```

Xiaomi packages disabled 2026-12-12 with `pm disable-user --user 0` (PatchWall, analytics). HOME and Inputs panel
belong to `tvlauncher`, still work. Undo: `adb -s $TV shell pm enable <package>`.

```
com.mitv.tvhome.atv
com.miui.tv.analytics
com.xiaomi.statistic
```

Disabling `com.google.android.tvrecommendations` doesn't remove launcher's promoted rows (tried 2026-12-12, also across
reboot); re-enabled. It is the only notification listener, but launcher's notifications panel says "No notifications"
with it on or off, even after test `cmd notification post`.

Volume: owner's music-stream level was 5 (6 on 2026-12-07, changed outside the suite).

## ADB and shell

- `screencap` prints debug lines before output, PNG and raw alike (`core/legacy/Screencap` skips them).
- `screencap -p` ~2.1 s (PNG encoding); raw `screencap` ~0.3 s (8.3 MB RGBA, 16-byte header
  width/height/format/dataspace): server uses raw.
- `input keyevent` ~0.76 s per call whatever number of keys (app_process start); `adb shell true` ~0.12 s.
- Shell user is in `input` group.
- `uiautomator dump` ~2-2.5 s: navigating over adb from Mac cost ~5 s per key press (reason for on-TV server).
- This adbd never sends CNXN on the connection that waited for "Allow USB debugging?" prompt; server notices with
  silent signature-only probes every 5 s.
- "Allow USB debugging?" prompt didn't show in screenshots even with window focus; key accepted with "Always allow"
  seconds after prompt opened.

## Measured server timings

Over HTTP from Mac, build 0.2.0 unless noted.

| What | Time |
|---|---|
| `tv_snapshot` | 70-180 ms on launcher, 30-110 ms in YouTube and Netflix; with playback 0.25-0.4 s wall |
| Node dump through service | 12-150 ms on TV |
| `tv_launch` | 1-3.5 s |
| `tv_open_link` to YouTube search | ~3.4 s (2.4 s on 2026-12-06 build); with still-screen settle see below |
| `tv_home` | 0.8-3.6 s; 2026-12-06 build 1.07-1.15 s vs `tv_key HOME` 1.04 s; launcher 0.67-0.72 s in server |
| `tv_back` | ~0.85 s vs `tv_key BACK` ~0.93 s |
| `tv_key` arrows | 0.5-0.6 s per call with change summary (settle ~0.37 s); KeyServer starts once in ~1 s, then key costs milliseconds |
| `tv_key HOME` from an app | 1.4-2 s |
| `tv_screenshot` at 960 px | 1.0-1.2 s (screencap + 8 MB transfer over adbd ~0.7 s, scaling + JPEG ~0.15 s); 1.2-1.5 s while live video plays; ~0.36 s when blocked |
| `tv_focus` rung (a), launcher and Settings | 0 presses, 0.3-0.44 s in server, 0.4-1.25 s wall |
| `tv_focus` predicted path, DOWN x2 RIGHT x2 | 1.5 s in server, 1.9 s wall; stepped 2.3 s / 2.6 s; tab bar RIGHT x2 0.8 s |
| `tv_select` YouTube card (focus, CENTER, CENTER on Open) | ~3 s wall incl. KeyServer start; launcher Settings button 1.6-1.9 s |
| `needs-confirmation` | ~0.13 s, focus unchanged |
| `tv_type` launcher search, set_text "lofi" | 1.1 s wall (0.5 s in server); Arabic "موسيقى هادئة" 1.6 s with screenshot |
| `tv_type` IME rung (forced), Arabic | 2.9 s wall incl. screenshot (1.1 s in server); LatinIME default again afterwards |
| `tv_wait_for playing` after DOWN + CENTER on a result | 0.36 s (1.0 s wall); `paused` 0.42 s |
| `tv_media` pause/play/seek_relative via session | 0.85-0.87 s each |
| `tv_volume` | up 0.94 s, down 0.68 s, set 1.28 s |
| `dumpsys media_session` over local ADB | ~40 ms |

Still-screen settle (YouTube deep link to lofi search, judged from frames TV captured every ~0.5 s):

- Before it: `tv_open_link` settled at 1.1 s, `tv_wait_for settled` at 1.9 s, while spinner showed until 2.6 s,
  results until 3.7 s.
- Warm: spinner until 3.5 s, results 4.5 s, `tv_open_link` returns settled at 6.6 s (5.6-7.7 s without frame
  capture); following `tv_wait_for settled` 2.0-3.4 s (two grabs).
- Cold (YouTube force-stopped): results 12.4 s, `tv_open_link` returns `settled: false` at 9.5 s (6 s watch cap),
  `tv_wait_for settled` met at 12.8 s.
- Grab costs ~1-1.4 s while YouTube loads (8 MB frame through adbd). Launcher: `tv_wait_for settled` 0.5-0.73 s, no
  screenshot.
- Known limit: thumbnail stalled over a grab interval on an otherwise drawn page can pass as still.

Possible speed-up, not done: capture + scale in shell-side helper (as scrcpy does) instead of moving 8 MB through adbd.

## Screen capture by app

- Netflix: `blocked` (screencap returns no data).
- YouTube: works. Screenshot attached to `tv_launch` of YouTube can be `black`: settles on YouTube's black splash.
- Xiaomi TV+ live video: sometimes captured (channel overlay forces GPU composition), sometimes `black` (hardware
  video overlay).

## Launcher and app quirks

- Pressing launcher app card (CENTER, ENTER, `input keyevent` or `ACTION_CLICK`) opens its card menu (Open / Move /
  Remove from favorites); `tv_select` presses CENTER again on Open. Not covered by safety floor: "Remove from
  favorites".
- Launcher search ("Click to type", Google Assistant, `keyboard_input` EditText, `com.google.android.katniss`): real
  EditText with set_text. Rotating hint is its label, so ref changes every few seconds: type into focused field
  without a ref. ENTER closed overlay with no results; field's editor action works (live task: launcher weather
  search). Google's results activity opens ~3 s after submit.
- YouTube: opaque tree (screenshot + keys only); search uses in-app keyboard with no text field, so `tv_type` can't
  type there: use `https://www.youtube.com/results?search_query=<q>` via `tv_open_link` (~3.4 s). Can open on "Who's
  watching?" picker.
- YouTube Music launcher entry is a trampoline: runs in `com.google.android.youtube.tv`'s MainActivity.
- YouTube, YouTube Music, Prime Video: screenshot-only. Netflix: fully blind over ADB (empty tree, capture blocked).
  Enabling server's AccessibilityService changed nothing for them.
- Launcher, Settings, Xiaomi TV+: good trees. `ACTION_FOCUS` (rung a) works on launcher and in Settings.
- Settings has no resolution entry; Picture mode was "Movie" (2026-12-07).
- MovieBoxPro: no MediaSession (playback from `dumpsys audio`, `source: "audio"`); ignores media keys
  (`tv_media pause` does nothing): use its overlay play button. Keyboard-source DOWN never leaves its search field, so
  KeyServer injects D-pad keys with D-pad source.
- Gboard keeps D-pad and CENTER even after `ACTION_FOCUS` moved input focus out of its field: navigator presses BACK
  first.
- Player overlays hide controls ~3 s after a key (reason for `tv_key` `keys`).

## TCL Smart TV

Android 12 / API 31, 1920x1080, Google TV launcher. Measured 2026-12-22 over HTTP from Mac, contract 0.4.0 build.

- After an app update TCL blocks the accessibility service (`[TclAppBoot]:forbid bind service`) until the app is opened
  by hand; then switch its accessibility off and on.

| What | Accessibility (`takeScreenshot`) | ADB (`screencap`) |
|---|---|---|
| `tv_screenshot` at 960 px, YouTube, 8 in a row, before halving | 0.28-0.61 s, median 0.33 s | 0.59-0.79 s, median 0.69 s |
| `tv_open_link` to YouTube search, warm, 3 different searches each | settled at 3.1-5.9 s | 4.1-4.2 s; one stopped at 0.8 s on the spinner |
| `tv_wait_for settled` on a still YouTube page | 2.0 s (4.2 s while a preview loops) | not measured |
| Netflix | `black` | `blocked` |

- Hence accessibility is preferred for screenshots even with ADB connected.
- Halving on the GPU before the copy, launcher, medians of alternating runs (client / server part): 960 px 0.29 / 0.15 s →
  0.23 / 0.10 s, 640 px 0.23 / 0.14 s → 0.17 / 0.07 s, 1920 px unchanged (not halved). Text equally readable. Where the
  server's time goes at 960 px on YouTube, full → halved: system 21 → 21 ms, copy 61 → 31, black check < 1, scale 62 → 29,
  JPEG 21, snapshot after it ~12.
- USB debugging off: `tv_screenshot` 0.24-0.42 s, YouTube searches settled at 3.2-3.7 s with results drawn, the glow
  shows.
- The system keeps the `takeScreenshot` callback after answering: one that still holds its 8 MB frame runs the app out
  of memory after ~25 screenshots. 80 in a row work since the callback lets go of it (Java heap 24 MB).
- Typing and submit through accessibility, Play Store search (the one real text field found; set_text + field's enter
  action): Arabic 2.6 s, English 3.1 s, right results; USB debugging off 1.9 s and 2.2 s. ADB, same field: server IME's editor action 2.6 s, enter action
  3.4 s, ENTER key 2.8 s; no clear winner, so ADB's order stays.
- Settings: `ACTION_CLICK` on a row without focus is accepted and does nothing, also right after focus while its page still loads.
- Row that scrolls under a fixed focus by giving its cards new titles (test app): read titles stayed old until Android's node
  cache was cleared. Home screen: no outdated text in 5 moves. One read of it at rest: 8 ms with
  cache, 85 ms after clearing. 0.2 s after a key the launcher itself is slow to answer, cleared or not: median ~0.5 s, up to
  1.1 s.
- YouTube has no text field at all, so nothing can be typed or submitted there: search deep link. Google TV's search
  (`GLOBAL_SEARCH`) did not open.
- Playback from audio alone, YouTube video, against `dumpsys`: play and pause seen in 0.5 s each, toggle right both ways.
  Same with USB debugging off.
- Media keys fast forward / rewind in YouTube are no seek: they open its scrubber and leave the video paused; `play`
  resumes. A link with `&t=120s` did land at 120 s.
- YouTube's results page plays a preview with sound by itself, so without ADB "some app plays audio" says nothing about
  a video on screen. Watching the pixels anyway, 6 s at most: results opened settled, drawn, in 5.4-6.4 s, the same with
  a tone playing behind them; with a 4 s limit all came back `settled: false`. A playing video: settled in 3.5-4.1 s.
- With ADB, results opened from a playing video used to return "settled" at 0.8-1.1 s, once still showing the page
  before: the old session still said "playing", which skipped the pixel watch. Always watched now: 3.2-3.9 s, right page
  drawn. `tv_wait_for settled` during a video 3.8 s.
- YouTube videos sit in a hardware overlay here: their captures are black except captions and controls.
- YouTube can stay black for 4.2 s before its "Who's watching?" picker (seen once, opening a video link). The 2.5 s
  sparse window called that settled at 3.8 s; hence 5 s on a blank screen while nothing plays.
  Cost: always-black apps (Netflix) settle ~2.5 s later than before, 5.9-6.2 s after the tree.
- Settle times before → after that change, YouTube, few runs each, so differences are noise unless named. "Not settled":
  still changing after the 6 s watch.

| Case | USB debugging on, before | On, after | Off, after |
|---|---|---|---|
| Results from home | 3.2-4.2 s | 3.7 s | 5.8 s; one not settled at 7.0 s, page drawn |
| Results from a playing video | 4.2-4.5 s | 3.5-3.9 s | 3.7 s |
| Open a video | 5.3-6.8 s | 4.4-7.7 s | 4.0-4.2 s |
| `tv_wait_for settled` during a video | 3.3-3.7 s | 3.4-3.6 s, also 5.9 and 6.7 s | 3.4 s; one timeout after 6.7 s |
| Launch, already running | 2.7 s | 4.5 s, on a video | not settled at 7.6 s, on a video |
| Launch, force-stopped | not measured | 7.0-7.6 s, page drawn | not measured |
| Netflix launch (captures always black) | not measured | settled at 8.4 s force-stopped, 6.9 s running; `tv_wait_for settled` 6.0 s | not measured |
| Settings / HOME | 1.4-1.7 / 1.2 s | 2.5 / 1.4 s | 1.7 / 1.2 s |

- Speed-ups looked at and dropped: watching pixels while the tree settles gains nothing on results (drawn at 1.5-2.4 s,
  after the tree is quiet) and 0.5-0.9 s on a warm launch, where splashes and pickers show; closer grabs ~0.1-0.2 s;
  recognising a video by its motion cannot work on black captures.
