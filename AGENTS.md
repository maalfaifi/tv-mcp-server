# tv-mcp-server: context for coding agents

## Basic behavior

In all intereactions and messages, including commits, be extremely concise and sacrifice grammar for the sake of concision.

## Subagents

Use sub agents for the coding tasks by default.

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
- `design/`: brand tokens (frosted glass, green), only source of colours; `python3 design/generate.py` writes each app's
  copy. Rules: docs/reference/design-language.md.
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
- Tests: `scripts/test.sh` from the repo root (21 protocol contract tests + 4 design tests + 421 Java tests + 6 contract checks +
  relay tests, all passing). Server alone: `apps/androidtv-mcp-server/test.sh`.
- Live suite (uses the TV): `scripts/live-suite.sh [T1 ...]`, docs/guides/live-task-suite.md; results in
  docs/reports/live-suite-results.md.
- Build: `apps/androidtv-mcp-server/build.sh` (relay: ~~`TVMCP_RELAY_URL=https://remote-tv.wild-fire-burn.link`~~ `TVMCP_RELAY_URL=https://askremote.app`)
  → `apps/androidtv-mcp-server/build/androidtv-mcp-server.apk` (release). `TVMCP_DEBUG=1` → debuggable
  `androidtv-mcp-server-debug.apk`, dev only. Details: docs/guides/build-and-install.md.
- Install/start (only with the owner's OK): `adb -s 192.168.8.102:5555 install -r apps/androidtv-mcp-server/build/androidtv-mcp-server.apk`,
  then `adb -s 192.168.8.102:5555 shell am start -n app.androidtv.mcpserver/.android.MainActivity`.
- Token: on the TV, server's screen → More options. Debug build only:
  `adb -s 192.168.8.102:5555 shell run-as app.androidtv.mcpserver cat files/auth_token`. Endpoint
  `http://192.168.8.102:8765/mcp`.
- Debug (node dumps, `DumpReceiver` knobs, logcat): docs/guides/debugging.md.

## Current state
- TV: Xiaomi MiTV `MiTV-MOOQ0`, Android 10 / API 29, at **192.168.8.102:5555**; this Mac's adb key
  works again since 2026-12-13. "No route to host" = TV asleep: wake it, retry.
- Wiped 2026-12-08 for a fresh-user test: app uninstalled, USB debugging authorizations revoked (incl. this Mac),
  USB debugging and Developer options off. Fresh path: Downloader → ~~`remote-tv.wild-fire-burn.link/apk`~~ `askremote.app/apk` → install →
  pair → "Allow full access" → link Gemini.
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
- Paid Pro (PayPal subscriptions) on sale since 2026-12-12: $29/year, $3.99/month. Cancel verified in the sandbox;
  live monthly purchase and its webhook verified. One buyer's live yearly try was refused by PayPal at approval, cause
  open; no live yearly purchase yet (docs/guides/deploy-relay.md#paid-pro-paypal).
- Relay live at ~~`https://remote-tv.wild-fire-burn.link`~~ `https://askremote.app` (old one still works), deployed 2026-12-13: Free 100 calls/day, Pro unlimited by
  coupon (docs/architecture/subscriptions-proposal.md), review findings H1-H4 and M1-M2 fixed,
  M3-M4 open (docs/reports/relay-security-review.md). Real users on it, sign-up open: migrate before deploy, don't clear D1/KV.
  Product name "AskRemote" (was "TV MCP"; `src/pages/brand.ts`; TV screen in `MainActivity`). An existing Claude connection worked after
  the deploy; new connects and passkey sign-in not re-tested. Before the move, working end to end: Claude iPhone custom connector (Sign in now +
  Claude's published identity/CIMD; YouTube deep link, wait_for, screenshot, key) 2026-12-07; Gemini web custom MCP
  (devmode, DCR) and ChatGPT web custom MCP (OAuth via CIMD) 2026-12-08.

- AskRemote name and relay URL: in the APK at `/apk` since 2026-12-13, not yet installed on the TV. Passkeys stay on the
  domain they were made on (docs/guides/deploy-relay.md).
- Frosted glass brand since 2026-12-13: relay site, TV app (installed), banner. Pending: a look at the TV app's own
  screen by eye (FLAG_SECURE: no screenshots).
- macOS: if `adb connect` says "No route to host" while `nc -z 192.168.8.102 5555` works, the running adb server is
  blocked, not the TV: `ANDROID_ADB_SERVER_PORT=5038 adb connect ...` starts another.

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

## Working style
- Small, verified commits: one coherent change per commit, `scripts/test.sh` green at every commit.
- Android builds (the Android TV server) use the no-Gradle `build.sh` approach, like the user's earlier TV Helper app:
  - JDK: Homebrew openjdk@17 at `/opt/homebrew/opt/openjdk@17`.
  - SDK pieces in `~/Android/sdk-min`: `android-14` = build-tools 34, `android-10` = platform 29 `android.jar`.
- Never reinstall toolchains that already exist.
- Docs: each fact in one place (docs/README.md index); link, don't copy.
