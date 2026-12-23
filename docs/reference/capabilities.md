# Capabilities by input path

Per tool: what works with/without USB debugging, by Android version. Wire contract:
[protocol/README.md](../../protocol/README.md). Why two paths: [input paths](../architecture/input-paths.md).

Server picks one path per call: **ADB** when its link to the TV's `adbd` is connected, else **accessibility**. Exception:
screenshots (API 30+) and the keyboard (API 33+) take the accessibility way even with the link up. Unsupported on a path:
`permission-missing`, `details.permission: "local_adb"`, with reason. Safety floor runs before either path: same on
both. `tv_info` capabilities + "Keys now: ..." line show current path (link still connecting: accessibility).

Run on real TVs: Android 10 (Xiaomi MiTV) with ADB; Android 12 (TCL) with and without. No 13+ TV: its column is unit
tested only.

## Tools

| Tool / feature | ADB path | No ADB, API 33+ | No ADB, API < 33 (MiTV: 29) |
|---|---|---|---|
| `tv_info`, `tv_guide` | yes | yes | yes |
| `tv_snapshot` (tree) | yes | yes | yes |
| `tv_snapshot` `playback` | `dumpsys media_session`, else `dumpsys audio` players | `playing` while some app plays audio (app unknown), else `null` | same |
| `screenshot: true` on snapshot and actions | image | image | API 30+: image. Below: no image, `capture.status: unavailable` |
| `tv_screenshot` | API 30+: accessibility `takeScreenshot`. Below, or service off: raw `screencap` | `takeScreenshot` | API 30+: `takeScreenshot`. Below: `permission-missing` |
| `tv_list_apps`, `tv_launch`, `tv_open_link` | yes | yes | yes |
| Still-screen settle (opaque apps) | yes | yes | API 30+: yes. Below: settles on accessibility events only |
| `tv_back`, `tv_home` | global actions | global actions | global actions |
| `tv_key` | every key, `times`, long press | see Keys below | see Keys below |
| `tv_focus` | `ACTION_FOCUS`, then D-pad navigation | `ACTION_FOCUS`, then D-pad global actions | `ACTION_FOCUS` only |
| `tv_select` | focus, then CENTER (`ACTION_CLICK` if element can't take focus) | focus, then `GLOBAL_ACTION_DPAD_CENTER` | focus, then `ACTION_CLICK` (click alone if element takes no focus or app ignores it); `permission-missing` if no click |
| `tv_type` | set_text, else accessibility input method (API 33+), else server IME | set_text, else accessibility input method | set_text only |
| `tv_type` `submit` | editor action via that keyboard, else field's enter action (API 30+), else ENTER | editor action, else field's enter action | API 30+: field's enter action where it offers one. Else `permission-missing` |
| `tv_media` play/pause/toggle/stop/next/previous/fast_forward/rewind | session transport controls via KeyServer, else media keys | `AudioManager.dispatchMediaKeyEvent` | same |
| `tv_media` seek | session transport controls | `permission-missing` | same |
| `tv_volume` | `dumpsys audio`, volume keys, `media volume --set` | AudioManager, `STREAM_MUSIC`; fixed-volume output (HDMI ARC) may not follow | same |
| `tv_wait_for` `playing` | yes | yes, any app's audio | same |
| `tv_wait_for` `paused` | yes | `action-unsupported` | same |
| `tv_wait_for` other conditions | yes | yes | yes |

## Keys

| Key | ADB path | No ADB, API 33+ | No ADB, API < 33 |
|---|---|---|---|
| BACK, HOME | key | global action | global action |
| UP/DOWN/LEFT/RIGHT | key (D-pad source) | `GLOBAL_ACTION_DPAD_*` (16-19) | `ACTION_FOCUS` on nearest focusable element that way (FocusFinder-like) |
| CENTER | key (D-pad source) | `GLOBAL_ACTION_DPAD_CENTER` (20) | `ACTION_CLICK` on input-focused element |
| Media keys | helper key | `AudioManager.dispatchMediaKeyEvent` | same |
| VOLUME_UP/DOWN, MUTE | key | AudioManager, `STREAM_MUSIC` | same |
| Long press, MENU, channels, SEARCH, CAPTIONS, INFO, GUIDE, SETTINGS, DEL, ENTER | key | `permission-missing` | same |

Below API 33, opaque trees, nothing focused, or no neighbor that direction: `permission-missing`. POWER, SLEEP
refused on every path (safety floor).

## Android versions

| Version | What changes |
|---|---|
| 8.x (API 26-27) | minSdk 26. Pane titles, headings missing (API 28 calls guarded) |
| 9+ (API 28) | Server IME switches itself away when a field starts input and no `tv_type` is typing through it (works without ADB) |
| 11+ (API 30) | Submit without ADB (`ACTION_IME_ENTER` on the focused field). Screenshots without ADB (`takeScreenshot`; at most one per 1 s on 11, per 333 ms from 12: server waits its turn). Secure windows come out `black`. `QUERY_ALL_PACKAGES` keeps app lists, launches, snapshot labels working (sideloaded: no Play policy) |
| 13+ (API 33) | D-pad global actions: real D-pad navigation without ADB. Accessibility input method: typing and submit in any field, user's keyboard untouched. |
| 14+ (API 34) | `foregroundServiceType="connectedDevice"` with `FOREGROUND_SERVICE_CONNECTED_DEVICE` and `CHANGE_NETWORK_STATE`. targetSdk 34 |
