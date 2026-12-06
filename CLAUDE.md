# TVPilot: context for Claude Code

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
- `protocol/`: language-neutral `tv_*` tool contract, contract 0.1.0 (MCP tools as JSON Schema, `guide.md`
  served as MCP instructions, examples). Spec: protocol/README.md. `python3 protocol/bundle.py` emits the
  self-contained tools/list the daemon serves.
- `apps/tv-daemon/`: the TV daemon, `app.tvpilot.daemon` (stage 1). Java, `core/` (pure Java, tested on the Mac
  JVM) + `android/` (service, activity, boot receiver). MCP transport, `tv_guide` and `tv_info` work; the other 14
  tools return `action-unsupported`. See apps/tv-daemon/README.md.
  - Build: `apps/tv-daemon/build.sh` → `apps/tv-daemon/build/tvpilot-daemon.apk`. Signing key outside the repo:
    `~/.android-keys/tvpilot-debug.keystore` (alias `tvpilot`, password `android`, created on first build).
  - Install/start: `adb -s 192.168.8.102:5555 install -r apps/tv-daemon/build/tvpilot-daemon.apk`, then
    `adb -s 192.168.8.102:5555 shell am start -n app.tvpilot.daemon/.android.MainActivity`.
  - Token: `adb -s 192.168.8.102:5555 shell run-as app.tvpilot.daemon cat files/auth_token` (debuggable build).
    Endpoint `http://192.168.8.102:8765/mcp`.
- `apps/host/` (planned): new agent host + CLI + LAN web chat. `apps/ios/` (later).

Tests: `scripts/test.sh` from the repo root runs every suite (11 prototype tests + 20 protocol contract tests +
52 daemon Java core tests + 5 daemon contract checks, all passing). The daemon's alone: `apps/tv-daemon/test.sh`.
The prototype's suite alone: `cd prototype && python3 -m unittest discover -s tests -v`.

## Current state
- TV: Xiaomi MiTV (model `MiTV-MOOQ0` per `Build.MODEL`, Android 10 / API 29, Google TV launcher `com.google.android.tvlauncher`,
  1920x1080) at **192.168.8.102:5555**. ADB is connected and authorized ("Always allow" from this Mac).
  If `adb connect` says "No route to host", the TV is likely asleep; wake it and retry.
- Already sideloaded by the user: `local.tvhelper` (Bluetooth remote fix, built with the same no-Gradle approach).
  Play Protect blocks low targetSdk APKs on this TV: use targetSdk 34.
- Prototype verified on the real TV: perception on the launcher, the D-pad navigator (row-first moves,
  fixed-focus carousels, focusable-first relocate, loop guard), and "Open YouTube" end to end.
- `screencap` on this TV prints debug lines before the PNG (prototype/tvpilot/adb.py strips them).
- Each `uiautomator dump` takes ~2-2.5 s, so ADB navigation costs ~5 s per key press.
- Per-app perception: docs/app-perception-audit.md. Launcher/Settings/Xiaomi TV+ have good trees; YouTube,
  YouTube Music, Prime are screenshot-only; Netflix is fully blind via ADB (empty tree, capture blocked).
- Model: users bring their own OpenAI-compatible LLM. For testing: Ollama Cloud,
  TVPILOT_BASE_URL=https://ollama.com/v1, TVPILOT_MODEL=glm-5.3-flash, with vision. Use reasoning effort
  `low` (hidden reasoning counts against max_tokens). Keys only via TVPILOT_API_KEY: never write them into the repo.

## Next steps
1. Done: tool contract in `protocol/` (decision A9).
2. TV daemon in `apps/tv-daemon/`: Java Android app, MCP server over Streamable HTTP on the LAN,
   built with `build.sh` (decisions A5-A7, A19). Stage 1 done and installed on the TV with the owner's approval
   (transport, auth, `tv_guide`, `tv_info`). Next stages: AccessibilityService perception, local ADB keys, IME,
   the safety floor (A21). Ask the user before installing new stages, enabling any accessibility service or
   connecting the daemon to local ADB. Never touch the user's `local.tvhelper` app.
3. Then connect Claude Code to the daemon (decision A22) and run the live task suite. Milestone 1 exit test:
   "open YouTube and search for lofi" from Claude Code, through the daemon alone. `apps/host` is postponed (A20).

## Cautions
- Never buy, rent, subscribe or sign out on the TV without the user's explicit OK (prototype/tvpilot/agent.py enforces a confirmation).
- Ask the user before changing system settings on the TV beyond enabling debugging.

## Working style
- Small, verified commits: one coherent change per commit, `scripts/test.sh` green at every commit.
- Android builds (the TV daemon) use the no-Gradle `build.sh` approach, like the user's earlier TV Helper app:
  - JDK: Homebrew openjdk@17 at `/opt/homebrew/opt/openjdk@17`.
  - SDK pieces in `~/Android/sdk-min`: `android-14` = build-tools 34, `android-10` = platform 29 `android.jar`.
- Never reinstall toolchains that already exist.
