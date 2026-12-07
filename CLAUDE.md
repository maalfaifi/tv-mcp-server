# TVPilot: context for Claude Code

# Agents Guidelines

## Basic behavior

In all intereactions and messages, including commits, be extremely concise and sacrifice grammar for the sake of concision.

## Subagents

Use sub agents for the coding tasks by default.

---

This project was started in a Claude chat and moved here so it can run on the Mac,

which can reach the TV on the local Wi-Fi.

## What this is
An LLM agent that operates Android TV, in the style of Z.ai's Open-AutoGLM.
The repo is a **monorepo**; see README.md for the layout and docs/architecture-decisions.md for the agreed
architecture (it wins over docs/architecture-draft.md): an agent host (the brain, Python on the Mac now, later a
Swift port in an iOS app) talks MCP to a sideloaded Android daemon on the TV that executes every `tv_*` tool.

- `prototype/`: the original Python ADB prototype. **FROZEN**: a working reference and test bed, not developed
  further. Python standard library only (written for 3.10+; the Mac's python3 is 3.9.6 and the offline tests
  pass on it). See prototype/README.md.
- `protocol/`: language-neutral `tv_*` tool contract, contract 0.2.0 (MCP tools as JSON Schema, `guide.md`
  served as MCP instructions, examples). Spec: protocol/README.md. `python3 protocol/bundle.py` emits the
  self-contained tools/list the daemon serves.
