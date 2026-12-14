# Architecture overview

TV executes, any MCP client is the agent. Why: [decisions](decisions.md). Old draft: [archive](archive/architecture-draft.md).

## Shape

```
 Agent (MCP client)                                    TV = executor only
 ──────────────────                                    ──────────────────
 Claude Code on the Mac  ──MCP (Streamable HTTP)──►    Android TV MCP server (Java, sideloaded)
                            LAN, bearer token          snapshot, focus, select, key, type,
 Claude / ChatGPT / Gemini ──HTTPS, OAuth 2.1──► relay  launch, link, media, volume, wait,
 (web, phone)                (Cloudflare) ◄──wss──      screenshot + a safety floor
```

- Agent runs loop, talks to model. Users bring own model; we host none.
- **LAN**: Claude Code → `http://<tv-ip>:8765/mcp`, token from TV.
- **Relay**: TV opens outbound WebSocket to Cloudflare Worker; chat apps add relay's `/mcp` as connector.
  [Design](remote-relay.md).

## No prompt of our own

Model gets only [`protocol/guide.md`](../../protocol/guide.md) (MCP `instructions`), tool descriptions, results.

Two safety layers: server's **safety floor** (no password typing, no POWER/SLEEP, confirmation before purchases,
subscriptions, sign-in/out, account switches, settings changes) + client's own approval prompt.

## Inside the server

- **Perception**: AccessibilityService reads every interactive window → snapshot with refs, rows, focus, perception
  grade. Every action returns change summary.
- **Input**: TV's own `adbd` (`127.0.0.1:5555`) when link up, else accessibility + AudioManager:
  [input paths](input-paths.md).
- **Navigation**: `tv_focus`/`tv_select` move focus on device (`ACTION_FOCUS`, else predicted D-pad path, else
  stepped presses). Model acts by ref, never counts arrows.

More: [server internals](../reference/server-internals.md), [tool contract](../../protocol/README.md).

## Components

| Component | Where | Notes |
|---|---|---|
| Tool contract | [`protocol/`](../../protocol/README.md) | JSON Schema, language-neutral; [`VERSION`](../../protocol/VERSION) |
| TV server | [`apps/androidtv-mcp-server/`](../../apps/androidtv-mcp-server/README.md) | all 16 tools |
| Relay | [`apps/relay/`](../../apps/relay/README.md) | Cloudflare Worker |
| Agent host (Python, CLI, LAN web chat, own LLM) | `apps/host/` | postponed, doesn't exist |
| iOS app (host, Swift port) | `apps/ios/` | later, doesn't exist |
