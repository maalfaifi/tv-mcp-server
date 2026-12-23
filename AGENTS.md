# tv-mcp-server: context for coding agents

Be extremely concise in all messages and commits. Use subagents only when the user asks.

## What this is
LLM agent operates Android TV, style of Z.ai's Open-AutoGLM. Monorepo. Sideloaded MCP server on TV executes every `tv_*`
tool; agent = any MCP client (Claude Code on LAN; Claude, ChatGPT, Gemini through relay).

## Where things are
- Docs index: docs/README.md. Overview: docs/architecture/overview.md. Decisions: docs/architecture/decisions.md.
- Words: "accessibility path" (default) and "ADB path" (needs USB debugging); "TV server" = the app; "relay".
- `protocol/`: `tv_*` contract: JSON Schema tools, spec protocol/README.md, relay wire protocol/relay.md. Wire names bare
  (`snapshot`); text for models/humans says `tv_snapshot`. `protocol/guide.md` = prompt served to models (keep path).
  `python3 protocol/bundle.py` emits served tools/list.
- `design/`: brand tokens, only source of colours. `python3 design/generate.py` writes each app's copy. Rules:
  docs/reference/design-language.md.
- `apps/androidtv-mcp-server/`: TV server, `app.androidtv.mcpserver`, Java no-Gradle. `core/` pure Java, JVM tests
  (`core/relay/` relay client); `android/`; ADB only in `*/legacy/` packages (`ArchitectureTest`). README there.
  - How it works: docs/reference/server-internals.md.
  - ADB vs accessibility (`core/Platform`): docs/architecture/input-paths.md, docs/reference/capabilities.md.
  - Setup on the server's own screen (accessibility, then optional USB debugging; `core/legacy/AdbSetup`): the
    owner does it by hand in Settings. Never MCP/relay, never presses anything itself.
- `apps/relay/`: Cloudflare Worker, TypeScript. `npm test`, `npm run deploy` there.
- TV timings, quirks: docs/reference/device-notes.md.

## Build, test, install
- Tests: `scripts/test.sh` from repo root (protocol, design, Java, contract, relay).
- Token cost: `scripts/count-tokens.py` (after the Java tests).
- Live suite (uses TV): `scripts/live-suite.sh [T1 ...]`, docs/guides/live-task-suite.md.
- Build: `apps/androidtv-mcp-server/build.sh`; `TVMCP_RELAY_URL=<relay>` for relay; `TVMCP_DEBUG=1` → debuggable APK.
  docs/guides/build-and-install.md.
- Install/start/debug: docs/guides/build-and-install.md, docs/guides/debugging.md. `TV=<tv-ip>:5555`.

## Local state
Owner's device, deployment and status: `CLAUDE.local.md` (gitignored), read if present. Status (live, installed,
untested, next steps) goes only there; replace old status, don't append.

## Cautions
- Never buy, rent, subscribe or sign out on the TV without the user's explicit OK (`core/SafetyFloor` enforces it).
- Ask before changing TV system settings beyond enabling debugging, installing, enabling an accessibility service or
  connecting the server to local ADB.
- Relay has real users: migrate before deploy, never clear D1/KV.

## Working style
- Small, verified commits: one change per commit, `scripts/test.sh` green at every commit.
- No-Gradle `build.sh`: JDK 17, Android build-tools 34, platform 34 `android.jar` (paths: `build.sh` header).
- Never reinstall toolchains that already exist.
- Docs: each fact in one place (docs/README.md index); link, don't copy. Fragments over sentences, no filler, plain
  words. Describe only today's state: no history, no finished plans (git has them). Decision ids only in decisions.md,
  task ids only in live suite guide. Exception, full wording: `protocol/guide.md` (prompt; change = behaviour change).
  `docs/legal/`, `docs/reports/` are local only: never link or commit them.

## Releases
- Version V from `protocol/VERSION`. Run `scripts/test.sh`, build the signed release with
  `TVMCP_RELAY_URL=https://askremote.app`, verify version and signer against the last release.
- Open a PR, check CI, merge, sync `main`, delete the local and remote feature branch. Tag the merged commit
  `vV`. Follow [relay deployment](docs/guides/deploy-relay.md) when deploying. Verify the public APK matches
  the signed build byte for byte.
- GitHub title `AskRemote V`, asset `askremote-V.apk`. Follow [v0.3.2](https://github.com/maalfaifi/tv-mcp-server/releases/tag/v0.3.2)
  in this order, replacing V and computing both hashes from the release artifact.
  1. AskRemote TV app (Android TV / Google TV), contract V. Same build as https://askremote.app/apk.
  2. **What’s new** — short user-facing changes and any upgrade steps.
  3. **Install** — Downloader on TV, `askremote.app/apk` or the attached APK, install and pair.
  4. **Verify the download** — separate SHA-256 bullets for the named APK and signing certificate.
     Include `shasum -a 256 askremote-V.apk`, `apksigner verify --print-certs askremote-V.apk` and the
     same-certificate update requirement.
- Verify the published tag, notes and asset digest. Replace release status in `CLAUDE.local.md`.
