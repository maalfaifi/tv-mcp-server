# TVPilot architecture decisions (agreed 2026-12-06)

These are the decisions the owner made after reviewing `architecture-draft.md`. Where they differ from the
draft, **this file wins**. The draft stays as background reasoning.

## The shape of the product

```
 Clients (chat)                 Agent host = the brain                  TV = executor only
 ───────────────                ─────────────────────                   ──────────────────
 CLI on the Mac        ──►      Python agent on the Mac          ──MCP──►  TVPilot daemon (Java,
 LAN web chat page     ──►      (later: Swift port in the                  sideloaded on the TV)
 (later: iOS app)               iOS app)                                   tv_* tools run here
                                BYO OpenAI-compatible LLM
                                Safety policy lives here
```

Same split as dsh / dsh-browser: the harness runs the loop and the LLM; the browser extension never runs the
loop, it only executes tools. Users bring their own OpenAI-compatible model; TVPilot hosts no model.

## Decisions

| # | Decision | Notes |
|---|---|---|
| A1 | **Personal tool, built product-ready.** End state: anyone installs the iOS app, picks a TV on the LAN, plugs in their own LLM, and uses it. | Users: owner, other adults, kids, guests. |
| A2 | **Python core inspired by dsh, not built on dsh.** Copy the ideas (event log, steer/followup/cancel, fail-closed approvals, stable refs, change summaries), not the code. | |
| A3 | **The brain is the agent host.** Mac now. In the iOS product, the iPhone app becomes the host via a Swift port of the core, accepted. Keep tool and protocol contracts language-neutral (JSON Schema) so the port is mechanical. | iOS backgrounding accepted: tasks are short and the phone is in hand. |
| A4 | **Monorepo now**, laid out so `apps/ios` can be added later. Don't build anything for iOS yet. | |
| A5 | **The TV daemon is the product's core protocol: an MCP server on the TV.** It exposes `tv_*` tools over MCP Streamable HTTP on the LAN and is found via mDNS. Any MCP client can drive the TV. | No existing Android TV control protocol fits. |
| A6 | **The daemon executes every tool itself, including D-pad keys** (via its own local ADB on `localhost:5555` on this TV, plus AccessibilityService for tree, focus, click and text, and an IME for Arabic). The host needs no adb. | Design for this from day one. |
| A7 | **Build the daemon first.** No Mac-side ADB stand-in. The Python prototype is **frozen** as a working reference and test bed. | |
| A8 | **Restructure into the monorepo before daemon work starts**, to have solid ground. | Next step. |
| A9 | **Tool level: semantic tools plus raw keys**, a small closed set in Open-AutoGLM's style. The daemon does focus navigation on the device. | See the tool list below. |
| A10 | **Safety policy lives only in the agent host.** The daemon enforces no policy. | **Accepted risk:** any MCP client on the LAN can drive the TV with no purchase, settings or kids rules. Revisit before the product ships. |
| A11 | **App plugins are Python code** (prompt section, shortcut tools, screen classifiers, risk detectors, quirks). | Accepted: they'll need porting with the core (A3). |
| A12 | **Profiles / "Who's watching?"**: ask once, then remember. | |
| A13 | **Purchases are approved only by the owner.** Never auto-approved. | |
| A14 | **Blind OK presses** in apps with purchase flows (Prime, Netflix): one extra approval per task per app. | |
| A15 | **Kids and guests**: purchases and settings refused outright (never asked); kids are limited to an allowed-apps list. | |
| A16 | **Screenshots go to the user's LLM only when needed** (visual apps, weak tree), never on password/PIN screens, with a setting to turn vision off. | |
| A17 | **Mac phase UI**: CLI plus a LAN web chat page that uses the same client API the iOS app will use later. | |
| A18 | **Speed target**: under 15 s for "open YouTube and search for X". | |
| A19 | **The daemon is written in Java and built without Gradle** (aapt2 + javac + d8 + apksigner via `build.sh`), like the user's TV Helper app. | Reuses the existing toolchain (Homebrew openjdk@17, `~/Android/sdk-min`); Kotlin would need extra installs. No third-party libraries: Android's own `org.json` plus a small HTTP server on `ServerSocket`. Supersedes "Kotlin" in the draft. |

## Tool contract v0 (to be specified as JSON Schema)

Modeled on Open-AutoGLM's action set (`Launch, Tap, Type, Swipe, Back, Home, Long Press, Wait, Take_over`),
adapted to a D-pad TV. Element refs replace tap coordinates.

| Tool | Purpose |
|---|---|
| `tv_snapshot(region?, screenshot?)` | Foreground app, windows, focused element, focusable elements with stable refs, text fields, playback state; optional screenshot |
| `tv_focus(ref)` | Daemon moves focus to the element (accessibility focus, else on-device D-pad navigation) |
| `tv_select(ref?)` | Focus, then click or CENTER |
| `tv_key(key, times)` | Raw remote keys, for opaque apps (YouTube, Prime, Netflix) |
| `tv_type(text, ref?, mode, submit?)` | Unicode text, including Arabic, through the IME |
| `tv_launch(app)` / `tv_list_apps()` | Launch by package or alias; list launcher apps, preinstalled ones included |
| `tv_open_link(uri)` | Deep links (YouTube search, Netflix titles) |
| `tv_media(cmd)` / `tv_volume(cmd)` | Playback through MediaSession, volume |
| `tv_back()` / `tv_home()` | Navigation |
| `tv_wait_for(condition, timeout_s)` | `settled`, `playing`, `app:<pkg>`, `text:<s>` |
| `tv_screenshot(max_side?)` | Image, or `capture-blocked` / `black` |

Every action result carries a change summary. The host-only tools (`ask_user`, `finish`, `say`) belong to the
agent, not the daemon.

## Still open

- Exact MCP transport details: auth/pairing token (even with A10, the daemon needs to know who is paired),
  mDNS service name, how events (app changed, physical remote key) are pushed (MCP notifications).
- Verify on this TV: the daemon reaching its own adbd on `localhost:5555`, and whether YouTube/Prime expose a
  richer tree once an AccessibilityService is enabled. Both need a TV settings change: ask first.
- Remaining draft questions not covered: languages and dialects, voice, TV overlay, unattended tasks, log
  retention.
