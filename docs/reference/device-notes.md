# Device notes

Quirks and measurements of the TVs the server has run on, and what they mean for its design. Contract tools as `tv_*`.

| TV | System | Launcher |
|---|---|---|
| Xiaomi MiTV (`MiTV-MOOQ0`) | Android 10 / API 29, 1920x1080 | classic "Android TV Home", `com.google.android.tvlauncher` |
| TCL Smart TV | Android 12 / API 31, 1920x1080 | Google TV |

## Launcher and app quirks

- Pressing launcher app card (CENTER, ENTER, `input keyevent` or `ACTION_CLICK`) opens its card menu (Open / Move /
  Remove from favorites); `tv_select` presses CENTER again on Open. Not covered by safety floor: "Remove from
  favorites".
- Launcher search ("Click to type", Google Assistant, `keyboard_input` EditText, `com.google.android.katniss`): real
  EditText with set_text. Rotating hint is its label, so ref changes every few seconds: type into focused field
  without a ref. ENTER closes overlay with no results; field's editor action works. Google's results activity opens
  ~3 s after submit.
- YouTube: opaque tree (screenshot + keys only); no text field at all, so nothing can be typed or submitted there: use
  `https://www.youtube.com/results?search_query=<q>` via `tv_open_link`. Can open on "Who's watching?" picker.
  `&t=120s` on a video link lands at 120 s. Media keys fast forward / rewind are no seek: they open its scrubber and
  leave the video paused; `play` resumes.
- YouTube Music launcher entry is a trampoline: runs in `com.google.android.youtube.tv`'s MainActivity.
- YouTube, YouTube Music, Prime Video: screenshot-only. Netflix: fully blind (empty tree, capture blocked or black).
- Launcher, Settings, Xiaomi TV+: good trees. `ACTION_FOCUS` works on launcher and in Settings.
- Settings: `ACTION_CLICK` on a row without focus is accepted and does nothing, also right after focus while its page
  still loads.
- MovieBoxPro: no MediaSession (playback from `dumpsys audio`, `source: "audio"`); ignores media keys
  (`tv_media pause` does nothing): use its overlay play button. Keyboard-source DOWN never leaves its search field, so
  KeyServer injects D-pad keys with D-pad source.
- Gboard keeps D-pad and CENTER even after `ACTION_FOCUS` moved input focus out of its field: navigator presses BACK
  first.
- Player overlays hide controls ~3 s after a key (reason for `tv_key` `keys`).

## Screen capture by app

| App | MiTV (`screencap`) | TCL (`takeScreenshot`) |
|---|---|---|
| Netflix | `blocked` (no data) | `black` |
| YouTube | works; can be `black` right after `tv_launch` (black splash) | works; videos sit in a hardware overlay: black except captions and controls |
| Xiaomi TV+ live video | sometimes captured (channel overlay forces GPU composition), else `black` | not checked |

## Xiaomi MiTV

### System

- Screensaver: full-screen system window `com.mitv.dream`; HOME wakes it. System dialogs ("Allow USB debugging?") open
  *under* a running screensaver: wake TV to see them.
- Asleep TV: `adb connect` says "No route to host"; wake, retry.
- Play Protect blocks APKs with low targetSdk: build targetSdk 34.
- `am force-stop` on the server app turns its accessibility service off: enable it again.

### ADB and shell

- `screencap` prints debug lines before output, PNG and raw alike (`core/legacy/Screencap` skips them).
- `screencap -p` ~2.1 s (PNG encoding); raw `screencap` ~0.3 s (8.3 MB RGBA, 16-byte header
  width/height/format/dataspace): server uses raw.
- `input keyevent` ~0.76 s per call whatever number of keys (app_process start): reason for KeyServer.
- `uiautomator dump` ~2-2.5 s: navigating over adb from a computer costs ~5 s per key press (reason for on-TV server).
- This adbd never sends CNXN on the connection that waited for "Allow USB debugging?" prompt; server notices with
  silent signature-only probes every 5 s.
- "Allow USB debugging?" prompt doesn't show in screenshots even with window focus.

### Timings

Over HTTP from a computer, USB debugging on, build 0.2.0.

| What | Time |
|---|---|
| `tv_snapshot` | 70-180 ms on launcher, 30-110 ms in YouTube and Netflix; with playback 0.25-0.4 s wall |
| `tv_launch` | 1-3.5 s |
| `tv_open_link` to YouTube search, warm | results drawn at 4.5 s, returns settled at 5.6-7.7 s |
| Same, YouTube force-stopped | results at 12.4 s; returns `settled: false` at 9.5 s (6 s watch cap), then `tv_wait_for settled` met at 12.8 s |
| `tv_home`, `tv_back` | 0.8-3.6 s, ~0.85 s |
| `tv_key` arrows | 0.5-0.6 s with change summary (settle ~0.37 s); KeyServer starts once in ~1 s, then a key costs milliseconds |
| `tv_screenshot` at 960 px | 1.0-1.2 s (screencap + 8 MB over adbd ~0.7 s, scaling + JPEG ~0.15 s); ~0.36 s when blocked |
| `tv_focus` by `ACTION_FOCUS` | 0.3-0.44 s in server, 0.4-1.25 s wall |
| `tv_focus` predicted path, DOWN x2 RIGHT x2 | 1.9 s wall; stepped 2.6 s |
| `tv_select` YouTube card (focus, CENTER, CENTER on Open) | ~3 s wall incl. KeyServer start |
| `needs-confirmation` | ~0.13 s, focus unchanged |
| `tv_type` launcher search | set_text 1.1 s, server IME 2.9 s incl. screenshot |
| `tv_media` via session | 0.85-0.87 s |
| `tv_volume` | 0.7-1.3 s |
| `dumpsys media_session` over local ADB | ~40 ms |

