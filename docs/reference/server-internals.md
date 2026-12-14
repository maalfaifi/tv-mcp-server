# Server internals

How the Android TV MCP server (`app.androidtv.mcpserver`) implements the contract, area by area. The contract
itself is [protocol/README.md](../../protocol/README.md); code layout is in the
[server README](../../apps/androidtv-mcp-server/README.md#layout); measured timings in
[device notes](device-notes.md).

## Areas

| Area | Implementation |
|---|---|
| Transport | v0.1 minimum of protocol/README.md section 3 (POST JSON-RPC with plain JSON replies, notifications 202, GET/DELETE 405, Origin 403, `/.well-known/*` 404, bearer auth 401, `MCP-Protocol-Version` 400, bodies over 1 MiB 413) |
| MCP methods | `initialize` (2025-06-18, falls back to 2025-03-26), `notifications/*`, `ping`, `tools/list` (exactly `protocol/bundle.py` output, 16 tools, all implemented), `tools/call`. `notifications/cancelled` stops `tv_wait_for` and actions that have not yet touched the TV (`core/Cancellation`) |
| AccessibilityService | `TvAccessibilityService`: all interactive windows (app, IME, system dialogs; the server's own excluded), view ids, not-important views, all event types; no key filtering. Window-state events of real activities give the epoch (no key injection, no shell). Without the service the server keeps running; tree/action tools return `permission-missing` (`details.permission: accessibility`) |
| Snapshot pipeline | In core (Mac-tested): elements, labels (unlabeled elements under a quarter of the screen get `label_hint`, their view id in words, which counts as a label in perception and for the floor; the rendering adds a position hint), roles, rows (collection/scrollable parent, else y-band; Leanback row titles), texts, focus, masked text fields, perception, priority order and caps, refs/epochs (`RefRegistry`), nonce-wrapped text, `ChangeSummary` |
| Simple tools | `tv_guide`; `tv_info` (accessibility reported live, current epoch and app; `ime` and `media_session` true when the build has them and the local ADB link is up); `tv_list_apps` (LEANBACK_LAUNCHER + LAUNCHER, system apps included; works without accessibility); `tv_launch` (package or exact label); `tv_open_link` (VIEW intent; only `https`, `http`, `vnd.youtube`, `youtube`, `nflx`, `market` and `settings` links, others such as `intent:`, `content:`, `file:` get `bad-args`; settings/purchase/subscription/sign-in/account-switch links return `needs-confirmation`, bound to the handling app); `tv_back`/`tv_home` (accessibility global actions) |
| `tv_key` | Contract keys to Android keycodes (no POWER/SLEEP). ADB path: keys go to `KeyServer` (`shell/`), a helper the server starts once from its own APK with `app_process` in the shell user's context and feeds one line per key (arrows and CENTER with input source D-pad like a remote's, other keys keyboard); if it cannot start, `input keyevent` (one command per call, `times` batched, `--longpress`). Settle: arrows 120 ms quiet (max 0.8 s), HOME until the launcher, others 300 ms (max 3 s). `committed` says whether a key may have been sent. CENTER is one press per call (`times` 1) and passes the safety floor's check on the focused element (`needs-confirmation`, nothing pressed). `keys` (contract 0.2.0): up to 10 keys in one call for transient overlays, one helper command per key with 100 ms quiet (max 300 ms) between them, the last key's usual settle, one change summary (`Pressed DOWN, RIGHT x2, CENTER`); a CENTER only last, classified on a fresh look right before it (a refusal stops there: `needs-confirmation` with `committed: true` and the change of the earlier keys) |
| Screenshots | `tv_screenshot`, and `screenshot: true` on `tv_snapshot` and the action tools: raw `exec:screencap` (debug-line prefix skipped; `screencap -p` as fallback), `blocked` when there is no image data, `black` when 98% of a 64x36 grid is near-black (no image sent), else box-scaled to `max_side` (default 960) and JPEG 70 (or PNG), sent as an MCP image block; the status becomes the epoch's `perception.capture` |
| `tv_focus` | `core/Navigator` ladder: first, with keys, BACK when an on-screen keyboard is open (`change.action` says so, `focus-failed` if it stays open); already focused; (a) `ACTION_FOCUS` (input focus; the server never uses accessibility focus) (settle 40/150 ms, one look; it counts only when the node has input focus in the window that has input focus); a DOWN to wake focus if none; (b) predicted path, up to 2 legs from row/column positions (a leg that changes nothing drops to (c)); (c) stepped, one key at a time, row first (a target straight below/above or beside is approached only vertically/horizontally, so a wide search field never goes LEFT into a side bar toward a suggestion), relocating the target by label, loop guard, at most 25 presses. Failures are `focus-failed` naming refs only, with `details.presses`; the rung used is in `change.action` |
| `tv_select` | Safety floor first (before any side effect), then `tv_focus`'s ladder, then a fresh look (input focus must still be on the target, in the input-focused window; else `focus-failed` and no CENTER: a player's overlay may have hidden), then CENTER (`ACTION_CLICK` only for elements that cannot take focus, or without D-pad keys; `FocusTools.CLICK_PACKAGES` is the per-app quirk list, empty). When the launcher's card menu appears with Open focused, `tv_select` presses CENTER once more and says so in `change.action`; `tv_key` stays raw |
| Safety floor | `core/SafetyFloor` per protocol/README.md section 9: purchase, subscription, sign_in_out, account_switch, settings; English whole words, Arabic word starts with prefixes (و ف ب ل ك ال ...) and suffixes after normalization (tashkeel, tatweel, hamza carriers أ إ آ to ا, ئ to ي, ؤ to و (a bare ء stays, so شراء never prefixes شراب), ى/ي, ة/ه, Arabic-Indic digits); a phrase's later Arabic words may drop their ال (تسجيل دخول); beyond the spec's table also install/تثبيت, استأجر/تأجير, plans, try (it) free, log off, sign off, سجّل الدخول/الخروج, and خروج only as a whole label (so an app's own "خروج" exit button asks too, "خروج من التطبيق" does not); prices; context from row title, system dialogs, window titles and profile pickers. In Settings packages: toggles, sliders, checkables and rows containing a switch (`Item.control`, e.g. System sounds) are `settings`; destructive words anywhere; other categories only when the label starts with them, so menu entries that only open sub-pages (Accounts & Sign In) pass; OK/Yes/Continue read the page. Allow on permission prompts and the USB-debugging prompt is `settings`; a bare Continue/OK/متابعة outside Settings asks only when the page shows a price, plan, trial or sign-in; split 4-6 box PIN fields are sensitive. Opaque and blind trees are never classified. `core/Confirmations`: one store for select, CENTER, type submit and links; 120 s; a confirmed retry must match epoch, ref, label and package (else `target-stale`), one press per confirmation; a CENTER confirmation covers one press kind (short or long). `SafetyFloor.typingBlocked` is the `policy-blocked` hook for `tv_type` |
| Own screen | protocol/README.md section 9.1. `MainActivity` is `FLAG_SECURE` and flags itself in front from `onResume` to `onPause` (same process); `Device.ownScreen()` reads it. `TvState.action` refuses every action whose `Run` is not marked `allowOnOwnScreen()` (back, home, launch, open_link, volume, media, `tv_key` with only `OwnScreen.KEYS`) before its before-snapshot; the snapshot lists no windows; `TvState.shoot` and `tv_screenshot` capture nothing (`core/OwnScreen`) |
| `tv_type` | `core/TypeTool` ladder: (a) `set_text` = accessibility `ACTION_SET_TEXT` when the field advertises it (append = current value + text), kept when the value changed; (b) `ime` = the server IME (`android/TvmcpIme`, no visible keys) commits the text (replace selects all first) for fields that refuse set_text. No `input text` rung (the contract's `field.method` has no value for it; it cannot type Arabic). Password/PIN fields (also found by hint/view id in English and Arabic, and 4-6 digit number fields): `policy-blocked` before anything happens. `submit`: safety floor (`classifySubmit`, confirmation bound to the exact text) first, then the field's editor action through the IME (both rungs), else ENTER on the focused target. Typed text never goes over ADB, into logs or `change.action` |
| Playback | `core/MediaDump` parses `dumpsys media_session` (owner declined the notification listener) over the local ADB link: picked session, state, title/subtitle (MediaDescription split from the right), position extrapolated with `elapsedRealtime`, actions; `duration_ms` is always null (the dump has none). `core/PlaybackSource` caches a reading 1 s for snapshots; media actions and playback waits read afresh; the navigator's intermediate looks skip it. `ChangeSummary.playback_changed` compares state/package/title/subtitle. Titles render only inside the wrapper. No session playing: the foreground app's (never the launcher's) media players from `dumpsys audio`'s player list (`AudioDump.playerState`, by uid from PackageManager; started is playing, paused is paused; SoundPool and UI-sound usages ignored), `source: "audio"`, no title/position/actions |
| `tv_media` | With a session: transport controls through the KeyServer helper (`media <pkg> <cmd> <ms>`: a `MediaController` built in the shell user's context, like the `media` command), `via: session`, seeking included; without a session or helper: media keys, `via: key`; seek without a seeking session → `action-unsupported`. Polls playback up to 1.5 s until play/pause/stop shows |
| `tv_volume` | `core/AudioDump` parses the music stream from `dumpsys audio` (level scaled 0-100, muted, fixed-volume outputs). up/down/mute/unmute are volume keys through the helper (the TV shows its bar; mute/unmute only press when the state needs it); set is `media volume --stream 3 --set` |
| `tv_wait_for` | All conditions; `playing`/`paused` from fresh playback readings. `settled`: no accessibility events for 500 ms; when the tree is opaque or none, the local ADB link is up and no session with transport actions plays, also a still screen (below), else `timeout` |
| Still screen | `core/ScreenStill` over `ScreenCapture.signature()` (raw screencap reduced to a 64x36 mean-luma grid, no encoding). Settled when two grabs match over 600 ms (2.5 s on a sparse screen: loading pages are a spinner or splash on blank), or a small region (<= 20% of the cells) loops for 3 s on a page with content (a live preview on the focused card). Used by `tv_wait_for settled` and, for up to 6 s after the tree settled, by `tv_launch`/`tv_open_link` (`settled: false` if it never stops). Tree screens (launcher, Settings) take no screenshot. Needs the link connected (`tv_info` connects it) |
| mDNS | `android/Discovery`: NsdManager registers `_tvmcp._tcp` on 8765 with instance = device name and TXT `cv`, `name`, `model`, `id`, `path=/mcp`, `auth=bearer`; retries failed registrations with backoff and re-registers on a network change (`core/MdnsKeeper`) |
| Not built | Events (protocol/README.md section 11) |

## Local ADB link

`core/adb/`: ADB wire protocol (CNXN/AUTH/OPEN/OKAY/WRTE/CLSE, checksums, max payload), AUTH with the server's own
2048-bit RSA key (mincrypt public-key format, SHA-1 DigestInfo signature), many concurrent streams on one connection
with flow control and timeouts. The key pair is generated on the first connect and kept in private storage
(`files/adb/`, never logged); deleting the app's data makes a new key (and a new prompt).

`LocalAdbLink` connects lazily to `127.0.0.1:5555` (started by `tv_info`, `tv_key`, screenshots); states
`connected` / `connecting` / `waiting-for-user` / `unauthorized` / `unavailable`. The first connect makes the TV show
"Allow USB debugging?" with the key's fingerprint; until it is accepted `tv_info` reports
`local_adb: waiting-for-user`. The server keeps that one connection waiting and never re-sends AUTH while the prompt
is up; after a refused or dismissed prompt it waits 60 s, and a later `tv_info` shows the prompt once more. Because
the MiTV's adbd never answers the waiting connection after "Allow", every `tv_info` while waiting (at most every
5 s) also tries a silent probe that only signs the token and never sends the public key, so it cannot show a second
prompt. Later reconnects with the same key are silent. Network debugging must stay on.

## Allow full access

**Allow full access**, a button on the server's screen, shown while the local ADB link is not connected. After a
confirmation (Continue / Cancel, on a page of its own) the server sets up the link itself with its AccessibilityService: `core/FullAccessSetup` (step machine),
`core/FullAccessLabels` (matching), `core/FullAccessDevice` (find/click/scroll/open, implemented by
`android/AndroidFullAccessDevice`), run by `android/FullAccessRunner` on its own thread with a screen wake lock
(the prompt opens under the screensaver). Only that button starts it: it is not an MCP tool, and MCP or the relay
cannot reach it. The safety floor guards agent actions and is not involved.

1. **Developer options**, skipped when `Settings.Global.DEVELOPMENT_SETTINGS_ENABLED` is 1: opens
   `ACTION_DEVICE_INFO_SETTINGS` (else Settings → Device Preferences → About), finds the **Build** row and presses it
   (`ACTION_CLICK` on the row) up to 7 times, 300 ms apart, stopping as soon as the setting flips. Arabic TvSettings
   labels Version and Build both "الإصدار": the row that shows `Build.DISPLAY` wins, else the last match.
2. **USB debugging**, skipped when `Settings.Global.ADB_ENABLED` is 1: opens
   `ACTION_APPLICATION_DEVELOPMENT_SETTINGS` (else Settings → Device Preferences → Developer options), presses
   **USB debugging** (never when its switch shows on), then **OK** in the Settings window titled "Allow USB
   debugging?" (TvSettings' leanback `AdbDialog`).
3. **Prompt**: `LocalAdbLink.retryNow()` connects (skipping a back-off). When the link waits for the user, the
   prompt window is the one with the "Always allow" box (`android:id/alwaysUse`) or the title and a fingerprint.
   **Fingerprint rule**: the prompt is touched only when its text holds exactly one fingerprint and it equals the
   server's (`AdbKeys.fingerprint`: MD5 of the mincrypt public key, i.e. of the base64-decoded first field of the
   adbkey.pub line, as 16 colon-separated uppercase hex pairs, as AOSP `UsbDebuggingManager.getFingerprints`
   computes it). Then it ticks "Always allow" (only when unticked, verified ticked and the fingerprint read again
   in the same window) and presses **Allow** (`android:id/button1` or its label). Anything else (another key,
   none readable, no box) leaves the prompt to the user, says so in a toast and on the screen.
4. Waits for `connected` (the silent probes), then returns to the server's screen with the result, or with the
   step that failed and what to do by hand.

Matching: view ids first, then whole labels in English and Arabic from AOSP android10-release (TvSettings,
SettingsLib, SystemUI, framework), compared as the safety floor's normalized words (bidi marks, case, tashkeel,
hamza forms ignored). Rows not on screen: `ACTION_SCROLL_FORWARD` on the focused list, up to 10 times. Timeouts:
8 s per page or row, 5 s for the dialog and each switch, 30 s for the prompt and link, 60 s overall. It stops on a
PIN/password field, on a window of another app, on Cancel (the screen's **Cancel setup**, or BACK there), and
always ends on the server's screen except when it leaves the prompt up.

Not covered: TVs where USB debugging alone does not open TCP 5555 (network debugging off, or Android 11+
"Wireless debugging" with pairing). After 12 s with nothing listening the setup says so.

## Server keyboard (IME)

`app.androidtv.mcpserver/.android.TvmcpIme`. The server enables it the first time `tv_type` needs it
(`ime enable`), makes it the default only while it types (`ime set`, ids single-quoted), and always switches back in
a `finally` (checked; a failed switch-back makes `tv_type` return an error saying so). While it is the default, the
previous id is kept in `files/ime_previous`; a server that starts with that file present (a crash mid-typing)
reconnects its local ADB link and switches back, and `tv_info` does the same when no action is running. If the saved
keyboard no longer exists, recovery picks the best enabled one (system keyboards first, then others, keyless
helpers last; never ours).

Before committing, the IME checks the editor it is attached to: never a password/PIN input type, never another
package than the target field's window, and the field with input focus must be the target (else nothing is typed).
Edits that miss their deadline are dropped (`core/Handoff`), so no text arrives after a timeout. On API 28+ the IME
also switches itself away when a field starts input and no `tv_type` is typing through it, which works without the
ADB link.

## Token

Created on first start: 32 bytes from `SecureRandom`, base64url without padding (43 chars), stored in private
`files/auth_token` and reused after. **New token** (More options on the server's screen, press twice within 5 s) replaces it; a
running server restarts with the new token, and every client must register again. How to read it:
[connect Claude Code](../getting-started/connect-claude-code-lan.md).

## HTTP server

Bound to `0.0.0.0:8765`. Bodies need `Content-Length`; any `Transfer-Encoding` (chunked) gets 411, which MCP
clients never hit. `Expect: 100-continue` is honoured. Keep-alive is on (`Keep-Alive: timeout=5`). Against slow or
idle clients: a request's first byte must come within 5 s (new and kept-alive connections), then a 5 s read timeout
and a 10 s whole-request deadline; discarding an unread body before closing stops after 2 s; at most 4 connections
per client address and 8 worker threads (503 beyond). Request line 8 KiB, headers 32 KiB. Plain HTTP: the token is
sniffable on the LAN (protocol/README.md section 5 lists the hardening still to do).

## Relay client

`core/relay/`, a second way in beside the LAN (design: [remote relay](../architecture/remote-relay.md), wire
contract: [protocol/relay.md](../../protocol/relay.md)). Every incoming JSON-RPC message goes through the same
`McpServer` as `/mcp` (same tools, refs, safety floor and confirmations). No call comes in before the TV is paired.

- **Relay URL**: built in with `TVMCP_RELAY_URL=https://… apps/androidtv-mcp-server/build.sh`, or set on the TV in
  `files/relay/url` (wins). Only `https://` (`http://` only to localhost). No URL: the section is hidden and no
  connection is made.
- **Pair**: the server's screen starts pairing by itself on open (once, when never paired and nothing failed or
  was undone); **New code** does it by hand (while pairing: a fresh code; once paired it reads Turn on/off remote
  control). The TV calls `/tv/init` and shows the code
  (`XXXX-XXXX`), the address and a QR code of `verification_uri_complete`. It polls `/tv/token` (`slow_down` +5 s,
  an expired code starts over, a refusal turns remote control off).
- **Stored** in private `files/relay/`: `credentials` (`tv_id`, name, account label, and the device secret wrapped
  with an AES-256-GCM key in the Android Keystore, alias `tvmcp-relay`), `enabled`, `url`. Never logged. After a
  reboot the service reconnects without pairing again.
- **Link**: `wss://<relay>/tv/connect` with `Authorization: Bearer <tv_id>.<device_secret>`, a `hello`, then `rpc` →
  `rpc_result` on up to 4 worker threads (32 queued; beyond that a JSON-RPC error "busy"); text `ping` every 30 s,
  no `pong` within 60 s → reconnect; reconnects back off 1, 2, 4 … 60 s (±25%). A 401, close code 4401 or
  `{"type":"unpaired"}` deletes the credentials and shows "Not paired".
- **Status** on the screen: Not paired / Connecting / Connected as <name> / Offline: <reason> / Off, and a pill:
  Not paired, Getting a code, Waiting for your phone, Connecting, Ready, Offline, Remote control off. Also in
  logcat (`relay: …`, never the code or secret). `tv_info` does not show it: its `outputSchema` is strict
  (`additionalProperties: false`), so the contract is unchanged.
- **Turn off** keeps the pairing; **Unpair** (More options, press twice within 5 s) deletes it here and calls `/tv/unpair`.

## Known gaps

- LEFT/RIGHT on a focused Settings slider (volume, brightness, picture settings) changes the value directly and is
  not classified (arrows are never flagged, spec section 9.2). Only CENTER, `tv_select`, `tv_type` submit and links
  are commit actions.
- Launcher "Remove from favorites" is not covered by the safety floor.
