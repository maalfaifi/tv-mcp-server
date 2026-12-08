# tv-mcp-server: context for coding agents

# Agents Guidelines

## Basic behavior

In all intereactions and messages, including commits, be extremely concise and sacrifice grammar for the sake of concision.

## Subagents

Use sub agents for the coding tasks by default.

---

This project was started in a chat with an AI assistant and moved here so it can run on the Mac,

which can reach the TV on the local Wi-Fi.

## What this is
An LLM agent that operates Android TV, in the style of Z.ai's Open-AutoGLM. Monorepo. A sideloaded Android TV MCP
server on the TV executes every `tv_*` tool; the agent is any MCP client (Claude Code on the Mac on the LAN; Claude,
ChatGPT, Gemini through the relay). No agent host of our own (Python prototype removed; `apps/host/` postponed, A20;
`apps/ios/` later).

## Where things are
- Docs index: docs/README.md. Agreed architecture: docs/architecture/decisions.md (wins over
  docs/architecture/archive/architecture-draft.md). Overview: docs/architecture/overview.md.
- `protocol/`: `tv_*` contract 0.3.1 (JSON Schema tools, spec protocol/README.md, relay wire protocol/relay.md).
  Wire names bare (`snapshot`); text for models/humans keeps `tv_snapshot`. `protocol/guide.md` is served to models
  as MCP instructions (keep path). `python3 protocol/bundle.py` emits the tools/list the server serves.
- `apps/androidtv-mcp-server/`: the server, `app.androidtv.mcpserver`, Java no-Gradle. `core/` (pure Java, Mac JVM
  tests; `core/adb/` ADB client, `core/relay/` relay client), `android/`, `shell/` (KeyServer). README there.
  How it works: docs/reference/server-internals.md. Two input paths (ADB / accessibility, `core/Backends`):
  docs/architecture/input-paths.md, docs/reference/capabilities.md. "Allow full access" button (own screen only,
  never MCP/relay): turns on Dev options + USB debugging, accepts prompt only if fingerprint = server key
  (`core/FullAccessSetup`; server-internals.md#allow-full-access).
- `apps/relay/`: Cloudflare Worker relay (A25), TypeScript; `npm test` / `npm run deploy` in it.
- TV facts, timings, quirks, values to restore: docs/reference/device-notes.md. Per-app perception:
  docs/reports/app-perception-audit.md.

## Build, test, install
- Tests: `scripts/test.sh` from the repo root (21 protocol contract tests + 415 Java tests + 6 contract checks +
  relay tests, all passing). Server alone: `apps/androidtv-mcp-server/test.sh`.
- Live suite (uses the TV): `scripts/live-suite.sh [T1 ...]`, docs/guides/live-task-suite.md; results in
  docs/reports/live-suite-results.md.
- Build: `apps/androidtv-mcp-server/build.sh` (relay: `TVMCP_RELAY_URL=https://tvmcp-relay.mohda1415.workers.dev`)
  → `apps/androidtv-mcp-server/build/androidtv-mcp-server.apk`. Details: docs/guides/build-and-install.md.
- Install/start (only with the owner's OK): `adb -s 192.168.8.102:5555 install -r apps/androidtv-mcp-server/build/androidtv-mcp-server.apk`,
  then `adb -s 192.168.8.102:5555 shell am start -n app.androidtv.mcpserver/.android.MainActivity`.
- Token: `adb -s 192.168.8.102:5555 shell run-as app.androidtv.mcpserver cat files/auth_token`. Endpoint
  `http://192.168.8.102:8765/mcp`.
- Debug (node dumps, `DumpReceiver` knobs, logcat): docs/guides/debugging.md.

## Current state
- TV: Xiaomi MiTV `MiTV-MOOQ0`, Android 10 / API 29, at **192.168.8.102:5555**; this Mac's adb authorized
  ("Always allow"). "No route to host" = TV asleep: wake it, retry.
- Installed 2026-12-07: build `app.androidtv.mcpserver`, contract 0.3.0, with the relay URL (previous app
  uninstalled first, which cleared its accessibility and keyboard entries). Its accessibility service re-enabled over
  adb the same day. Its local ADB key `tvmcp@MiTV-MOOQ0` accepted with "Always allow".
- The install changed the token: opencode's MCP config (`~/.config/opencode/opencode.json`, outside the repo) has
  the new one; Claude Code's own `tv` registration still has the old one (re-register before the live suite).
  Running MCP clients keep their old connection: restart them.
- Smoke test on this build 2026-12-07 over MCP: initialize, tools/list, guide, info (all capabilities on),
  snapshot, key (single and `keys`), focus, select, back, home, launch, list_apps, screenshot, type, volume, media
  key, wait_for, open_link (YouTube). Not re-run on it yet: live suite, `tv_media` seek/skip. Other TV measurements
  come from build 0.2.0.
- Not yet on the TV: the two-path (no-ADB) work and "Allow full access" in the working tree.
- Earlier, with the removed Python prototype: perception on the launcher, the D-pad navigator (row-first moves,
  fixed-focus carousels, focusable-first relocate, loop guard) and "Open YouTube" end to end verified.
- Relay deployed 2026-12-07 at `https://tvmcp-relay.mohda1415.workers.dev`; TV paired as "Living Room"; first
  account exists, `ALLOW_SIGNUP` stays false. Working end to end: Claude iPhone custom connector (Sign in now +
  Claude's published identity/CIMD; YouTube deep link, wait_for, screenshot, key) 2026-12-07; Gemini web custom MCP
  (devmode, DCR) and ChatGPT web custom MCP (OAuth via CIMD) 2026-12-08.

## Next steps
1. Done: contract 0.3.0 (A9, A24); server stages 1-4 (A5-A7, A19); Claude Code connected (A22); milestone 1 exit
   test ("open YouTube and search for lofi", server alone, `claude -p`) passed 2026-12-06; live suite run 3
   (2026-12-07, build 0.2.0) 8/10; external review fixes merged; relay (A25) built and working.
2. Next: re-register Claude Code with the new token, re-run the live suite; try the no-ADB path on the TV.
3. Proposed: a call log/history of tool calls; the LEFT/RIGHT Settings slider gap. `apps/host` stays postponed (A20).

## Cautions
- Never buy, rent, subscribe or sign out on the TV without the user's explicit OK (the server's `core/SafetyFloor` enforces a confirmation).
- Ask the user before changing system settings on the TV beyond enabling debugging.
- Ask the user before installing, enabling any accessibility service or connecting the server to local ADB.
- Never touch the user's `local.tvhelper` app.

## Working style
- Small, verified commits: one coherent change per commit, `scripts/test.sh` green at every commit.
- Android builds (the Android TV server) use the no-Gradle `build.sh` approach, like the user's earlier TV Helper app:
  - JDK: Homebrew openjdk@17 at `/opt/homebrew/opt/openjdk@17`.
  - SDK pieces in `~/Android/sdk-min`: `android-14` = build-tools 34, `android-10` = platform 29 `android.jar`.
- Never reinstall toolchains that already exist.
- Docs: each fact in one place (docs/README.md index); link, don't copy.
