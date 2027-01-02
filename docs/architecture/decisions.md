# Architecture decisions

What owner agreed, and why. Product as built: [overview](overview.md).

Add one only if hard to reverse + surprising later + real trade-off. Say why. Ids (`A1`...) only for source comments;
docs use plain words. Never reuse an id. Retired: A7, A8, A10, A17.

## In force

**Product**
- Personal tool, built product-ready: anyone installs, picks TV, brings own LLM. Users: owner, adults, kids, guests. (A1)
- One repo for contract, TV server and relay. (A4)
- The agent is any MCP client; we build no host of our own ([deferred](#deferred)). (A20)
- Target: "open YouTube and search for X" under 15 s. (A18)
- Names: server `app.androidtv.mcpserver`, repo `tv-mcp-server`. Bare wire names (`snapshot`): clients add prefix `tv`,
  else `tv_tv_snapshot`. Docs and tool descriptions write `tv_`. (A24)

**Server on the TV**
- MCP server runs on TV, Streamable HTTP, found by mDNS, any MCP client drives it. No existing Android TV protocol
  fits. (A5)
- Server executes everything itself, keys included; client needs no adb. Its ways: AccessibilityService, plus own local
  ADB link where the owner allows it. (A6)
- No ADB is the default. Tools depend on one interface, `core/Platform`; all ADB code sits in `legacy/` packages and
  wraps the standard platform, so it can be deleted without touching a tool. ADB stays optional on every Android
  version, so TVs that use it lose nothing. Rejected: no ADB at all on Android 13+: its owners would lose seeking and
  playback details. [Input paths](input-paths.md). (A28)
- Without ADB the accessibility service is the only permission. So playback there is what Android tells any app: something
  plays audio, or not; no paused state, title, position or seeking. Rejected by owner: notification access, the only other
  way to media sessions, as a second permission that also exposes notifications. (A30)
- Semantic tools + raw keys, small closed set, like Open-AutoGLM. Focus navigation on device. (A9)
- Java, no Gradle, no third-party libraries. Reuses existing toolchain; Kotlin needs extra installs. (A19)
- No prompt of ours: tool descriptions, results, `protocol/guide.md` (MCP `instructions`, `tv_guide`) are all the model
  gets. (A23)
- Models read text; a success sends `structuredContent` only to a program that asks: Claude Code and Codex give the model
  only `structuredContent` when there is one, Gemini CLI only the text (checked 2026-12-23). Rejected: slimmer
  `structuredContent` (still replaces the text and its untrusted wrapper), dropping it for good (programs and the
  contract tests read it). Tool descriptions stay nearly whole: Glama grades them. Cost: `scripts/count-tokens.py`. (A31)
- Edge glow follows tool calls: on while one runs, off 30 s after the last. No client action, no id, nothing in the
  contract. Rejected: tools with which the model reports a task's start and end: at least two extra calls per request,
  against Free's daily limit too, and models forgot them. (A29)
- LAN pairing: TV shows token, user registers once with `claude mcp add`. Token in env var or Claude's config, never in
  repo. (A22)

**Safety**
- Floor lives in server, since no host of ours. Refuses password/PIN typing, POWER/SLEEP. Purchase, subscription,
  sign-in/out, account switch, settings → `needs-confirmation`; agent asks user, retries with `confirmed: true`, server
  re-checks screen. Floor, not policy engine. (A21)
- Purchases: owner approves, never automatic. (A13)
- Blind presses in opaque apps not classified: model checks screenshots, client asks per call. A relay script is one
  call for many presses, so it makes none where the screen is unreadable. (A14)
- "Who's watching?": always the user's choice, asked every time. (A12)
- Screenshots go to the user's LLM only when needed (visual app, weak tree). (A16)

**Relay**
- Chat apps reach TV through Cloudflare Worker (OAuth 2.1) + one Durable Object per TV holding a WebSocket TV opens
  outward. TV pairs to account by code/QR, separate from AI app sign-in. Same contract, plus `tv` argument and
  `list_tvs`. LAN stays. Rejected: Upstash Pub/Sub (loses commands while the TV reconnects), `cloudflared` tunnel (needs
  an always-on computer), port forwarding (exposes the plain-HTTP server). [Design](remote-relay.md). (A25)
- IR remotes: user links Tuya (Smart Life) project → relay tools press IR hub keys (TV power when off, satellite box,
  AC). Relay calls Tuya itself; TV app and contract untouched. Access Secret sealed, AES-GCM with `TUYA_KEY_SECRET`;
  unset = feature off. Tools listed only to linked accounts. Learned keys sent as learned codes, library keys by key id,
  AC as whole state. Not on LAN. User renews Tuya's free trial. (A26)
- Pairing is an owner action, never stored state: one code when the TV's screen opens unpaired or on **New code**,
  polled until approved, refused or expired, never retried, renewed or resumed. Remote control on/off is for a paired
  TV only. Rejected: pairing as a step of "remote control on": it inherits that state's restart and retry rules, so
  TVs before 0.3.5 renew codes forever. The relay refuses their codes after 9 min until none are left. (A27)
- `run_script`: the AI app writes JavaScript, the relay runs it in QuickJS, the script calls TV and IR tools. Why: fewer
  AI turns on predictable stretches. For everyone, no switch, no saved scripts; TV app and contract untouched, not on
  LAN. No human sees each call, so a script never confirms, never presses blind, and sends only harmless IR keys.
  Rejected: Cloudflare Dynamic Workers / Code Mode (Workers Paid, $5/month; can replace `runSandboxed` later), JavaScript
  on the TV (engine in the APK, app update), a fixed list of steps (no branching), an interpreter written in JavaScript
  (sval: shares the Worker's heap and globals). [Behaviour](../../protocol/relay.md#run_script),
  [where it runs](remote-relay.md#scripts). (A32)
- `show_details`: the AI app supplies a title's details, the relay checks them and serves one fixed card (MCP Apps). Why:
  works for any TV app and in every AI app that supports the standard; TV app and contract untouched. AskRemote's own
  look, for one look everywhere. Free of the daily limit: it reaches no TV. The page speaks the protocol itself:
  the official client library is far larger than the card. Rejected: the relay looking titles up (API key, licence,
  another service to keep), an open image proxy (abuse), A2UI (not needed for one card). [Behaviour](../../protocol/relay.md#show_details),
  [how it works](remote-relay.md#details-card). (A33)

## Deferred

Not built, no date. Kept so the ids and reasons are not lost.

- Own agent host (Python, own LLM key, web chat) and an iOS app: only if existing MCP clients fall short. Reason the
  contract is language-neutral JSON Schema. (A2, A3)
- With a host: per-app plugins; kids and guests refused purchases and settings, kids an allowed-apps list. (A11, A15)
- Events (app changed, physical remote key): protocol/README.md section 11.
