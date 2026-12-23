# Input paths: with and without USB debugging

Why two paths, and how code picks. Accessibility path = accessibility service + AudioManager, the default. ADB path = the server's own
link to the TV's `adbd`, for owners who turn on USB debugging. Per tool: [capabilities](../reference/capabilities.md).

## The problem

Without root or system signature, Android apps can't inject keys or read other apps' media sessions, nor capture the
screen before Android 11.

- **ADB**: server connects to TV's own `adbd` (`127.0.0.1:5555`) with own key, owner accepts once. Needs Developer options
  + USB debugging ([setup](../getting-started/tv-setup.md#3-optional-usb-debugging)).
- **Accessibility**: works with Developer options off. It has: global actions (BACK, HOME; D-pad from API 33), node actions (`ACTION_FOCUS`, `ACTION_CLICK`, `ACTION_SET_TEXT`), AudioManager (media keys, music
  volume, whether audio plays), a field's enter action and screenshots (API 30+), an accessibility input method (API 33+).

## The pattern

1. **One interface**, `core/Platform`: capabilities (`Keys`, `Media` = playback state + `tv_media`, `Volume`,
   `Screenshots`, `Keyboard` = typing into fields that refuse set_text), what works now, and the wording of errors.
2. **`StandardPlatform`** (`core/`): accessibility + AudioManager, through `core/InputBackend` (implemented by
   `android/AccessibilityInput`). Playback is only "something plays audio"; no seeking, no `Keyboard` below API 33, no
   screenshots below API 30: they refuse (5).
3. **`LegacyPlatform`** (`core/legacy/`): wraps the standard one, overrides what ADB does better (KeyServer or `input`,
   `dumpsys`, `media volume`, `screencap`, `ime set`). Picks per capability request; a tool takes a capability once per
   call, so a call never mixes. Link connected → ADB, else the standard platform. Dropped link reconnects in background,
   never waited for. Exception: screenshots use the standard way wherever it works (API 30+), link or not: faster and
   one path to maintain; ADB only steps in when Android fails to take one ([timings](../reference/device-notes.md#screenshots)).
   Same for the standard keyboard (API 33+): it never switches the user's keyboard.
4. **One chooser**, `android/PlatformFactory`. Legacy around standard on **every** Android version.
5. **Tools never know the path.** Impossible = one error from the platform: what, why, whether anything was sent, what the
   user can do. Legacy words it as missing USB debugging (`permission-missing`, `details.permission: local_adb`), standard
   as `action-unsupported`.
6. **Safety floor runs in tools**, before any send: same on both paths.

ADB code lives only in `core/legacy/`, `android/legacy/`, `shell/legacy/`. `ArchitectureTest` fails on ADB elsewhere, or on
the Android version read outside `android/` and the standard platform. Allowed: `PlatformFactory`, and the wire
capability `local_adb`.

Force a path: `DumpReceiver --es input_backend accessibility|adb|auto` ([debugging](../guides/debugging.md)).

## Rejected: the Android TV Remote Service

Google's remote protocol v2 (phone remotes; pairing port 6467, session 6466) would give keys without Developer options.
Works only from another device: 6466 closes on-device peers right after TLS ClientHello, before any certificate check, so
pairing doesn't help. 6467 accepts them: a self-pairing could look fine, yet never press a key.

| Seen on | Connection from | Addresses closed |
|---|---|---|
| Skyworth SWTV, Android 9, service 7.00 | installed app | `127.0.0.1`, `::1`, Wi-Fi IPv4, every own IPv6 |
| Xiaomi MiTV, Android 10, service 7.00 | adb shell, `adb forward` | `127.0.0.1`, Wi-Fi IPv4 |
| Google TV emulator, Android 16, service 6.6 ([beam-tv](https://github.com/eyadsibai/beam-tv/pull/74)) | `adb forward` | loopback |

From a computer on the same LAN: 6466 answers `certificate_unknown` when unpaired, takes keys when paired. API 33+
doesn't need it: D-pad global actions.
