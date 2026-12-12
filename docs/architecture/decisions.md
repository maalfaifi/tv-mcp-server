# Architecture decisions

The decisions A1-A25 the owner agreed (2026-12-06 onward) after reviewing the
[draft](archive/architecture-draft.md). Where they differ from the draft, **this file wins**. The draft stays as background reasoning.

## The shape of the product

```
 Clients (chat)                 Agent host = the brain                  TV = executor only
 ───────────────                ─────────────────────                   ──────────────────
 CLI on the Mac        ──►      Python agent on the Mac          ──MCP──►  Android TV MCP server (Java,
 LAN web chat page     ──►      (later: Swift port in the                  sideloaded on the TV)
 (later: iOS app)               iOS app)                                   tv_* tools run here
                                BYO OpenAI-compatible LLM
                                Safety policy lives here
```

Same split as dsh / dsh-browser: the harness runs the loop and the LLM; the browser extension never runs the
loop, it only executes tools. Users bring their own OpenAI-compatible model; tv-mcp-server hosts no model.

## Milestone 1 (revised 2026-12-06): Android TV MCP server + Claude Code as the agent

Our own agent host (`apps/host`) is **postponed** until Claude Code as the agent falls short somewhere, or the
bring-your-own-model product is wanted. For milestone 1 the brain is **Claude Code on the Mac**, connected straight
to the server over MCP. **Exit test:** from Claude Code on the Mac, "open YouTube and search for lofi" works through
the server alone.

Order of work: protocol, then the server, then **connect Claude Code and run the live task suite** (this replaces
"build apps/host" as the step after the server). The phone (Claude on the iPhone through a relay, A25) is a later, separate step.
Decisions A20-A23 below record the changes; A10 and A17 are superseded.

**Status (2026-12-07):** the server is complete (all 16 tools, [server README](../../apps/androidtv-mcp-server/README.md)). The exit test passed
on 2026-12-06 with Claude Code headless (`claude -p`, live task T1), and live suite run 1 passed 8 of 10
([live suite results](../reports/live-suite-results.md)). `apps/host` stays postponed.

## Decisions

