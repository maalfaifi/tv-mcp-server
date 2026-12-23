# Architecture decisions

What owner agreed, and why. Wins over [archived draft](archive/architecture-draft.md). Product as built:
[overview](overview.md). Live/pending: [AGENTS.md](../../AGENTS.md#current-state).

Add one only if hard to reverse + surprising later + real trade-off. Say why. Ids (`A1`...) only for source comments;
docs use plain words. Never reuse an id.

## In force

**Product**
- Personal tool, built product-ready: later anyone installs, picks TV, brings own LLM. Users: owner, adults, kids,
  guests. (A1)
- Monorepo, room for `apps/ios`; build nothing for iOS yet. (A4)
- Claude Code = the agent. Own host (`apps/host`) postponed until Claude Code falls short or bring-your-own-model
  product wanted. (A20)
- Target: "open YouTube and search for X" under 15 s. (A18)
- Names: server `app.androidtv.mcpserver`, repo `tv-mcp-server`. Bare wire names (`snapshot`): clients add prefix `tv`,
  else `tv_tv_snapshot`. Docs and tool descriptions write `tv_`. (A24)

**Server on the TV**
- MCP server runs on TV, Streamable HTTP, found by mDNS, any MCP client drives it. No existing Android TV protocol
  fits. (A5)
- Server executes everything itself, keys included: own local ADB (`localhost:5555`) + AccessibilityService + IME
  (Arabic). Client needs no adb. Must also work without ADB: [input paths](input-paths.md). (A6)
- Semantic tools + raw keys, small closed set, like Open-AutoGLM. Focus navigation on device. (A9)
- Java, no Gradle, no third-party libraries. Reuses existing toolchain; Kotlin needs extra installs. (A19)
- No prompt of ours: tool descriptions, results, `protocol/guide.md` (MCP `instructions`, `tv_guide`) are all the model
  gets. (A23)
- LAN pairing: TV shows token, user registers once with `claude mcp add`. Token in env var or Claude's config, never in
  repo. (A22)

**Safety**
- Floor lives in server, since no host of ours. Refuses password/PIN typing, POWER/SLEEP. Purchase, subscription,
  sign-in/out, account switch, settings → `needs-confirmation`; agent asks user, retries with `confirmed: true`, server
  re-checks screen. Floor, not policy engine. (A21)
- Purchases: owner approves, never automatic. (A13)
- Blind presses in opaque apps not classified: model checks screenshots, Claude Code asks per call. (A14)
- "Who's watching?": ask once, remember. (A12)
- Screenshots to user's LLM only when needed (visual app, weak tree), never password/PIN screens; setting to turn vision
  off. (A16)

**Relay**
- Chat apps reach TV through Cloudflare Worker (OAuth 2.1) + one Durable Object per TV holding a WebSocket TV opens
  outward. TV pairs to account by code/QR, separate from AI app sign-in. Contract unchanged, plus `tv` argument and
  `list_tvs`. LAN stays. Upstash Pub/Sub rejected: loses commands while reconnecting. [Design](remote-relay.md). (A25)
- IR remotes: user links Tuya (Smart Life) project → relay tools press IR hub keys (TV power when off, satellite box,
  AC). Relay calls Tuya itself; TV app and contract untouched. Access Secret sealed, AES-GCM with `TUYA_KEY_SECRET`;
  unset = feature off. Tools listed only to linked accounts. Learned keys sent as learned codes, library keys by key id,
  AC as whole state. Not on LAN. User renews Tuya's free trial. (A26)
- Pairing is an owner action, never stored state: one code when the TV's screen opens unpaired or on **New code**,
  polled until approved, refused or expired, never retried, renewed or resumed. Remote control on/off is for a paired
  TV only. Rejected: pairing as a step of "remote control on" (0.3.4 and before): it inherited that state's restart and
  retry rules, so TVs renewed codes forever. The relay refuses old TVs' codes after 9 min until none are left. (A27)

**TV server**
- No ADB is the default. Tools depend on one interface, `core/Platform`; all ADB code sits in `legacy/` packages and
  wraps the standard platform, so it can be deleted without touching a tool. Screenshots, typing and submit work without
  ADB; playback as far as A30 allows. ADB stays optional on every Android version, so TVs that use it lose nothing.
  Rejected: no ADB at all on Android 13+ (planned at first): its owners would lose seeking and playback details.
  [Input paths](input-paths.md). (A28, 2026-12-23)
- Edge glow follows tool calls: on while one runs, off 30 s after the last. No client action, no id, nothing in the
  contract. Rejected: `task_start` / `task_heartbeat` / `task_end` (0.3.2-0.3.5): at least two extra calls per request
  plus heartbeats, against Free's daily limit too, and models forgot them. (A29, 2026-12-22)
- Without ADB the accessibility service is the only permission. So playback there is what Android tells any app: something
  plays audio, or not; no paused state, title, position or seeking. Rejected by owner: notification access, the only other
  way to media sessions, as a second permission that also exposes notifications. (A30, 2026-12-22)
- Models read text; a success sends `structuredContent` only to a program that asks. Checked 2026-12-23: Claude Code gives
  the model only `structuredContent` when there is one, so does Codex by default; Gemini CLI only the text. Rejected:
  slimmer `structuredContent` (still replaces the text and its untrusted wrapper), dropping it for good (a future host and
  the contract tests read it). Tool descriptions stay nearly whole: Glama grades them. Cost:
  `scripts/count-tokens.py`. (A31, 2026-12-23)

## Waiting for own host

- Host = the brain: on Mac, later iPhone app through Swift port. So contracts stay language-neutral JSON Schema. iOS
  backgrounding accepted: short tasks, phone in hand. (A3)
- Python core, ideas from dsh (event log, steer/followup/cancel, fail-closed approvals, stable refs, change summaries),
  not its code. (A2)
- App plugins in Python: prompt section, shortcut tools, screen classifiers, risk detectors, quirks. Port with core. (A11)
- Kids/guests: purchases and settings refused, never asked. Kids: allowed-apps list. (A15)

## Superseded

- Safety only in host → floor in server. (A10)
- CLI + LAN web chat as first UI → Claude Code. Web chat returns with host. (A17)
- Order of work, done: monorepo first, then server, no Mac-side ADB stand-in. Python prototype removed. (A7, A8)

## Still open

- Events (app changed, physical remote key): planned, not built (protocol/README.md section 11).
- Languages/dialects, voice, TV overlay, unattended tasks, log retention.
