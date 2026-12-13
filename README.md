# tv-mcp-server

An LLM agent that operates **Android TV / Google TV** the way a person with a remote would: you say what you want
("open YouTube and search for X"), it drives the TV. A sideloaded app on the TV is an MCP server that executes every
`tv_*` tool; the agent is any MCP client (Claude Code, Claude, ChatGPT, Gemini). Users bring their own model;
tv-mcp-server hosts no model.

## How it works

```
 Agent (MCP client)                                    TV = executor only
 ──────────────────                                    ──────────────────
 Claude Code on the Mac  ──MCP (Streamable HTTP)──►    Android TV MCP server (Java, sideloaded)
                            LAN, bearer token          snapshot, focus, select, key, type,
 Claude / ChatGPT / Gemini ──HTTPS, OAuth 2.1──► relay  launch, link, media, volume, wait,
 (web, phone)                (Cloudflare) ◄──wss──      screenshot + a safety floor
```

The server reads the screen through its AccessibilityService and, when USB debugging is on, reaches the TV's own
`adbd` for keys, screenshots, playback and its keyboard. Its safety floor refuses typing into password fields and
asks for confirmation before purchases, sign-in/out and settings changes. More: [architecture overview](docs/architecture/overview.md).

## Quick start

1. [Set up the TV](docs/getting-started/tv-setup.md): install the app, turn on its accessibility service,
   optionally USB debugging.
2. Connect a client: [Claude, ChatGPT or Gemini through the relay](docs/getting-started/connect-chat-apps.md), or
   [Claude Code on the LAN](docs/getting-started/connect-claude-code-lan.md).
3. Ask, for example, "open YouTube and search for lofi".

## Repository layout

| Path | Status | What |
|---|---|---|
| [`docs/`](docs/README.md) | | Documentation |
| [`protocol/`](protocol/README.md) | contract 0.3.1 | Language-neutral `tv_*` tool contract: MCP tool definitions (JSON Schema), the model's operating guide, examples, contract tests |
| [`design/`](docs/reference/design-language.md) | | The brand: colour and glass tokens, generated into each app |
| [`apps/androidtv-mcp-server/`](apps/androidtv-mcp-server/README.md) | all 16 tools | The on-TV MCP server (Java, no-Gradle `build.sh`) |
| [`apps/relay/`](apps/relay/README.md) | deployed | Cloudflare Worker relay (A25): chat apps drive a paired TV from anywhere |
| [`scripts/`](scripts/) | | `test.sh` (every offline suite), `live-suite.sh` (the live task suite on a real TV) |
| `apps/host/` | postponed (A20) | Python agent host + CLI + LAN web chat |
| `apps/ios/` | later | iOS app that becomes the host via a Swift port |

## Documentation

Start at the [docs index](docs/README.md): getting started, developer guides, reference (tool contract,
capabilities, device notes) and architecture (decisions, input paths, relay).

## Development

```
scripts/test.sh
```

Runs every offline suite: the protocol contract tests, the design token checks, the server's Java core tests on the Mac JVM and its contract
check against `protocol/`, and the relay's tests (Node, in workerd; `npm ci` on first run). No TV or API key is
needed. Exits non-zero on any failure.

Building and installing: [build and install](docs/guides/build-and-install.md). Live tests on a real TV:
[live task suite](docs/guides/live-task-suite.md).
