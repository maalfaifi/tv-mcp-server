# Architecture overview

How the pieces fit: the TV executes, any MCP client is the agent. The agreed decisions are in
[decisions](decisions.md); the superseded first draft is in the [archive](archive/architecture-draft.md).

## Shape

The **TV** runs a sideloaded MCP server that exposes `tv_*` tools and executes every one of them on the device. The
**agent** is any MCP client: it runs the loop and talks to the model. Users bring their own model; tv-mcp-server
hosts no model.

```
 Agent (MCP client)                                    TV = executor only
 ──────────────────                                    ──────────────────
 Claude Code on the Mac  ──MCP (Streamable HTTP)──►    Android TV MCP server (Java, sideloaded)
                            LAN, bearer token          snapshot, focus, select, key, type,
 Claude / ChatGPT / Gemini ──HTTPS, OAuth 2.1──► relay  launch, link, media, volume, wait,
 (web, phone)                (Cloudflare) ◄──wss──      screenshot + a safety floor
```

- **LAN** (decision A22): Claude Code connects straight to `http://<tv-ip>:8765/mcp` with the token the TV shows.
- **Remote relay** (A25): the TV opens an outbound WebSocket to a Cloudflare Worker; chat apps add the relay's
  `/mcp` as a custom connector. Design: [remote relay](remote-relay.md).

## No prompt of our own

There is no host and no prompt of ours (A20-A23). The server's MCP `instructions`
([`protocol/guide.md`](../../protocol/guide.md)), tool descriptions and results are all the model gets. The client's
own approval prompt (Claude Code asks before each tool call) is a second safety layer on top of the server's
**safety floor** (A21): no typing into password fields, no POWER/SLEEP, and a confirmation before purchases,
subscriptions, sign-in/out, account switches and settings changes.

## Inside the server

- **Perception**: its AccessibilityService reads every interactive window; the core turns nodes into a snapshot
  with refs, rows, focus and a perception grade, and every action returns a change summary.
- **Input**: keys, screenshots, playback state, volume and its own IME go over the TV's own `adbd` on
  `127.0.0.1:5555` (A6) when that link is up, else over accessibility and AudioManager: [input paths](input-paths.md).
- **Navigation**: `tv_focus`/`tv_select` move focus on the device (accessibility focus, else a predicted D-pad path,
  else stepped presses), so the model acts by ref and never counts arrow presses.

Details per area: [server internals](../reference/server-internals.md). Wire contract:
[protocol/README.md](../../protocol/README.md).

## Components

| Component | Where | Notes |
|---|---|---|
| Tool contract | [`protocol/`](../../protocol/README.md) | version in [`VERSION`](../../protocol/VERSION) |
| Android TV MCP server | [`apps/androidtv-mcp-server/`](../../apps/androidtv-mcp-server/README.md) | all 16 tools |
| Remote relay | [`apps/relay/`](../../apps/relay/README.md) | Cloudflare Worker |
| Agent host (Python, CLI, LAN web chat, bring-your-own OpenAI-compatible LLM) | `apps/host/` | postponed (A20) |
| iOS app (host via a Swift port) | `apps/ios/` | later |

The contract is language-neutral JSON Schema, so any of these clients talks to the same server.