## TCL Smart TV

- After an app update TCL blocks the accessibility service (`[TclAppBoot]:forbid bind service`) until the app is opened
  by hand; then switch its accessibility off and on. After a TV restart the server does not start either, likely the same
  block: same fix.
- BeyondTV2 (Android 11): that block is TCL's own app op, `APP_AUTO_START: ignore` (log:
  `callee_does't_have_OP_AUTO_START_permission`). After `appops set app.androidtv.mcpserver APP_AUTO_START allow` over
  adb, accessibility came up by itself after a restart. TCL's guard then killed the app once (`am_kill`,
  `tguard-kill`) and Android brought back only the accessibility service: it starts the server when it connects.
- BeyondTV2, server started in the background (after an update): TCL blocks `startForeground` (log:
  `block startForeground for app.androidtv.mcpserver`). The server runs, but not in the foreground; each start tries again.
- Google TV's search (`GLOBAL_SEARCH`) does not open.

### Screenshots

Measured 2026-12-22, contract 0.4.0 build.

| What | Accessibility (`takeScreenshot`) | ADB (`screencap`) |
|---|---|---|
| `tv_screenshot` at 960 px, YouTube, 8 in a row, before halving | 0.28-0.61 s, median 0.33 s | 0.59-0.79 s, median 0.69 s |
| `tv_open_link` to YouTube search, warm, 3 different searches each | settled at 3.1-5.9 s | 4.1-4.2 s; one stopped at 0.8 s on the spinner |

- Hence accessibility is preferred for screenshots even with ADB connected.
- Frames are halved on the GPU before the copy: 960 px median 0.29 → 0.23 s, 640 px 0.23 → 0.17 s; text equally readable.
- The system keeps the `takeScreenshot` callback after answering: one that still holds its 8 MB frame runs the app out
  of memory after ~25 screenshots, so the callback lets go of it (80 in a row work).

### Typing and reading

- Typing and submit through accessibility, Play Store search (set_text + field's enter action): 1.9-3.1 s, Arabic and
  English. ADB, same field: server IME's editor action 2.6 s, enter action 3.4 s, ENTER key 2.8 s; no clear winner.
- Row that scrolls under a fixed focus by giving its cards new titles (test app): read titles stay old until Android's
  node cache is cleared. Clearing makes one read 85 ms instead of 8 ms, so only when needed.
- 0.2 s after a key the launcher itself is slow to answer: median ~0.5 s, up to 1.1 s.

### Settling

- Playback from audio alone, YouTube video, against `dumpsys`: play and pause seen in 0.5 s each, toggle right both ways.
- YouTube's results page plays a preview with sound by itself, so without ADB "some app plays audio" says nothing about
  a video on screen. With ADB the last page's session can still say "playing". Hence the pixels are always watched, 6 s at
  most; with a 4 s limit all results pages came back `settled: false`.
- YouTube can stay black for 4.2 s before its "Who's watching?" picker: hence 5 s on a blank screen while nothing plays.
  Cost: always-black apps (Netflix) settle 5.9-6.2 s after the tree.
- Known limit: a thumbnail stalled over a grab interval on an otherwise drawn page can pass as still.

| Case | USB debugging on | Off |
|---|---|---|
| YouTube results from home | 3.7 s | 5.8 s; one not settled at 7.0 s, page drawn |
| Results from a playing video | 3.5-3.9 s | 3.7 s |
| Open a video | 4.4-7.7 s | 4.0-4.2 s |
| `tv_wait_for settled` during a video | 3.4-6.7 s | 3.4 s; one timeout after 6.7 s |
| Launch YouTube, already running | 4.5 s, on a video | not settled at 7.6 s, on a video |
| Launch YouTube, force-stopped | 7.0-7.6 s, page drawn | not measured |
| Netflix launch (captures always black) | 6.9 s running, 8.4 s force-stopped | not measured |
| Settings / HOME | 2.5 / 1.4 s | 1.7 / 1.2 s |

- Rejected speed-ups: watching pixels while the tree settles gains nothing on results (drawn at 1.5-2.4 s, after the tree
  is quiet) and 0.5-0.9 s on a warm launch, where splashes and pickers show; closer grabs ~0.1-0.2 s; recognising a video
  by its motion cannot work on black captures.
