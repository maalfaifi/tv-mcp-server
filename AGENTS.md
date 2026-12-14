# tv-mcp-server: context for coding agents

## Basic behavior

In all intereactions and messages, including commits, be extremely concise and sacrifice grammar for the sake of concision.

## Subagents

Use sub agents for the coding tasks by default.

## What this is
LLM agent operates Android TV, style of Z.ai's Open-AutoGLM. Monorepo. Sideloaded MCP server on TV executes every `tv_*`
tool; agent = any MCP client (Claude Code on LAN; Claude, ChatGPT, Gemini through relay). No own agent host: `apps/host/`
postponed, `apps/ios/` later; neither exists.

## Where things are
- Docs index: docs/README.md. Overview: docs/architecture/overview.md. Decisions: docs/architecture/decisions.md (wins
  over archived draft).
- `protocol/`: `tv_*` contract 0.3.1: JSON Schema tools, spec protocol/README.md, relay wire protocol/relay.md. Wire names
  bare (`snapshot`); text for models/humans says `tv_snapshot`. `protocol/guide.md` = prompt served to models (keep path).
  `python3 protocol/bundle.py` emits served tools/list.
- `design/`: brand tokens, only source of colours. `python3 design/generate.py` writes each app's copy. Rules:
  docs/reference/design-language.md.
- `apps/androidtv-mcp-server/`: TV server, `app.androidtv.mcpserver`, Java no-Gradle. `core/` pure Java, Mac JVM tests
  (`core/adb/` ADB client, `core/relay/` relay client); `android/`; `shell/` (KeyServer). README there.
  - How it works: docs/reference/server-internals.md.
  - ADB vs accessibility (`core/Backends`): docs/architecture/input-paths.md, docs/reference/capabilities.md.
  - "Allow full access" (`core/FullAccessSetup`; server-internals.md#allow-full-access): own screen only, never MCP/relay.
    Turns on Dev options + USB debugging, accepts prompt only if fingerprint = server key.
- `apps/relay/`: Cloudflare Worker, TypeScript. `npm test`, `npm run deploy` there.
- TV timings, quirks, values to restore: docs/reference/device-notes.md. Per-app perception:
  docs/reports/app-perception-audit.md.

## Build, test, install
- Tests: `scripts/test.sh` from repo root (protocol, design, Java, contract, relay). Server only:
  `apps/androidtv-mcp-server/test.sh`.
- Live suite (uses TV): `scripts/live-suite.sh [T1 ...]`, docs/guides/live-task-suite.md. Results:
  docs/reports/live-suite-results.md.
- Build: `apps/androidtv-mcp-server/build.sh`, with relay
  ~~`TVMCP_RELAY_URL=https://remote-tv.wild-fire-burn.link`~~ `TVMCP_RELAY_URL=https://askremote.app` →
  `apps/androidtv-mcp-server/build/androidtv-mcp-server.apk` (release). `TVMCP_DEBUG=1` → debuggable
  `androidtv-mcp-server-debug.apk`, dev only. docs/guides/build-and-install.md.
- Install/start, only with owner's OK:
  `adb -s 192.168.8.102:5555 install -r apps/androidtv-mcp-server/build/androidtv-mcp-server.apk`, then
  `adb -s 192.168.8.102:5555 shell am start -n app.androidtv.mcpserver/.android.MainActivity`.
- Endpoint `http://192.168.8.102:8765/mcp`. Token: TV app → More options; debug build:
  `adb -s 192.168.8.102:5555 shell run-as app.androidtv.mcpserver cat files/auth_token`.
- Debug (node dumps, `DumpReceiver` knobs, logcat): docs/guides/debugging.md.

## Current state
TV
- Xiaomi MiTV `MiTV-MOOQ0`, Android 10 / API 29, **192.168.8.102:5555**; this Mac's adb key works.
- "No route to host" = TV asleep: wake, retry. But if `nc -z 192.168.8.102 5555` works, Mac's adb server is blocked, not
  TV: `ANDROID_ADB_SERVER_PORT=5038 adb connect ...` starts another.
- Installed 2026-12-13: AskRemote build (frosted glass, relay URL, two input paths, "Allow full access"). `/apk` serves
  AskRemote build too.
- Fresh-user path: Downloader → ~~`remote-tv.wild-fire-burn.link/apk`~~ `askremote.app/apk` → install → pair → "Allow
  full access" → link AI app.
- Fresh install changed token: opencode (`~/.config/opencode/opencode.json`, outside repo) has new one, Claude Code's `tv`
  still old. Restart running MCP clients, they keep old connection.

Relay
- Live at ~~`https://remote-tv.wild-fire-burn.link`~~ `https://askremote.app` (old still works), deployed 2026-12-14.
  Migrations 0001-0004 applied. Real users, sign-up open: migrate before deploy, never clear D1/KV.
- Free 100 calls/day. Pro unlimited: PayPal since 2026-12-12 ($29/year, $3.99/month) or coupon
  (docs/architecture/subscriptions-proposal.md).
- Contact `support@askremote.app` live: Cloudflare Email Routing forwards to owner's Gmail. Receive only: replying from Gmail
  shows real address, sending not set up.
- IR remotes (Tuya) deployed, `TUYA_KEY_SECRET` set.
- Worked end to end before move to askremote.app: Claude (iPhone), Gemini web, ChatGPT web.
- Security review (docs/reports/relay-security-review.md): high findings fixed. Open: LAN endpoint plain HTTP with static
  token; AI, not human, answers purchase confirmations.
- Name "AskRemote" (was "TV MCP"): `src/pages/brand.ts`; TV screen in `MainActivity`.

Not verified yet
- TV: no-ADB path, "Allow full access", `tv_media` seek/skip, live suite since contract 0.3.0, new look of app's own screen
  (by eye; FLAG_SECURE blocks screenshots).
- askremote.app: new AI app connections, passkey sign-in. Existing Claude connection worked.
- PayPal: no live yearly purchase; one buyer's try refused by PayPal at approval, cause open. Live monthly purchase +
  webhook work; cancel verified in sandbox only.

## Next steps
1. Re-register Claude Code with new token, re-run live suite; try no-ADB path on TV.
2. Proposed: call log/history; LEFT/RIGHT Settings slider gap.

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
- Docs: each fact in one place (docs/README.md index); link, don't copy. Extremely concise: fragments over sentences, no
  filler. Plain words, no codes: decision ids only in decisions.md, finding ids only in security review, task ids only in
  live suite guide. Exceptions, full wording: `protocol/guide.md` (prompt; change = behaviour change), `docs/legal/`.
- Status (live, installed, untested, pending) goes only in "Current state" of this file, never in other docs;
  update it in the same change. Replace old status, don't append: git keeps history.
