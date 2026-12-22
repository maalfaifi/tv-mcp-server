# Server internals

How Android TV MCP server (`app.androidtv.mcpserver`) implements the contract, per area. Contract:
[protocol/README.md](../../protocol/README.md). Code layout: [server README](../../apps/androidtv-mcp-server/README.md#layout).
Measured timings: [device notes](device-notes.md).

## Areas

- **Transport**: v0.1 minimum of protocol/README.md section 3. POST JSON-RPC, plain JSON replies; notifications 202; GET/DELETE 405; Origin 403; `/.well-known/*` 404; bad bearer 401; bad `MCP-Protocol-Version` 400; body >1 MiB 413.
- **MCP methods**: `initialize` (2025-06-18, falls back to 2025-03-26), `notifications/*`, `ping`, `tools/list` (exactly `protocol/bundle.py` output, 16 tools, all implemented), `tools/call`. `notifications/cancelled` stops `tv_wait_for` and actions not yet touching TV (`core/Cancellation`).
- **AccessibilityService**: `TvAccessibilityService`. All interactive windows (app, IME, system dialogs; server's own excluded), view ids, not-important views, all event types; no key filtering. Window-state events of real activities give epoch (no key injection, no shell). Service off: server keeps running; tree/action tools return `permission-missing` (`details.permission: accessibility`).
- **Snapshot pipeline**: in core (Mac-tested). Elements, labels, roles, rows (collection/scrollable parent, else y-band; Leanback row titles), texts, focus, masked text fields, perception, priority order and caps, refs/epochs (`RefRegistry`), nonce-wrapped text, `ChangeSummary`. Unlabeled elements under quarter of screen get `label_hint` (view id in words); counts as label in perception and for floor; rendering adds position hint.
- **Simple tools**:
  - `tv_guide`.
  - `tv_info`: accessibility reported live, current epoch and app; `ime`, `media_session` true when build has them and local ADB link up.
  - `tv_list_apps`: LEANBACK_LAUNCHER + LAUNCHER, system apps included; works without accessibility.
  - `tv_launch`: package or exact label.
  - `tv_open_link`: VIEW intent. Only `https`, `http`, `vnd.youtube`, `youtube`, `nflx`, `market`, `settings` links; others (`intent:`, `content:`, `file:`) → `bad-args`. Settings/purchase/subscription/sign-in/account-switch links → `needs-confirmation`, bound to handling app.
  - `tv_back`/`tv_home`: accessibility global actions.
- **`tv_key`**:
  - Contract keys → Android keycodes (no POWER/SLEEP).
  - ADB path: keys go to `KeyServer` (`shell/legacy/`), helper started once from own APK via `app_process` in shell user's context, one line per key (arrows and CENTER: input source D-pad like a remote; other keys: keyboard). Helper can't start → `input keyevent` (one command per call, `times` batched, `--longpress`).
  - Settle: arrows 120 ms quiet (max 0.8 s), HOME until launcher, others 300 ms (max 3 s).
  - `committed` = key may have been sent.
  - CENTER: one press per call (`times` 1); focused element passes safety floor check (`needs-confirmation`, nothing pressed).
  - `keys` (contract 0.2.0): ≤10 keys per call for transient overlays; one helper command per key, 100 ms quiet (max 300 ms) between; last key's usual settle; one change summary (`Pressed DOWN, RIGHT x2, CENTER`). CENTER only last, classified on fresh look right before it; refusal stops there: `needs-confirmation`, `committed: true`, change of earlier keys.
- **Screenshots**: `tv_screenshot`, and `screenshot: true` on `tv_snapshot` and action tools. Android 11+: `core/StandardScreenshots` over `AccessibilityService.takeScreenshot` (one request at a time per interval: refused as too soon → asks again every 50 ms; 5 s bound; ends at once when cancelled or service goes off). Else, with ADB: raw `exec:screencap` (debug-line prefix skipped; `screencap -p` fallback). One pipeline after that (`ScreenCapture.shot`). `blocked` = secure window without image data (`screencap` on Android 10); `takeScreenshot` draws secure windows black, so they are `black`; `black` = 98% of 64x36 grid near-black (no image sent); else box-scaled to `max_side` (default 960), JPEG 70 (or PNG), sent as MCP image block. Status becomes epoch's `perception.capture`.
- **`tv_focus`**: `core/Navigator` ladder.
  - First, with keys: BACK when on-screen keyboard open (`change.action` says so; `focus-failed` if it stays open); already focused.
  - (a) `ACTION_FOCUS` (input focus; server never uses accessibility focus). Settle 40/150 ms, one look. Counts only when node has input focus in window that has input focus. DOWN to wake focus if none. Without D-pad keys: focus that landed on another element → one more `ACTION_FOCUS`, then an error with `committed: true` (no (b), (c)).
  - (b) predicted path, ≤2 legs from row/column positions; leg that changes nothing drops to (c).
  - (c) stepped, one key at a time, row first (target straight below/above or beside approached only vertically/horizontally, so wide search field never goes LEFT into side bar toward a suggestion), relocating target by label, loop guard, ≤25 presses.
  - Failures: `focus-failed` naming refs only, `details.presses`. Rung used is in `change.action`.
- **`tv_select`**: safety floor first (before any side effect); `tv_focus` ladder; fresh look (input focus must still be on target, in input-focused window; else `focus-failed`, no CENTER: player overlay may have hidden); then CENTER. `ACTION_CLICK` only for elements that can't take focus, or without D-pad keys. `FocusTools.CLICK_PACKAGES` = per-app quirk list, empty. Launcher card menu appears with Open focused → `tv_select` presses CENTER once more, says so in `change.action`; `tv_key` stays raw.
- **Safety floor**: `core/SafetyFloor` per protocol/README.md section 9: purchase, subscription, sign_in_out, account_switch, settings.
  - Matching: English whole words; Arabic word starts with prefixes (و ف ب ل ك ال ...) and suffixes after normalization (tashkeel, tatweel, hamza carriers أ إ آ→ا, ئ→ي, ؤ→و (bare ء stays, so شراء never prefixes شراب), ى/ي, ة/ه, Arabic-Indic digits). Later Arabic words of a phrase may drop ال (تسجيل دخول).
  - Beyond spec table: install/تثبيت, استأجر/تأجير, plans, try (it) free, log off, sign off, سجّل الدخول/الخروج, خروج only as whole label (app's own "خروج" exit button asks too; "خروج من التطبيق" doesn't); prices.
  - Context: row title, system dialogs, window titles, profile pickers.
  - Settings packages: toggles, sliders, checkables, rows containing a switch (`Item.control`, e.g. System sounds) = `settings`; destructive words anywhere; other categories only when label starts with them (menu entries only opening sub-pages, e.g. Accounts & Sign In, pass); OK/Yes/Continue read the page.
  - Allow on permission prompts and USB-debugging prompt = `settings`. Bare Continue/OK/متابعة outside Settings asks only when page shows price, plan, trial or sign-in. Split 4-6 box PIN fields sensitive. Opaque and blind trees never classified.
  - `core/Confirmations`: one store for select, CENTER, type submit, links; 120 s; confirmed retry must match epoch, ref, label, package (else `target-stale`); one press per confirmation; CENTER confirmation covers one press kind (short or long).
  - `SafetyFloor.typingBlocked` = `policy-blocked` hook for `tv_type`.
- **Own screen**: protocol/README.md section 9.1. `MainActivity` is `FLAG_SECURE`, flags itself in front from `onResume` to `onPause` (same process); `Device.ownScreen()` reads it. `TvState.action` refuses every action whose `Run` isn't marked `allowOnOwnScreen()` (back, home, launch, open_link, volume, media, `tv_key` with only `OwnScreen.KEYS`) before its before-snapshot. Snapshot lists no windows; `TvState.shoot` and `tv_screenshot` capture nothing (`core/OwnScreen`).
- **`tv_type`**: `core/TypeTool` ladder.
  - (a) `set_text` = accessibility `ACTION_SET_TEXT` when field advertises it (append = current value + text); kept when value changed.
  - (b) `ime` = server IME (`android/TvmcpIme`, no visible keys) commits text (replace selects all first), for fields refusing set_text.
  - No `input text` rung: contract's `field.method` has no value for it; can't type Arabic.
  - Password/PIN fields (also found by hint/view id in English and Arabic, and 4-6 digit number fields): `policy-blocked` before anything happens.
  - `submit`: safety floor first (`classifySubmit`, confirmation bound to exact text), then field's editor action through IME (both rungs), else ENTER on focused target.
  - Typed text never goes over ADB, into logs or `change.action`.
- **Playback**:
  - `core/legacy/MediaDump` parses `dumpsys media_session` (owner declined notification listener) over local ADB link: picked session, state, title/subtitle (MediaDescription split from right), position extrapolated with `elapsedRealtime`, actions. `duration_ms` always null (dump has none).
  - `core/legacy/PlaybackSource` caches reading 1 s for snapshots; media actions and playback waits read afresh; navigator's intermediate looks skip it.
  - `ChangeSummary.playback_changed` compares state/package/title/subtitle. Titles render only inside wrapper.
  - No session playing: foreground app's (never launcher's) media players from `dumpsys audio` player list (`AudioDump.playerState`, by uid from PackageManager; started = playing, paused = paused; SoundPool and UI-sound usages ignored); `source: "audio"`, no title/position/actions.
- **`tv_media`**: with session: transport controls via KeyServer helper (`media <pkg> <cmd> <ms>`: `MediaController` built in shell user's context, like `media` command), `via: session`, seeking included. Without session or helper: media keys, `via: key`. Seek without seeking session → `action-unsupported`. Polls playback ≤1.5 s until play/pause/stop shows.
- **`tv_volume`**: `core/AudioDump` parses music stream from `dumpsys audio` (level scaled 0-100, muted, fixed-volume outputs). up/down/mute/unmute = volume keys via helper (TV shows its bar; mute/unmute press only when state needs it); set = `media volume --stream 3 --set`.
- **`tv_wait_for`**: all conditions; `playing`/`paused` from fresh playback readings. `settled`: no accessibility events for 500 ms; when tree opaque/none, screenshots available and no session with transport actions playing, also still screen (below), else `timeout`.
- **Still screen**: `core/ScreenStill` over `Screenshots.signature()` (pixels reduced to 64x36 mean-luma grid minus its border, no encoding). Settled when two grabs match over 600 ms (2.5 s on sparse screen: loading pages = spinner/splash on blank), or small region (≤20% of cells) loops 3 s on page with content (live preview on focused card). Used by `tv_wait_for settled` and, ≤6 s after tree settled, by `tv_launch`/`tv_open_link` (`settled: false` if it never stops). Frames timed when they arrive, so waiting for a turn never counts as stillness. Tree screens (launcher, Settings) take no screenshot.
- **Activity glow**: `core/ActivityGlow`, called by `McpServer` around every tool call; `android/EdgeGlow` draws it (accessibility overlay: no focus, no touch, nothing with the service off). Shows in screenshots; the still-screen grid leaves out its outermost cells, so the pulse never delays settling.
- **mDNS**: `android/Discovery`: NsdManager registers `_tvmcp._tcp` on 8765, instance = device name, TXT `cv`, `name`, `model`, `id`, `path=/mcp`, `auth=bearer`. Retries failed registrations with backoff, re-registers on network change (`core/MdnsKeeper`).
- **Not built**: events (protocol/README.md section 11).

## Local ADB link

`core/legacy/adb/`: ADB wire protocol (CNXN/AUTH/OPEN/OKAY/WRTE/CLSE, checksums, max payload); AUTH with server's own 2048-bit RSA key (mincrypt public-key format, SHA-1 DigestInfo signature); many concurrent streams on one connection, flow control, timeouts. Key pair generated on first connect, kept in private storage (`files/adb/`, never logged); deleting app data makes new key (and new prompt).

`LocalAdbLink` connects lazily to `127.0.0.1:5555` (started by any call that would use it). States: `connected` / `connecting` / `waiting-for-user` / `unauthorized` / `unavailable`.
- First connect: TV shows "Allow USB debugging?" with key's fingerprint; until accepted `tv_info` reports `local_adb: waiting-for-user`.
- Server keeps that one connection waiting, never re-sends AUTH while prompt up. After refused/dismissed prompt: waits 60 s, later `tv_info` shows prompt once more.
- MiTV's adbd never answers the waiting connection after "Allow", so every `tv_info` while waiting (≤ every 5 s) also tries silent probe: only signs token, never sends public key, so can't show second prompt.
- Later reconnects with same key silent. Network debugging must stay on.

## Allow full access

**Allow full access**: button on server's screen, shown while local ADB link not connected. After confirmation (Continue / Cancel, own page) server sets up link itself with its AccessibilityService. Classes: `core/legacy/FullAccessSetup` (step machine), `core/legacy/FullAccessLabels` (matching), `core/legacy/FullAccessDevice` (find/click/scroll/open; implemented by `android/legacy/AndroidFullAccessDevice`), run by `android/legacy/FullAccess` on own thread with screen wake lock (prompt opens under screensaver). Only that button starts it: not an MCP tool; MCP and relay can't reach it. Safety floor guards agent actions, not involved.

1. **Developer options**, skipped when `Settings.Global.DEVELOPMENT_SETTINGS_ENABLED` is 1: opens `ACTION_DEVICE_INFO_SETTINGS` (else Settings → Device Preferences → About), finds **Build** row, presses it (`ACTION_CLICK` on row) ≤7 times, 300 ms apart, stops as soon as setting flips. Arabic TvSettings labels Version and Build both "الإصدار": row showing `Build.DISPLAY` wins, else last match.
2. **USB debugging**, skipped when `Settings.Global.ADB_ENABLED` is 1: opens `ACTION_APPLICATION_DEVELOPMENT_SETTINGS` (else Settings → Device Preferences → Developer options), presses **USB debugging** (never when its switch shows on), then **OK** in Settings window titled "Allow USB debugging?" (TvSettings' leanback `AdbDialog`).
3. **Prompt**: `LocalAdbLink.retryNow()` connects (skips back-off). Link waiting for user: prompt window = one with "Always allow" box (`android:id/alwaysUse`) or title and a fingerprint.
   **Fingerprint rule**: touch prompt only when its text holds exactly one fingerprint and it equals server's (`AdbKeys.fingerprint`: MD5 of mincrypt public key = of base64-decoded first field of adbkey.pub line, as 16 colon-separated uppercase hex pairs, as AOSP `UsbDebuggingManager.getFingerprints` computes). Then tick "Always allow" (only when unticked; verify ticked and fingerprint read again in same window), press **Allow** (`android:id/button1` or its label). Anything else (other key, none readable, no box): leave prompt to user, say so in toast and on screen.
4. Wait for `connected` (silent probes), return to server's screen with result, or failed step and what to do by hand.

Matching: view ids first, then whole labels in English and Arabic from AOSP android10-release (TvSettings, SettingsLib, SystemUI, framework), compared as safety floor's normalized words (bidi marks, case, tashkeel, hamza forms ignored). Rows off screen: `ACTION_SCROLL_FORWARD` on focused list, ≤10 times. Timeouts: 8 s per page or row, 5 s for dialog and each switch, 30 s for prompt and link, 60 s overall. Stops on PIN/password field, window of another app, Cancel (screen's **Cancel setup**, or BACK there). Always ends on server's screen except when it leaves prompt up.

Not covered: TVs where USB debugging alone doesn't open TCP 5555 (network debugging off, or Android 11+ "Wireless debugging" with pairing). After 12 s with nothing listening setup says so.

## Server keyboard (IME)

`app.androidtv.mcpserver/.android.TvmcpIme`. Server enables it first time `tv_type` needs it (`ime enable`), makes it default only while typing (`ime set`, ids single-quoted), always switches back in a `finally` (checked; failed switch-back → `tv_type` returns error saying so). While default, previous id kept in `files/ime_previous`; server starting with that file present (crash mid-typing) reconnects local ADB link and switches back; `tv_info` does same when no action running. Saved keyboard gone: recovery picks best enabled one (system keyboards first, then others, keyless helpers last; never ours).

Before committing, IME checks editor it's attached to: never password/PIN input type, never another package than target field's window, field with input focus must be target (else nothing typed). Edits missing deadline dropped (`core/Handoff`): no text arrives after timeout. API 28+: IME also switches itself away when a field starts input and no `tv_type` is typing through it; works without ADB link.

## Token

Created first start: 32 bytes `SecureRandom`, base64url no padding (43 chars), stored in private `files/auth_token`, reused after. **New token** (More options on server's screen, press twice within 5 s) replaces it; running server restarts with new token, all clients re-register. Reading it: [connect Claude Code](../getting-started/connect-claude-code-lan.md).

## HTTP server

Bound `0.0.0.0:8765`. Bodies need `Content-Length`; any `Transfer-Encoding` (chunked) → 411 (MCP clients never hit it). `Expect: 100-continue` honoured. Keep-alive on (`Keep-Alive: timeout=5`). Slow/idle clients: first request byte within 5 s (new and kept-alive connections), then 5 s read timeout and 10 s whole-request deadline; discarding unread body before close stops after 2 s; ≤4 connections per client address, 8 worker threads (503 beyond). Request line 8 KiB, headers 32 KiB. Plain HTTP: token sniffable on LAN (hardening still to do: protocol/README.md section 5).

## Relay client

`core/relay/`: second way in beside LAN (design: [remote relay](../architecture/remote-relay.md), wire contract: [protocol/relay.md](../../protocol/relay.md)). Every incoming JSON-RPC message goes through same `McpServer` as `/mcp` (same tools, refs, safety floor, confirmations). No call comes in before TV is paired.

- **Relay URL**: built in via `TVMCP_RELAY_URL=https://… apps/androidtv-mcp-server/build.sh`, or set on TV in `files/relay/url` (wins). Only `https://` (`http://` only to localhost). No URL: section hidden, no connection.
- **Pair** (`RelayLink.pair`): an action, never stored state. Opening the server's screen on a TV that is not paired shows one code (once per screen); **New code** asks for another (replacing one on screen; once paired the button reads Turn on/off remote control). TV calls `/tv/init` once (fails: "Not paired (could not reach the relay)"), shows code (`XXXX-XXXX`), address, QR of `verification_uri_complete`, polls `/tv/token` (`slow_down` +5 s) for that code only. Expired, refused or no code: pairing ends ("Not paired (code expired)", screen adds "Press New code"); never renewed, resumed at service start or retried by itself. Approved: credentials stored, remote control turned on.
- **Remote control on/off** (`enable`/`disable`): paired TV only; the stored on flag reconnects it at service start (boot, update).
- **Stored** in private `files/relay/`: `credentials` (`tv_id`, name, account label, device secret wrapped with AES-256-GCM key in Android Keystore, alias `tvmcp-relay`), `enabled`, `url`. Never logged. After reboot service reconnects without re-pairing.
- **Link**: `wss://<relay>/tv/connect` with `Authorization: Bearer <tv_id>.<device_secret>`, `hello`, then `rpc` → `rpc_result` on ≤4 worker threads (32 queued; beyond: JSON-RPC error "busy"). Text `ping` every 30 s, no `pong` within 60 s → reconnect. Reconnect backoff 1, 2, 4 … 60 s (±25%). 401, close 4401 or `{"type":"unpaired"}` deletes credentials, shows "Not paired".
- **Status** on screen: Not paired / Connecting / Connected as <name> / Offline: <reason> / Off; pill: Not paired, Getting a code, Waiting for your phone, Connecting, Ready, Offline, Remote control off. Also logcat (`relay: …`, never code or secret). Not in `tv_info`: its `outputSchema` is strict (`additionalProperties: false`), contract unchanged.
- **Turn off** keeps pairing. **Unpair** (More options, press twice within 5 s) deletes it here, calls `/tv/unpair`.

## Known gaps

- LEFT/RIGHT on focused Settings slider (volume, brightness, picture settings) changes value directly, not classified (arrows never flagged, spec section 9.2). Only CENTER, `tv_select`, `tv_type` submit, links are commit actions.
- Launcher "Remove from favorites" not covered by safety floor.