| # | Decision | Notes |
|---|---|---|
| A1 | **Personal tool, built product-ready.** End state: anyone installs the iOS app, picks a TV on the LAN, plugs in their own LLM, and uses it. | Users: owner, other adults, kids, guests. |
| A2 | **Python core inspired by dsh, not built on dsh.** Copy the ideas (event log, steer/followup/cancel, fail-closed approvals, stable refs, change summaries), not the code. | |
| A3 | **The brain is the agent host.** Mac now. In the iOS product, the iPhone app becomes the host via a Swift port of the core, accepted. Keep tool and protocol contracts language-neutral (JSON Schema) so the port is mechanical. | iOS backgrounding accepted: tasks are short and the phone is in hand. |
| A4 | **Monorepo now**, laid out so `apps/ios` can be added later. Don't build anything for iOS yet. | |
| A5 | **The server on the TV is the product's core protocol: an MCP server on the TV.** It exposes `tv_*` tools over MCP Streamable HTTP on the LAN and is found via mDNS. Any MCP client can drive the TV. | No existing Android TV control protocol fits. |
| A6 | **The server executes every tool itself, including D-pad keys** (via its own local ADB on `localhost:5555` on this TV, plus AccessibilityService for tree, focus, click and text, and an IME for Arabic). The host needs no adb. | Design for this from day one. |
| A7 | **Build the server first.** No Mac-side ADB stand-in. The Python prototype was the working reference and test bed until it was removed (A24). | |
| A8 | **Restructure into the monorepo before server work starts**, to have solid ground. | Done. |
| A9 | **Tool level: semantic tools plus raw keys**, a small closed set in Open-AutoGLM's style. The server does focus navigation on the device. | See the tool list below. |
| A10 | ~~Safety policy lives only in the agent host.~~ **Superseded by A21.** | With no host of our own in milestone 1, nothing else would enforce it. |
| A11 | **App plugins are Python code** (prompt section, shortcut tools, screen classifiers, risk detectors, quirks). | Accepted: they'll need porting with the core (A3). |
| A12 | **Profiles / "Who's watching?"**: ask once, then remember. | |
| A13 | **Purchases are approved only by the owner.** Never auto-approved. | |
| A14 | ~~Blind OK presses need an extra approval.~~ **Dropped by the owner.** Presses in opaque apps are not classified; the model checks screenshots and Claude Code asks per tool call. | |
| A15 | **Kids and guests**: purchases and settings refused outright (never asked); kids are limited to an allowed-apps list. | |
| A16 | **Screenshots go to the user's LLM only when needed** (visual apps, weak tree), never on password/PIN screens, with a setting to turn vision off. | |
| A17 | ~~Mac phase UI: CLI plus a LAN web chat page.~~ **Superseded by A20:** Claude Code is the UI in milestone 1. | The LAN web chat returns with `apps/host`. |
| A18 | **Speed target**: under 15 s for "open YouTube and search for X". | |
| A19 | **The server is written in Java and built without Gradle** (aapt2 + javac + d8 + apksigner via `build.sh`), like the user's TV Helper app. | Reuses the existing toolchain (Homebrew openjdk@17, `~/Android/sdk-min`); Kotlin would need extra installs. No third-party libraries: Android's own `org.json` plus a small HTTP server on `ServerSocket`. Supersedes "Kotlin" in the draft. |
| A20 | **Milestone 1 agent = Claude Code.** `apps/host` postponed (see Milestone 1 above). | Claude Code also asks before each tool call by default: a second safety layer. |
| A21 | **A safety floor lives in the server** (reverses A10). It refuses typing into password/PIN fields and refuses POWER/SLEEP. For presses that look like a purchase, subscription/trial, sign-in/out, account switch or settings change, it returns a `needs-confirmation` error. The agent asks the user, then calls the same tool again with `confirmed: true`. Before acting on that, the server re-checks the screen. | A floor, not a full policy engine. Kids/guest rules (A15) wait for the host. |
| A22 | **Pairing token, simple to set.** The server shows a token; the user registers it once: `claude mcp add --transport http tv http://192.168.8.102:8765/mcp --header "Authorization: Bearer <token>"`. | The token lives in an env var or Claude's config, never in the repo. |
 | A23 | **Tool descriptions are the system prompt.** Without a prompt of our own, everything the model knows comes from tool descriptions, results and the MCP `instructions` string. A `tv_guide` tool and the `initialize` instructions serve the same text (`protocol/guide.md`): refs, Google TV quirks (row first; fixed-focus carousels), screenshot-only apps, Netflix is blind, read the change summary after every action, and the confirmation flow. | Screenshots: MCP image content, small JPEGs. |