- `apps/tv-daemon/`: the TV daemon, `app.tvpilot.daemon` (milestone 1 daemon complete: stages 1-4, installed and verified on the TV). Java, `core/` (pure Java, tested on
  the Mac JVM: snapshot pipeline, refs/epochs, change summaries, tools, `core/adb/` ADB client) + `android/`
  (service, activity, boot receiver, AccessibilityService, node capture, Bitmap codec) + `shell/` (KeyServer, a
  key injector the daemon runs in the shell user's context). Working: `tv_guide`, `tv_info`, `tv_snapshot`,
  `tv_list_apps`, `tv_launch`, `tv_open_link`, `tv_back`, `tv_home`, `tv_wait_for`, `tv_key`, `tv_screenshot`,
  `tv_focus`, `tv_select`, `tv_type`, `tv_media`, `tv_volume` (all 16 tools).
  See apps/tv-daemon/README.md.
  - Local ADB (stage 3a): the daemon connects to the TV's own adbd at 127.0.0.1:5555 with its own RSA key
    (`files/adb/` in its private storage). The first connect shows "Allow USB debugging?" on the TV; the owner
    must accept it with "Always allow" ticked. The owner allowed it on 2026-12-06 (key `tvpilot@MiTV-MOOQ0`,
    alwaysAllow); reinstalls reconnect silently. Prompts open under the screensaver: wake the TV to see them.
    This adbd never sent CNXN on the connection that waited for the prompt; the daemon notices with silent
    signature-only probes every 5 s.
  - Measured on the TV: `tv_key` 0.5-0.6 s per call over HTTP (arrow settle ~0.37 s; keys go through the
    daemon's KeyServer helper, ~1 s to start once, then milliseconds per key). `tv_screenshot` ~1.0-1.2 s
    (raw screencap over adbd ~0.7 s of it; 1.2-1.4 s while live video plays). Netflix: `blocked` (screencap
    returns no data). Xiaomi TV+ live video: sometimes captured (when the channel overlay forces GPU
    composition), sometimes `black`.
  - Stage 3b: `core/Navigator` (accessibility focus, predicted path, stepped), `core/SafetyFloor` (spec section 9,
    EN + AR), `core/Confirmations`. On the MiTV, accessibility focus (rung a) works on the launcher and in
    Settings (0 presses, ~0.3-0.44 s). Pressing a launcher app card (any CENTER/ENTER/ACTION_CLICK) opens its card
    menu (Open/Move/Remove); `tv_select` presses CENTER again on Open. The floor flags Settings toggles and rows
    containing a switch; menu entries that only open sub-pages pass. Not covered: launcher "Remove from favorites".
    Debug: `DumpReceiver --es nav_skip accessibility[,predicted]|none`.
  - Stage 4: `tv_type` ladder set_text → TVPilot IME (`app.tvpilot.daemon/.android.TvPilotIme`, enabled by the
    daemon on first use, default only while typing, previous default restored). Before stage 4:
    `default_input_method` = LatinIME (`com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME`),
    `enabled_input_methods` = LatinIME:katniss VoiceInputMethodService:`com.google.android.tv.remote.service/.ImeBridgeService`.
    Playback = `dumpsys media_session` over local ADB (no notification listener, owner's choice); `tv_media` uses
    the session's transport controls via the KeyServer helper (seek works on YouTube), else media keys; volume =
    `dumpsys audio` + volume keys / `media volume --set` (music stream 0-100; owner's level was 5). mDNS
    `_tvpilot._tcp` (instance `MiTV-MOOQ0`). Launcher search ("Click to type") is a real EditText with set_text;
    its rotating hint changes its ref, so type there without a ref. Debug: `DumpReceiver --es type_skip set_text|ime_submit|none`.
  - Review fixes (2026-12-06, installed and checked on the TV): the IME refuses password/PIN editors and other
    apps' editors; the keyboard to restore is kept in `files/ime_previous` until switched back (restored at start
    and by `tv_info` when idle; a failed switch-back is an error); `ime set` ids are single-quoted. `tv_type`
    submit presses ENTER only on the focused target; its confirmations cover the exact text. CENTER is one press
    per `tv_key` call. PIN fields are also found by hint/view id (EN + AR) and 4-6 digit number fields.
    `tv_open_link` opens only https/http/vnd.youtube/youtube/nflx/market/settings. HTTP: 5 s first-byte/idle
    timeout, 4 connections per address. Later fixes: `tv_type` submit sends the field's editor action through
    the IME (ENTER only as fallback; fixed live T9); the floor flags Allow on permission/USB-debugging prompts and
    a bare Continue/OK outside Settings when the page shows a price/plan/sign-in; split PIN boxes are sensitive;
    CENTER confirmations are bound to the press kind, link confirmations to the handling app.
    Known gap: LEFT/RIGHT on Settings sliders is never classified.
  - Contract 0.2.0 (2026-12-07, installed and checked on the TV): `tv_key` `keys` (1-10 keys in one call, at most
    one CENTER, last, classified by the floor on a fresh look right before it; for player overlays that hide
    after ~3 s); `tv_select` re-checks input focus right before CENTER; unlabeled elements get `label_hint`
    (view id words) and a position in the text; the navigator closes an open keyboard with BACK first and
    approaches targets straight below/beside only vertically/horizontally; KeyServer injects D-pad keys with
    the D-pad source (keyboard-source DOWN was swallowed in MovieBoxPro's search field); `Playback.source`
    `audio`: without a MediaSession (MovieBoxPro), the foreground app's players from `dumpsys audio`.
    MovieBoxPro ignores media keys (`tv_media pause` does nothing there): use its overlay play button.
  - Its AccessibilityService is enabled on the TV over adb (2026-12-06). Values before that, to restore:
    `enabled_accessibility_services` = `null`, `accessibility_enabled` = `0`.
  - Debug node dumps (fixture format): `adb shell am broadcast -n app.tvpilot.daemon/.android.DumpReceiver --es name X`,
    then `run-as app.tvpilot.daemon cat files/dumps/X.json`. Redact names/accounts/Wi-Fi before committing.
  - Build: `apps/tv-daemon/build.sh` → `apps/tv-daemon/build/tvpilot-daemon.apk`. Signing key outside the repo:
    `~/.android-keys/tvpilot-debug.keystore` (alias `tvpilot`, password `android`, created on first build).
  - Install/start: `adb -s 192.168.8.102:5555 install -r apps/tv-daemon/build/tvpilot-daemon.apk`, then
    `adb -s 192.168.8.102:5555 shell am start -n app.tvpilot.daemon/.android.MainActivity`.
  - Token: `adb -s 192.168.8.102:5555 shell run-as app.tvpilot.daemon cat files/auth_token` (debuggable build).
    Endpoint `http://192.168.8.102:8765/mcp`.
- `apps/host/` (planned): new agent host + CLI + LAN web chat. `apps/ios/` (later).

Tests: `scripts/test.sh` from the repo root runs every suite (11 prototype tests + 21 protocol contract tests +
324 daemon Java tests + 6 daemon contract checks, all passing). The daemon's alone: `apps/tv-daemon/test.sh`.
The prototype's suite alone: `cd prototype && python3 -m unittest discover -s tests -v`.
Live suite (uses the TV): `scripts/live-suite.sh [T1 ...]`, see docs/live-task-suite.md.

## Current state
- TV: Xiaomi MiTV (model `MiTV-MOOQ0` per `Build.MODEL`, Android 10 / API 29, Google TV launcher `com.google.android.tvlauncher`,
  1920x1080) at **192.168.8.102:5555**. ADB is connected and authorized ("Always allow" from this Mac).
  If `adb connect` says "No route to host", the TV is likely asleep; wake it and retry.
- Already sideloaded by the user: `local.tvhelper` (Bluetooth remote fix, built with the same no-Gradle approach).
  Play Protect blocks low targetSdk APKs on this TV: use targetSdk 34.
- Prototype verified on the real TV: perception on the launcher, the D-pad navigator (row-first moves,
  fixed-focus carousels, focusable-first relocate, loop guard), and "Open YouTube" end to end.
- `screencap` on this TV prints debug lines before the PNG (prototype/tvpilot/adb.py strips them), and before
  raw output too. `screencap -p` takes ~2.1 s on the TV (PNG encoding); raw `screencap` ~0.3 s (8.3 MB RGBA,
  16-byte header w/h/format/dataspace), so the daemon uses raw.
- `input keyevent` costs ~0.76 s per call (app_process start), whatever the number of keys in it; `adb shell
  true` ~0.12 s. The shell user is in the `input` group.
- System dialogs such as "Allow USB debugging?" open *under* the screensaver if it is running.
- Each `uiautomator dump` takes ~2-2.5 s, so ADB navigation costs ~5 s per key press.
- Per-app perception: docs/app-perception-audit.md. Launcher/Settings/Xiaomi TV+ have good trees; YouTube,
  YouTube Music, Prime are screenshot-only; Netflix is fully blind via ADB (empty tree, capture blocked).
  YouTube's search uses an in-app keyboard with no text field: `tv_type` cannot type there; use the deep link.
  Enabling our own AccessibilityService changed nothing for YouTube/Prime/Netflix (same placeholder trees).
- The launcher here is the classic "Android TV Home" UI (`com.google.android.tvlauncher`, tabs Home/Shop/Apps,
  rows "Favorite Apps", ...). The screensaver is a full-screen system window (`com.mitv.dream`); HOME wakes it.
- YouTube Music's launcher entry is a trampoline: it runs in `com.google.android.youtube.tv`'s MainActivity.
- `https://www.youtube.com/results?search_query=<q>` via `tv_open_link` opens YouTube on the search results
  (~3.4 s): the shortcut for the milestone exit test.
- Model: users bring their own OpenAI-compatible LLM. For testing: Ollama Cloud,
  TVPILOT_BASE_URL=https://ollama.com/v1, TVPILOT_MODEL=glm-5.3-flash, with vision. Use reasoning effort
  `low` (hidden reasoning counts against max_tokens). Keys only via TVPILOT_API_KEY: never write them into the repo.

## Next steps
1. Done: tool contract in `protocol/` (decision A9).
2. TV daemon in `apps/tv-daemon/`: Java Android app, MCP server over Streamable HTTP on the LAN,
   built with `build.sh` (decisions A5-A7, A19). Stages 1 and 2 done and installed on the TV with the owner's
   approval (transport, auth, `tv_guide`, `tv_info`; AccessibilityService perception, snapshot/launch/deep
   link/back/home/wait tools, the link part of the safety floor). Stage 3a (local ADB, `tv_key`,
   `tv_screenshot`), stage 3b (`tv_focus`, `tv_select`, the
   key/select part of the safety floor) and stage 4 (`tv_type` + IME, `tv_media`, `tv_volume`, playback,
   `tv_wait_for` playing/paused, mDNS) are done and verified on the TV. Ask the user before installing new stages, enabling any accessibility service or
   connecting the daemon to local ADB. Never touch the user's `local.tvhelper` app.
3. Done: Claude Code connected to the daemon (A22). Milestone 1 exit test ("open YouTube and search for lofi",
   daemon alone) passed 2026-12-06 via Claude Code headless (`claude -p`). Live suite run 1: 8/10 (T4 YouTube
   in-app keyboard, T9 launcher submit, since fixed). External review fixes merged.
4. Next: a call log/history of tool calls (proposed), the LEFT/RIGHT Settings slider gap, a live suite re-run.
   `apps/host` stays postponed (A20).

## Cautions
- Never buy, rent, subscribe or sign out on the TV without the user's explicit OK (prototype/tvpilot/agent.py enforces a confirmation).
- Ask the user before changing system settings on the TV beyond enabling debugging.

## Working style
- Small, verified commits: one coherent change per commit, `scripts/test.sh` green at every commit.
- Android builds (the TV daemon) use the no-Gradle `build.sh` approach, like the user's earlier TV Helper app:
  - JDK: Homebrew openjdk@17 at `/opt/homebrew/opt/openjdk@17`.
  - SDK pieces in `~/Android/sdk-min`: `android-14` = build-tools 34, `android-10` = platform 29 `android.jar`.
- Never reinstall toolchains that already exist.
