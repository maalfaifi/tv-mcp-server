# tv-mcp-server

LLM agent operates **Android TV / Google TV** like a person with a remote: "open YouTube and search for X". Sideloaded
TV app = MCP server running every `tv_*` tool. Agent = any MCP client (Claude Code, Claude, ChatGPT, Gemini). Bring your
own model; none hosted here.

## How it works

```
 Agent (MCP client)                                    TV = executor only
 ──────────────────                                    ──────────────────
 Claude Code on the Mac  ──MCP (Streamable HTTP)──►    Android TV MCP server (Java, sideloaded)
                            LAN, bearer token          snapshot, focus, select, key, type,
 Claude / ChatGPT / Gemini ──HTTPS, OAuth 2.1──► relay  launch, link, media, volume, wait,
 (web, phone)                (Cloudflare) ◄──wss──      screenshot + a safety floor
```

Reads screen through AccessibilityService. With USB debugging on, uses TV's own `adbd` for keys, screenshots, playback,
its keyboard. Safety floor: refuses password typing; asks before purchases, sign-in/out, settings changes.
[Architecture overview](docs/architecture/overview.md).

## Quick start

1. [Set up the TV](docs/getting-started/tv-setup.md): install app, accessibility on, USB debugging optional.
2. Connect: [Claude, ChatGPT or Gemini](docs/getting-started/connect-chat-apps.md) (relay) or
   [Claude Code](docs/getting-started/connect-claude-code-lan.md) (LAN).
3. Ask: "open YouTube and search for lofi".

## Repository layout

| Path | What |
|---|---|
| [`docs/`](docs/README.md) | Docs index |
| [`protocol/`](protocol/README.md) | `tv_*` tool contract: JSON Schema, model's guide, examples, tests |
| [`design/`](docs/reference/design-language.md) | Brand: colour + glass tokens, generated into each app |
| [`apps/androidtv-mcp-server/`](apps/androidtv-mcp-server/README.md) | TV server, all 16 tools (Java, no-Gradle `build.sh`) |
| [`apps/relay/`](apps/relay/README.md) | Cloudflare Worker relay: chat apps drive paired TV from anywhere |
| [`scripts/`](scripts/) | `test.sh` (offline suites), `live-suite.sh` (real TV) |

Not built: `apps/host/` (own agent host, postponed), `apps/ios/` (later).

## Development

```
scripts/test.sh
```

All offline suites: contract, design tokens, server Java core (Mac JVM), relay (Node, workerd; `npm ci` first run). No TV
or API key needed. Non-zero exit on failure.

[Build and install](docs/guides/build-and-install.md). [Live tests on a TV](docs/guides/live-task-suite.md).
