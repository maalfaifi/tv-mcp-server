# Device notes: Xiaomi MiTV

Facts, measurements and quirks of the one TV the server has run on. Use them to judge timings and to restore the TV
by hand. Per-app perception: [app perception audit](../reports/app-perception-audit.md).

## The TV

- Xiaomi MiTV, `Build.MODEL` `MiTV-MOOQ0`, Android 10 / API 29, 1920x1080, at `192.168.8.102:5555` on the LAN.
- Launcher: the classic "Android TV Home" UI, `com.google.android.tvlauncher` (tabs Home/Shop/Apps, rows
  "Favorite Apps", ...).
- Screensaver: a full-screen system window, `com.mitv.dream`; HOME wakes it. System dialogs such as "Allow USB
  debugging?" open *under* the screensaver if it is running: wake the TV to see them.
- Asleep TV: `adb connect` says "No route to host"; wake it and retry.
- Play Protect blocks APKs with a low targetSdk: build with targetSdk 34.
- Already sideloaded by the owner: `local.tvhelper` (Bluetooth remote fix, same no-Gradle build). Never touch it.
- mDNS instance name: `MiTV-MOOQ0`.

## Values to restore

Accessibility, before the server (restore with the commands in
[build and install](../guides/build-and-install.md#accessibility-service)):

```
enabled_accessibility_services = null
accessibility_enabled          = 0
```

`am force-stop` on the server app clears both: enable the service again afterwards.

Keyboard, before stage 4 (restore with the commands in [debugging](../guides/debugging.md#restore-the-keyboard)):

```
default_input_method  = com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME
enabled_input_methods = com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME:com.google.android.katniss/com.google.android.voicesearch.ime.VoiceInputMethodService:com.google.android.tv.remote.service/.ImeBridgeService
```

Xiaomi packages disabled 2026-12-12 with `pm disable-user --user 0` (PatchWall, analytics). HOME and the Inputs
panel belong to `tvlauncher` and still work. Undo: `adb -s 192.168.8.102:5555 shell pm enable <package>`.

```
com.mitv.tvhome.atv
com.miui.tv.analytics
com.xiaomi.statistic
```

Disabling `com.google.android.tvrecommendations` does not remove the launcher's promoted rows (tried 2026-12-12, also
across a reboot); re-enabled. It is the only notification listener, but the launcher's notifications panel says "No
notifications" with it on or off, even after a test `cmd notification post`.

Volume: the owner's music-stream level was 5 (6 on 2026-12-07, changed outside the suite).

## ADB and shell

- `screencap` prints debug lines before its output, PNG and raw alike (`core/ScreenCapture` skips them).
- `screencap -p` ~2.1 s (PNG encoding); raw `screencap` ~0.3 s (8.3 MB RGBA, 16-byte header
  width/height/format/dataspace), so the server uses raw.
- `input keyevent` ~0.76 s per call whatever the number of keys (app_process start); `adb shell true` ~0.12 s.
- The shell user is in the `input` group.
- `uiautomator dump` ~2-2.5 s, so navigating over adb from the Mac cost ~5 s per key press (the reason for the
  on-TV server).
- This adbd never sends CNXN on the connection that waited for the "Allow USB debugging?" prompt; the server
  notices with silent signature-only probes every 5 s.
- The "Allow USB debugging?" prompt did not show in screenshots even with window focus; the key was accepted with
  "Always allow" seconds after the prompt opened.

## Measured server timings

Over HTTP from the Mac, previous build (0.2.0) unless noted.

| What | Time |
|---|---|
| `tv_snapshot` | 70-180 ms on the launcher, 30-110 ms in YouTube and Netflix; with playback 0.25-0.4 s wall |
| Node dump through the service | 12-150 ms on the TV |
| `tv_launch` | 1-3.5 s |
| `tv_open_link` to a YouTube search | ~3.4 s (2.4 s in stage 4); with the still-screen settle see below |
| `tv_home` | 0.8-3.6 s; stage 3b 1.07-1.15 s vs `tv_key HOME` 1.04 s; launcher 0.67-0.72 s in the server |
| `tv_back` | ~0.85 s vs `tv_key BACK` ~0.93 s |
| `tv_key` arrows | 0.5-0.6 s per call with the change summary (settle ~0.37 s); KeyServer starts once in ~1 s, then a key costs milliseconds |
| `tv_key HOME` from an app | 1.4-2 s |
| `tv_screenshot` at 960 px | 1.0-1.2 s (screencap and the 8 MB transfer over adbd ~0.7 s, scaling and JPEG ~0.15 s); 1.2-1.5 s while live video plays; ~0.36 s when blocked |
| `tv_focus` rung (a), launcher and Settings | 0 presses, 0.3-0.44 s in the server, 0.4-1.25 s wall |
| `tv_focus` predicted path, DOWN x2 RIGHT x2 | 1.5 s in the server, 1.9 s wall; stepped 2.3 s / 2.6 s; tab bar RIGHT x2 0.8 s |
| `tv_select` YouTube card (focus, CENTER, CENTER on Open) | ~3 s wall incl. KeyServer start; launcher Settings button 1.6-1.9 s |
| `needs-confirmation` | ~0.13 s, focus unchanged |
| `tv_type` launcher search, set_text "lofi" | 1.1 s wall (0.5 s in the server); Arabic "موسيقى هادئة" 1.6 s with a screenshot |
| `tv_type` IME rung (forced), Arabic | 2.9 s wall incl. screenshot (1.1 s in the server); LatinIME default again afterwards |
| `tv_wait_for playing` after DOWN + CENTER on a result | 0.36 s (1.0 s wall); `paused` 0.42 s |
| `tv_media` pause/play/seek_relative via the session | 0.85-0.87 s each |
| `tv_volume` | up 0.94 s, down 0.68 s, set 1.28 s |
| `dumpsys media_session` over local ADB | ~40 ms |

Still-screen settle (YouTube deep link to the lofi search, judged from frames the TV captured every ~0.5 s):

- Before it: `tv_open_link` settled after 1.1 s and `tv_wait_for settled` at 1.9 s, while the spinner showed until
  2.6 s and results until 3.7 s.
- Warm: spinner until 3.5 s, results at 4.5 s, `tv_open_link` returns settled at 6.6 s (5.6-7.7 s without the
  frame capture); a following `tv_wait_for settled` 2.0-3.4 s (two grabs).
- Cold (YouTube force-stopped): results at 12.4 s, `tv_open_link` returns `settled: false` at 9.5 s (6 s watch
  cap), `tv_wait_for settled` met at 12.8 s.
- A grab costs ~1-1.4 s while YouTube loads (the 8 MB frame through adbd). Launcher: `tv_wait_for settled`
  0.5-0.73 s, no screenshot.
- Known limit: a thumbnail that stalls for over a grab interval on an otherwise drawn page can pass as still.

Possible speed-up, not done: capture and scale in the shell-side helper (as scrcpy does) instead of moving 8 MB
through adbd.

## Screen capture by app

- Netflix: `blocked` (screencap returns no data).
- YouTube: works. A screenshot attached to `tv_launch` of YouTube can be `black`: it settles on YouTube's black splash.
- Xiaomi TV+ live video: sometimes captured (when its channel overlay forces GPU composition), sometimes `black`
  (hardware video overlay).

## Launcher and app quirks

- Pressing a launcher app card (CENTER, ENTER, `input keyevent` or `ACTION_CLICK`) opens its card menu
  (Open / Move / Remove from favorites); `tv_select` presses CENTER again on Open. Not covered by the safety floor:
  "Remove from favorites".
- Launcher search ("Click to type", Google Assistant, `keyboard_input` EditText, `com.google.android.katniss`) is a
  real EditText with set_text. Its rotating hint is its label, so its ref changes every few seconds: type into the
  focused field without a ref. ENTER closed the overlay with no results; the field's editor action works (live task
  T9). Google's results activity opens ~3 s after submit.
- YouTube: opaque tree (screenshot and keys only); its search uses an in-app keyboard with no text field, so
  `tv_type` cannot type there: use `https://www.youtube.com/results?search_query=<q>` via `tv_open_link` (~3.4 s).
  It can open on a "Who's watching?" picker.
- YouTube Music's launcher entry is a trampoline: it runs in `com.google.android.youtube.tv`'s MainActivity.
- YouTube, YouTube Music, Prime Video: screenshot-only. Netflix: fully blind over ADB (empty tree, capture
  blocked). Enabling the server's AccessibilityService changed nothing for them.
- Launcher, Settings, Xiaomi TV+: good trees. Accessibility focus (rung a) works on the launcher and in Settings.
- Settings has no resolution entry; Picture mode was "Movie" (2026-12-07).
- MovieBoxPro: no MediaSession (playback comes from `dumpsys audio`, `source: "audio"`); ignores media keys
  (`tv_media pause` does nothing): use its overlay play button. A keyboard-source DOWN never leaves its search
  field, so KeyServer injects D-pad keys with the D-pad source.
- Gboard keeps the D-pad and CENTER even after `ACTION_FOCUS` moved input focus out of its field: the navigator
  presses BACK first.
- Player overlays hide their controls ~3 s after a key (the reason for `tv_key` `keys`).
