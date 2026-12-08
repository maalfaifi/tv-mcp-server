# Capabilities by input path

What each tool can do with and without USB debugging, by Android version. The wire contract is
[protocol/README.md](../../protocol/README.md); why there are two paths: [input paths](../architecture/input-paths.md).

The server picks a path per call (`core/Backends`): **ADB** when its local ADB link to `127.0.0.1:5555` is
connected, else **accessibility** (AccessibilityService global actions and node actions, AudioManager). What a path
cannot do answers `permission-missing` with `details.permission: "local_adb"` and says why. The safety floor runs
before either path, so it is the same on both. `tv_info` capabilities and its "Keys now: ..." line say which path
calls take now (while the link is still connecting: accessibility).

Only Android 10 (the MiTV) has been run. The accessibility path is in the working tree, not yet tried on the TV.

## Tools

| Tool / feature | ADB path | No ADB, API 33+ | No ADB, API < 33 (MiTV: 29) |
|---|---|---|---|
| `tv_info`, `tv_guide` | yes | yes | yes |
| `tv_snapshot` (tree) | yes | yes | yes |
| `tv_snapshot` `playback` | `dumpsys media_session`, else `dumpsys audio` players | always `null` | always `null` |
| `screenshot: true` on snapshot and actions | image | no image, `capture.status: unavailable` | same |
| `tv_screenshot` | raw `screencap` | `permission-missing` | same |
| `tv_list_apps`, `tv_launch`, `tv_open_link` | yes | yes | yes |
| Still-screen settle (opaque apps) | yes | no: settles on accessibility events only | same |
| `tv_back`, `tv_home` | global actions | global actions | global actions |
| `tv_key` | every key, `times`, long press | see Keys below | see Keys below |
| `tv_focus` | `ACTION_FOCUS`, then D-pad navigation | `ACTION_FOCUS`, then D-pad global actions | `ACTION_FOCUS` only |
| `tv_select` | focus, then CENTER (`ACTION_CLICK` for elements that cannot take focus) | focus, then `GLOBAL_ACTION_DPAD_CENTER` | `ACTION_CLICK` on the element; `permission-missing` if it takes no click |
| `tv_type` | set_text, else the server IME | set_text only | set_text only |
| `tv_type` `submit` | editor action through the server IME, else ENTER | `permission-missing` (ENTER) | same |
| `tv_media` play/pause/stop/next/previous | session transport controls via KeyServer, else media keys | `AudioManager.dispatchMediaKeyEvent` | same |
| `tv_media` seek | session transport controls | `permission-missing` | same |
| `tv_volume` | `dumpsys audio`, volume keys, `media volume --set` | AudioManager, `STREAM_MUSIC` | same |
| `tv_wait_for` `playing` / `paused` | yes | `action-unsupported` | same |
| `tv_wait_for` other conditions | yes | yes | yes |

## Keys

| Key | ADB path | No ADB, API 33+ | No ADB, API < 33 |
|---|---|---|---|
| BACK, HOME | key | global action | global action |
| UP/DOWN/LEFT/RIGHT | key (D-pad source) | `GLOBAL_ACTION_DPAD_*` (16-19) | `ACTION_FOCUS` on the nearest focusable element that way (FocusFinder-like) |
| CENTER | key (D-pad source) | `GLOBAL_ACTION_DPAD_CENTER` (20) | `ACTION_CLICK` on the input-focused element |
| Media keys | helper key | `AudioManager.dispatchMediaKeyEvent` | same |
| VOLUME_UP/DOWN, MUTE | key | AudioManager, `STREAM_MUSIC` | same |
| Long press, MENU, channels, SEARCH, CAPTIONS, INFO, GUIDE, SETTINGS, DEL, ENTER | key | `permission-missing` | same |

Below API 33, opaque trees, nothing focused or no neighbor in that direction: `permission-missing`. POWER and
SLEEP are refused on every path (safety floor).

## Android versions

| Version | What changes |
|---|---|
| 8.x (API 26-27) | minSdk 26. Pane titles and headings missing (API 28 calls are guarded) |
| 9+ (API 28) | The server IME switches itself away when a field starts input and no `tv_type` is typing through it (works without ADB) |
| 11+ (API 30) | `QUERY_ALL_PACKAGES` keeps app lists, launches and snapshot labels working (sideloaded, so no Play policy applies) |
| 13+ (API 33) | D-pad global actions: real D-pad navigation without ADB |
| 14+ (API 34) | `foregroundServiceType="connectedDevice"` with `FOREGROUND_SERVICE_CONNECTED_DEVICE` and `CHANGE_NETWORK_STATE`. targetSdk 34 |
