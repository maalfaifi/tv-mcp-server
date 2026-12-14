# Input paths: with and without USB debugging

Why two ways to press keys, read playback etc., and how code picks. Per tool: [capabilities](../reference/capabilities.md).

## The problem

Without root or system signature, Android apps can't inject keys, capture screen, or read other apps' media sessions.

- **ADB**: server connects to TV's own `adbd` (`127.0.0.1:5555`) with own key, owner accepts once ("Allow USB debugging?",
  "Always allow"). Needs Developer options + network debugging.
- **Accessibility**: must also work with Developer options off (owner's decision). Left then: global actions (BACK, HOME;
  D-pad from API 33), node actions (`ACTION_FOCUS`, `ACTION_CLICK`, `ACTION_SET_TEXT`), AudioManager (media keys, music
  volume).

## The pattern

1. **One interface per capability** in `core/`: `Keys`, `Media` (playback state + `tv_media`), `Volume`, `Screenshots`,
   `Keyboard` (server IME).
2. **Two implementations**: `.Adb` (KeyServer or `input`, `dumpsys`, `media volume`, `screencap`, `ime set`),
   `.Accessibility` (through `core/InputBackend`, implemented by `android/AccessibilityInput`). No accessibility version of
   screenshots, playback state, seeking, IME: they refuse (4).
3. **One resolver**, `core/Backends`: picks once per call, never mixes. Link connected → ADB, else accessibility (default).
   Dropped link reconnects in background, never waited for.
4. **Tools never check ADB.** Impossible on a path = one error, `Backends.needsAdb` (`permission-missing`,
   `details.permission: local_adb`): what needs USB debugging, why, whether anything was sent, what user can do.
5. **Safety floor runs in tools**, before any send: same on both paths.

Force a path: `DumpReceiver --es input_backend accessibility|adb|auto` ([debugging](../guides/debugging.md)).

## Rejected: the Android TV Remote Service

Google's remote protocol (phone remotes; pairing port 6467, session 6466) would give keys without Developer options.
Tried, dropped: on MiTV (Android 10, service 7.00) port 6466 closes on-device peers (`127.0.0.1` or TV's own address) right
after TLS ClientHello. API 33+ doesn't need it: D-pad global actions.
