# Input paths: with and without USB debugging

Why the server has two ways to press keys, read playback and so on, and how the code picks one. What each path can
do, tool by tool: [capabilities](../reference/capabilities.md).

## The problem

Without root or a system signature, an Android app cannot inject keys, capture the screen or read other apps'
media sessions. Decision A6 solved this with the TV's own `adbd`: the server connects to `127.0.0.1:5555` with its
own key, which the owner accepts once ("Allow USB debugging?", "Always allow"). That needs Developer options and
network debugging on.

Owner's decision: the server must also work with Developer options off. Without ADB, what remains is what a normal
app with an AccessibilityService can do: global actions (BACK, HOME; the D-pad ones from API 33), node actions
(`ACTION_FOCUS`, `ACTION_CLICK`, `ACTION_SET_TEXT`) and AudioManager (media keys, music stream volume).

## The pattern

1. **One interface per capability** in `core/`: `Keys`, `Media` (playback state and `tv_media`), `Volume`,
   `Screenshots`, `Keyboard` (the server IME).
2. **Two implementations each**: `.Adb` (KeyServer or `input`, `dumpsys`, `media volume`, `screencap`, `ime set`)
   and `.Accessibility` (global actions, node focus/click and AudioManager through `core/InputBackend`, implemented
   by `android/AccessibilityInput`). Screenshots, playback state, seeking and the IME have no accessibility
   implementation: those throw the refusal below.
3. **One resolver**, `core/Backends`, the only place that picks, once per call so a call never mixes paths: ADB
   when the local link is connected, else accessibility, the default. A link that is down is reconnected in the
   background, never waited for.
4. **Tools take the interface** and never check ADB. What a path cannot do is one error,
   `Backends.needsAdb` (`permission-missing`, `details.permission: local_adb`), whose message says what needs USB
   debugging, why, whether anything was sent, and what the user can do given the link's state.
5. **The safety floor runs in the tools** before any send, so it is the same on both paths.

Debug override: `DumpReceiver --es input_backend accessibility|adb|auto` ([debugging](../guides/debugging.md)).

## Rejected: the Android TV Remote Service

Google's TV remote protocol (pairing on port 6467, remote session on 6466, as phone remote apps use) would give
keys without Developer options. Tried and dropped: on the MiTV (Android 10, remote service 7.00), port 6466 closes
on-device peers (`127.0.0.1` or the TV's own address) right after the TLS ClientHello, so an app on the TV cannot
use it. On API 33+ the D-pad global actions cover the same need.