| A24 | **Names (2026-12-07).** Contract 0.3.0 gives tools bare wire names because MCP clients add the registered server name (`tv`): the model sees `tv_snapshot`, not `tv_tv_snapshot`. The guide, the tool descriptions and the docs keep the `tv_` spelling; the server never adds a client's prefix itself. The server on the TV is no longer called by its old name. The application id is `app.androidtv.mcpserver`. The old product name is dropped from the repo (repository `tv-mcp-server`), and the Python prototype is removed. The monorepo layout stays: `apps/androidtv-mcp-server` and `protocol/`. | The 0.3.0 build is installed on the TV (2026-12-07, with the owner's OK); the previous app was uninstalled. |
| A25 | **Remote relay (proposed 2026-12-07; built and deployed 2026-12-07).** Claude on the phone reaches the TV from anywhere through a Cloudflare Worker (OAuth 2.1 for Claude connectors) and one Durable Object per TV holding a WebSocket the TV opens outward. TVs pair to an account with an RFC 8628 device grant (QR + code on the TV), separate from Claude's sign-in. The relay forwards the TV contract unchanged plus a `tv` argument and `list_tvs`. LAN mode (A22) stays. Design: [remote-relay.md](remote-relay.md). | Replaces "claude.ai through a tunnel" (Milestone 1). Upstash Pub/Sub rejected (lost commands while reconnecting). |
| A26 | **IR remotes through the relay (2026-12-12, proposed).** A user who links a Tuya (Smart Life) cloud project gets relay tools that press keys of their IR hub's remotes: the TV's power when it is off, a satellite receiver, the air conditioner. The relay calls Tuya's cloud itself (signed requests, `src/tuya.ts`); the TV app is not involved and the TV contract is unchanged. The Access Secret is stored sealed with AES-GCM under the Worker secret `TUYA_KEY_SECRET`; without it the feature is off. Tools are listed only to linked accounts. Learned keys are sent as learned codes, library keys by key id, air conditioners by whole state. | LAN mode does not get these tools. Tuya's free cloud trial must be renewed by the user. |

## Tool contract v0 (to be specified as JSON Schema)

Modeled on Open-AutoGLM's action set (`Launch, Tap, Type, Swipe, Back, Home, Long Press, Wait, Take_over`),
adapted to a D-pad TV. Element refs replace tap coordinates.

| Tool | Purpose |
|---|---|
| `tv_snapshot(region?, screenshot?)` | Foreground app, windows, focused element, focusable elements with stable refs, text fields, playback state; optional screenshot |
| `tv_focus(ref)` | Server moves focus to the element (accessibility focus, else on-device D-pad navigation) |
| `tv_select(ref?)` | Focus, then click or CENTER |
| `tv_key(key, times)` | Raw remote keys, for opaque apps (YouTube, Prime, Netflix) |
| `tv_type(text, ref?, mode, submit?)` | Unicode text, including Arabic, through the IME |
| `tv_launch(app)` / `tv_list_apps()` | Launch by package or alias; list launcher apps, preinstalled ones included |
| `tv_open_link(uri)` | Deep links (YouTube search, Netflix titles) |
| `tv_media(cmd)` / `tv_volume(cmd)` | Playback through MediaSession, volume |
| `tv_back()` / `tv_home()` | Navigation |
| `tv_wait_for(condition, timeout_s)` | `settled`, `playing`, `app:<pkg>`, `text:<s>` |
| `tv_screenshot(max_side?)` | Image, or `capture-blocked` / `black` |

The final contract is [`protocol/`](../../protocol/README.md) (contract 0.1.0); it differs in details, e.g.
`tv_wait_for` takes `condition` + `value` (plus `text_gone`, `paused`, `ime_shown`, `ime_hidden`), and `tv_type`
tries accessibility set-text before the IME.

Every action result carries a change summary. Also `tv_guide()` (A23), and an optional `confirmed` input on
commit-capable tools (A21). The host-only tools (`ask_user`, `finish`, `say`) belong to the agent, not the
server; in milestone 1, Claude Code provides them.

## Still open

- How events (app changed, physical remote key) are pushed: planned as contract 0.2 (protocol/README.md
  section 11), not built.
- Remaining draft questions not covered: languages and dialects, voice, TV overlay, unattended tasks, log
  retention.

Resolved:
- Auth/pairing token: a bearer token shown on the TV, **New token** to replace it (protocol/README.md section 5).
- mDNS service name: `_tvmcp._tcp` (protocol/README.md section 4; `android/Discovery`).
- The server reaching its own adbd on `127.0.0.1:5555`: verified on the TV, owner allowed the key on 2026-12-06
  (stage 3a, [server internals](../reference/server-internals.md#local-adb-link)).
- YouTube/Prime with an AccessibilityService enabled: no richer tree ([app perception audit](../reports/app-perception-audit.md), 2026-12-06
  section).
