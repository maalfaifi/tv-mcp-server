# AskRemote

[![CodeQL](https://github.com/maalfaifi/tv-mcp-server/actions/workflows/codeql.yml/badge.svg?branch=main)](https://github.com/maalfaifi/tv-mcp-server/actions/workflows/codeql.yml)
[![Glama tool quality and endpoint health](https://glama.ai/mcp/connectors/app.askremote/ask-remote/badges/score.svg)](https://glama.ai/mcp/connectors/app.askremote/ask-remote)
[![MCP Trust Checker (TV tool manifest)](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fmaalfaifi%2Ftv-mcp-server%2Fbadges%2Ftrust.json)](https://github.com/maalfaifi/tv-mcp-server/actions/workflows/trust.yml)
[![M8ven Score](https://m8ven.ai/badge/mcp/maalfaifi/tv-mcp-server)](https://m8ven.ai/mcp/maalfaifi/tv-mcp-server?s=readme)

**Let Claude, ChatGPT or Gemini control your Android TV.** Ask in plain words, "play lofi on YouTube", "open Netflix",
"turn it down a bit", and the AI does it on your TV, the way you would with the remote.

https://github.com/user-attachments/assets/79ec7593-dc66-430c-b57b-390fe4bf01fc

[Website](https://askremote.app) · [Download the TV app](https://github.com/maalfaifi/tv-mcp-server/releases/latest) ·
[Set up the TV](docs/getting-started/tv-setup.md)

## Get started

1. **Install the TV app.** On the TV, open the Downloader app and enter `askremote.app/apk`, or download the APK from
   [Releases](https://github.com/maalfaifi/tv-mcp-server/releases/latest). [Full TV setup](docs/getting-started/tv-setup.md).
2. **Connect your AI.**
   - **Claude, ChatGPT or Gemini** (phone or web): pair the TV at [askremote.app](https://askremote.app) and add it as a
     connector. [How](docs/getting-started/connect-chat-apps.md).
   - **Claude Code** on the same network: connect straight to the TV, no account needed.
     [How](docs/getting-started/connect-claude-code-lan.md).
3. **Ask.** "Open YouTube and search for lofi."

askremote.app is free for everyday use (a daily limit), with a paid plan for unlimited use: [pricing](https://askremote.app/pricing).
Prefer to run everything yourself? [Deploy your own relay](docs/guides/deploy-relay.md).

## What it can do

- See what's on screen: apps, menus, rows, focused item, playback.
- Move, select, type, press remote keys, go back or home.
- Launch apps, open links, control playback and volume, take screenshots.

Full list: 16 `tv_*` tools, [protocol](protocol/README.md). Works best on apps with a readable layout; in others, such as
YouTube, the AI works from screenshots. What needs USB debugging: [capabilities](docs/reference/capabilities.md).

## Safety and privacy

- **Asks first.** Purchases, rentals, subscriptions, signing in or out and settings changes need confirmation.
- **Never types passwords.**
- **Your TV, your model.** The TV app only carries out commands; the AI runs in your own Claude, ChatGPT or Gemini.
- Relay privacy: [privacy policy](https://askremote.app/privacy).

Tested on a Xiaomi (Android 10) and a TCL (Android 12). Other Android TV / Google TV devices should work; reports welcome.

## How it works

```
 Your AI (MCP client)                                  Your TV
 ────────────────────                                  ───────
 Claude Code on your network ──MCP over HTTP──►        AskRemote TV app (MCP server)
                                                        reads the screen, presses keys,
 Claude / ChatGPT / Gemini ──HTTPS──► askremote.app      types, launches apps
 (phone, web)                          relay ◄──wss──── (TV connects out)
```

The TV app is an [MCP](https://modelcontextprotocol.io) server. It reads the screen through Android's accessibility
service and, if you allow it, uses the TV's own debugging connection for playback details, seeking, every remote key and, before Android 11, screenshots.
[Architecture](docs/architecture/overview.md).

## Repository

| Path | What |
|---|---|
| [`apps/androidtv-mcp-server/`](apps/androidtv-mcp-server/README.md) | TV app (Java) |
| [`apps/relay/`](apps/relay/README.md) | Relay for chat apps (Cloudflare Worker, TypeScript) |
| [`protocol/`](protocol/README.md) | `tv_*` tool contract and the guide models read |
| [`design/`](docs/reference/design-language.md) | Brand colours and tokens |
| [`docs/`](docs/README.md) | All docs |

## Development

```
scripts/test.sh
```

Runs every offline test suite; no TV or API key needed. [Build and install](docs/guides/build-and-install.md),
[live tests on a TV](docs/guides/live-task-suite.md).

## Security

Found a vulnerability? Email `support@askremote.app` instead of opening a public issue.

## License

MIT, see [LICENSE](LICENSE).
