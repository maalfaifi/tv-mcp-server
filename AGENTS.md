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
- Tests: `scripts/test.sh` from the repo root (protocol, design, Java, contract, relay). Server alone: `apps/androidtv-mcp-server/test.sh`.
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
TV
- Xiaomi MiTV `MiTV-MOOQ0`, Android 10 / API 29, at **192.168.8.102:5555**; this Mac's adb key works. "No route to
  host" = TV asleep: wake it, retry. If `nc -z 192.168.8.102 5555` works while `adb connect` says that, the Mac's adb
  server is blocked, not the TV: `ANDROID_ADB_SERVER_PORT=5038 adb connect ...` starts another.
- Installed 2026-12-13: the AskRemote build (frosted glass, relay URL, two input paths, "Allow full access"); `/apk`
  serves the AskRemote build too.
- Fresh-user path: Downloader → ~~`remote-tv.wild-fire-burn.link/apk`~~ `askremote.app/apk` → install → pair →
  "Allow full access" → link an AI app.
- A fresh install changed the token: opencode's config (`~/.config/opencode/opencode.json`, outside the repo)
  has the new one; Claude Code's `tv` registration still has the old one. Running MCP clients keep their old
  connection: restart them.

Relay
- Live at ~~`https://remote-tv.wild-fire-burn.link`~~ `https://askremote.app` (old one still works), deployed
  2026-12-13. Real users, sign-up open: migrate before deploy, never clear D1/KV. Migrations 0001-0004 applied.
- Free 100 calls/day. Pro unlimited, on sale since 2026-12-12 ($29/year, $3.99/month, PayPal) or by coupon
  (docs/architecture/subscriptions-proposal.md).
- IR remotes (A26) deployed, `TUYA_KEY_SECRET` set.
- Worked end to end before the move to askremote.app: Claude (iPhone), Gemini web, ChatGPT web.
- Security review (docs/reports/relay-security-review.md): H1-H4, M1-M2 fixed; M3-M4 open.
- Product name "AskRemote" (was "TV MCP"): `src/pages/brand.ts`; TV screen in `MainActivity`.

Not verified yet
- On the TV: the no-ADB path, "Allow full access", `tv_media` seek/skip, the live suite since contract 0.3.0, the new
  look of the app's own screen (by eye: FLAG_SECURE blocks screenshots).
- On askremote.app: new AI app connections and passkey sign-in. An existing Claude connection worked.
- PayPal: no live yearly purchase yet; one buyer's try was refused by PayPal at approval, cause open. Live monthly
  purchase and its webhook work; cancel verified in the sandbox only.

## Next steps
1. Re-register Claude Code with the new token, re-run the live suite; try the no-ADB path on the TV.
2. Proposed: a call log/history of tool calls; the LEFT/RIGHT Settings slider gap. `apps/host` stays postponed (A20).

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
- Status (live, installed, untested, pending) goes only in "Current state" of this file, never in other docs;
  update it in the same change. Replace old status, don't append: git keeps history.
