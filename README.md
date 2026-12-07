# tv-mcp-server

An LLM agent that operates **Android TV / Google TV** the way a person with a remote would: you say what you
want ("open YouTube and search for X"), it drives the TV. Users bring their own model; tv-mcp-server hosts no model.

This is a monorepo. The agreed architecture is in
[`docs/architecture-decisions.md`](docs/architecture-decisions.md) (it wins over `docs/architecture-draft.md`).

## Architecture

The **TV** runs a sideloaded MCP server that exposes `tv_*` tools on the LAN and executes every one
of them on the device. The **agent** is any MCP client: it runs the loop and talks to the model.

```
 Milestone 1 (now)                                   TV = executor only
 ─────────────────                                   ──────────────────
 Claude Code on the Mac  ──MCP (Streamable HTTP)──►  Android TV MCP server (Java, sideloaded)
 (the agent: model, loop,      LAN, bearer token     snapshot, focus, select, key, type,
  per-call approval prompt)                          launch, link, media, volume, wait,
                                                     screenshot + a safety floor
```

- **Milestone 1** (decisions A20-A22): Claude Code connects straight to the server. There is no host of our
  own or prompt: the server's MCP `instructions` ([`protocol/guide.md`](protocol/guide.md)), tool descriptions and
  results are all the model gets. Claude Code's approval prompt is a second safety layer on top of the
  server's floor (no typing into password fields, confirmation before purchases, subscriptions,
  sign-in/out, account switches and settings changes).
- **Later:** `apps/host` (a Python agent host with CLI and LAN web chat, bring-your-own OpenAI-compatible LLM)
  is postponed; after it, a Swift port in an iOS app. The tool contract is language-neutral JSON Schema, so
  any of them talks to the same server.

The server reads the screen through its AccessibilityService and reaches the TV's own `adbd` on
`127.0.0.1:5555` (decision A6) for keys, screenshots, playback state, volume and its IME. That link is a
**requirement**: the TV needs network debugging on, and the owner accepts the server's key once on the TV.
Without it the server still reads the screen, launches apps, opens links and focuses/clicks where
accessibility allows, but `tv_key`, `tv_screenshot`, `tv_media` and `tv_volume` answer `permission-missing`;
the full list is in [protocol/README.md section 1.1](protocol/README.md#11-requirement-the-tvs-own-adbd-on-port-5555).

## Layout

| Path | Status | What |
|---|---|---|
| [`docs/`](docs/) | exists | Architecture decisions, the original draft, the app perception audit, the live task suite |
| [`protocol/`](protocol/README.md) | exists | Language-neutral `tv_*` tool contract: MCP tool definitions (JSON Schema), the model's operating guide, examples, contract tests |
| [`apps/androidtv-mcp-server/`](apps/androidtv-mcp-server/README.md) | exists, all stages done | The on-TV MCP server (Java, no-Gradle `build.sh`). Every `tv_*` tool is implemented: perception, launch and links, D-pad navigation, select, keys, screenshots, typing (accessibility set-text, else its own IME, Arabic included), media, volume, waits, plus the safety floor |
| [`apps/relay/`](apps/relay/README.md) | built, not deployed | Cloudflare Worker relay (A25): Claude on the phone drives a paired TV from anywhere. OAuth 2.1 MCP endpoint, passkey sign-in, TV pairing, one Durable Object per TV holding its WebSocket |
| [`scripts/`](scripts/) | exists | `test.sh` (every offline suite), `live-suite.sh` (the live task suite on a real TV) |
| `apps/host/` | postponed (A20) | Python agent host + CLI + LAN web chat |
| `apps/ios/` | later | iOS app that becomes the host via a Swift port |

## Use it with Claude Code

1. Build and install the server, start it, and enable its accessibility service: see
   [`apps/androidtv-mcp-server/README.md`](apps/androidtv-mcp-server/README.md). On first use the TV asks "Allow USB debugging?" for
   the server's own key: accept it with "Always allow" ticked.
2. Get the pairing token. The server's screen on the TV shows it, with the exact command below filled in. For
   development builds it is also readable over ADB:
   `adb shell run-as app.androidtv.mcpserver cat files/auth_token`. The **New token** button on that screen (press
   it twice) replaces it; every client must then register again.
3. Register the server once (keep the token out of the repo):

   ```
   claude mcp add --transport http tv http://<tv-ip>:8765/mcp --header "Authorization: Bearer <token>"
   ```

4. Ask Claude Code, for example "open YouTube and search for lofi". It starts with `tv_info` and works from the
   tool results.

## Tests

From the repo root:

```
scripts/test.sh
```

It runs every offline suite: the protocol contract tests, the server's Java core tests on the Mac JVM and
its contract check against `protocol/`, and the relay's tests (Node, in workerd; `npm ci` on first run). No TV or API key is needed. Exits non-zero on any failure.

The **live task suite** ([`docs/live-task-suite.md`](docs/live-task-suite.md)) runs ten real, harmless tasks on
the TV through Claude Code and the server alone, with the `tv` MCP server registered as above:

```
scripts/live-suite.sh            # all tasks
scripts/live-suite.sh T1 T9      # some of them
```

Results go to `build/live-suite/<timestamp>/` (not committed); judge each task from its final screen, and record
runs in the doc. Run 1 (2026-12-06) passed 8 of 10, including the milestone 1 exit test (T1).

## Docs

- [`docs/architecture-decisions.md`](docs/architecture-decisions.md): the agreed architecture and decisions
- [`protocol/README.md`](protocol/README.md): the `tv_*` tool contract (transport, auth, snapshot model, safety floor, errors, cancellation, time limits)
- [`apps/androidtv-mcp-server/README.md`](apps/androidtv-mcp-server/README.md): the Android TV MCP server: build, install, token, registering with Claude Code, measurements
- [`docs/live-task-suite.md`](docs/live-task-suite.md): the milestone 1 live tasks and their results
- [`docs/app-perception-audit.md`](docs/app-perception-audit.md): what real TV apps expose to perception
- [`docs/architecture-draft.md`](docs/architecture-draft.md): background reasoning (superseded where it differs)
