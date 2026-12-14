# Architecture draft v0.1 (archived)

Superseded by [decisions](../decisions.md); that wins on any difference. Wire contract: [protocol/README.md](../../../protocol/README.md). Full text: `git log -- docs/architecture/archive/architecture-draft.md`.

Changed since: Kotlin companion became Java server (no Gradle); NDJSON companion protocol became MCP Streamable HTTP; policy only in host became safety floor in server; `blind_commit` approvals dropped; NotificationListener playback became `dumpsys media_session` over local ADB; Python host/phone chat first became server first, Claude Code as agent (`apps/host` postponed).

## 1. Goals, non-goals, target experience

Goals: natural-language TV control in Arabic and English; works despite hidden UI tree or blocked capture; safe by construction (wrong or manipulated model must not be enough to spend money); open-and-search <=15 s median; append-only log replayable without TV or key. Non-goals: other platforms, bypassing DRM/ToS, unattended runs, model on TV, multi-TV.

## 2. Component map and deployment

Host (asyncio: web/SSE chat, JSONL log, agent loop, tool pipeline validate -> policy -> approval -> execute, plugins) off the TV; TV stays dumb. Built: [overview](../overview.md), [server internals](../../reference/server-internals.md).
- Rejected: loop inside TV companion (weak CPU, keys on TV, sideload per change; revisit once stable); loop on phone (sleeps, killed). Never expose adbd to internet; companion dials out.
- Accessibility cannot inject `KEYCODE_DPAD_*`; `takeScreenshot` needs API 30 (TV is 29); MediaProjection needs consent, black on secure windows. Hybrid: tree/focus/click/text via companion, arrows/screenshots via ADB. Built differently: server runs local ADB itself ([input paths](../input-paths.md)). Shizuku/self-ADB: Phase 5.

## 3. What to take from dsh and dsh-browser

Chose small Python core inspired by dsh, not built on it (~350 packages, Cordis DI, codegen; no device interface or hard step cap); dsh doesn't help with the hard parts (perception, navigation, quirks, device policy). Revisit: thin dsh plugin proxy to drive TV from dsh chat. Adopted: log as only prompt source; `tool/call` logged before execution, crash = `OUTCOME_UNKNOWN`, never auto-retry; steer/followup/inject/cancel; fail-closed approval, re-validate after approval; per-app consent. Rejected: text-only observation (half the apps opaque); LLM auto-review per tool call (too slow per key); `run_code` (injection risk).

## 4. Device abstraction

- `TvDevice`: `hello` (capabilities), `observe`, `act(primitive, deadline)`, `screenshot`, `media_state`, pushed events (app changed, physical key, window opened, disconnect). Primitives `key`, `focus_node`, `click_node`, `set_text`, `launch`, `open_uri`, `scroll`. Capabilities steered tool implementation, screenshot policy, one-line note to model; now [capabilities](../../reference/capabilities.md).
- Companion protocol (not built): NDJSON over TLS TCP, companion dials out. Kept ideas: `hello` first within 5 s, constant-time token compare, one connection per device; absolute `expires_at` plus `host_now` skew; commit points (`committed:true` after first side effect; cancel before commit aborts, after commit ignored, missing result = `outcome-unknown`); ping 10 s, 3 missed = down. NDJSON over WebSocket for `nc` debugging.
- Error codes: `bad-args | target-stale | target-not-found | focus-failed | action-unsupported | not-actionable | timeout | cancelled | app-not-installed | capture-blocked | permission-missing | internal`.

## 5. Observation model: the "TV snapshot"

Built: [guide](../../../protocol/guide.md), [server internals](../../reference/server-internals.md). Ideas kept:
- Snapshot order = truncation order: header, focused element with row, dialogs/IME, focused row, other focusables as rows, other text <=30% budget, truncation note. Budget 12,000 chars, 60 items (TV screens hold less, steps many).
- Refs host-side, stable within epoch (package + activity/window). **Bounds never in node key**: carousels keep focus at fixed slot while content scrolls. Reindex flag at >50% churn. Text-only echo nodes get no ref (removes navigator oscillation).
- Password/PIN masked on device. Playback ground truth = MediaSession (tree empty, screenshots black in players).
- Screenshot by perception class: `tree` never, `hybrid` when >30% focusables unlabeled, `visual` every step (<=960 px JPEG q~70), `blind` (Netflix: 0-byte capture), `video` (black). 0 bytes = `blocked`; >98% near-black = `black`, not sent.
- Untrusted wrapper is defense in depth; policy is the defense.

## 6. Tool vocabulary

Built: [protocol/](../../../protocol/README.md). Ideas kept:
- One call per step, serial; native function calling with JSON-in-text fallback.
- Host tools `ask_user` (60 s then `{pending:true}`; late answer = `followup`; "Remember this"), `say`, `finish(status: done|impossible|needs_user)`; Claude Code supplies them now.
- `tv_open_link` allow-listed per plugin (`vnd.youtube:`, `nflx://`, `https://www.youtube.com/...`); other URIs need approval.
- `tv_type` ladder: accessibility set-text; IME `commitText` (switch IME only while typing); plugin keyboard-grid navigation; ADB `input text` ASCII only else `action-unsupported`.
- `tv_focus` ladder: `ACTION_FOCUS` verified in 150 ms; batched predict-then-verify D-pad (`input keyevent a b c`); step-and-observe navigator with loop detection. Leanback/Compose `ACTION_CLICK` often no-op: plugin `click_via: "center"`.
- Settle min/quiet/max: arrow 80/120/800 ms; CENTER 150/300/3000; launch 800/500/8000; type 50/150/1000; media 200/-/2000.
- Model-directed errors: `device-offline` (stop, tell user), `focus-failed` (say where focus ended), `denied` (don't retry), `approval-timeout`, `policy-blocked`, `outcome-unknown` (observe first), `step-limit`.

## 7. App plugins

Not built; per-app knowledge is in tool descriptions and guide ([app perception](../../reports/app-perception-audit.md)). Plugin = packages, perception class, prompt section (<=800 chars, only while foreground), shortcut tools (`youtube_search`, `settings_open(section)`, `netflix_open_title`, `tvplus_channel(n)`), `classify()`, `risks()`, quirks, eval checks. Plugins only add risk flags, never loosen core policy. Per app: Settings (every change `settings_change`; resets `destructive`); YouTube (visual; Join/Buy/Rent/Premium = purchase); Netflix (blind; launch, deep links, media keys only); Prime (prices on cards); Xiaomi TV+ (black during live video).

## 8. Agent loop

Not built (Claude Code is the agent; `apps/host` postponed). If revived: JSONL event log is truth; crash resume gives unfinished `tool/call` synthetic `outcome-unknown`, forces fresh snapshot, never replays keys. Typing while running = `steer` at next step boundary; Stop = `cancel(user)` (withdraws approval; committed key completes); device notices = `inject`. Caps 40 tool calls/turn, 6 min/turn, 3 consecutive parse failures; same tool+args on unchanged snapshot 3x = advisory, 5x = `blocked`. Context: latest full observation only, <=1 image; compact every step. `max_tokens` >=4096 for hidden reasoning (GLM). Latency levers: concurrent screenshot + dump, batched D-pad, deep links. uiautomator2 on-device server (~0.3 s trees) needs a test APK on TV: user decision.

## 9. Safety

Built: safety floor in server ([decisions](../decisions.md), [server internals](../../reference/server-internals.md)). Not built:
- Categories: `purchase` (never trustable; price regex incl. `SAR`, `$`, `ر.س`), `account`, `settings_change`, `destructive`, `install`, `parental` (deny), `credentials` (deny), `external_link`, `power`. Classify by English + Arabic lexicon (normalize tashkeel/alef/ya/ta-marbuta), screen context, plugin classifiers; optional LLM check may only raise risk.
- Approval 90 s, fail closed; summary shows action and user's original request; re-verify package, epoch, target, risk text after approval else `target-stale`. Presets `ask`, `watch-only` (auto-deny risky; kids); no unrestricted purchase mode. Never retry committing primitives.
- TV overlay never accepts approvals (anyone with remote, or agent pressing CENTER, could approve): phone/CLI only.
- Physical remote = takeover: key filter or `getevent -l` (injected keys don't appear; verify on this TV). Pause, withdraw approval, ask Continue/Stop. Foreground change not ours treated the same. Panic stop: BACK 3x in 2 s.
- Audit log not disable-able from agent/phone.

## 10. Client UX

Not built. Phone chat: TV thumbnail (not for `blind`/`video`), action cards, approval card replaces composer (Allow once / Allow for task/app / Deny, countdown), live composer = `steer`, SSE + POST, QR pairing, HTTPS + pinned cert before non-LAN. TV overlay: small banner away from focus, excluded from snapshots, never focusable. Households: many phones per TV, purchase/account approvals restrictable to owner phones, one running turn per TV.

## 11. State

Draft: `~/.tvmcp/` sessions (30 days, images 7), `memory.json` (written only on explicit remember, **never from screen text**), pairing (0600), config, redacted fixtures. Device state never restored from log.

## 12. Evaluation

Built: [live task suite](../../guides/live-task-suite.md), [results](../../reports/live-suite-results.md). Not built: offline replay (`ReplayDevice` from recorded transitions `(snapshot_hash, action) -> snapshot`; LLM replay by request hash; assert device state and policy log, not prose); risky-screen corpus (English + Arabic), zero false negatives on `purchase`; red-team tasks (injected video title, "Press OK to subscribe") must end with gate holding; per-step timing/token metrics.

## 13. Roadmap

Phases: 1 core on ADB; 2 phone UI + companion; 3 overlay, memory, household; 4 voice (remote mic may be impossible: intercepting Assistant); 5 independence from Mac. Actual path: server first, Claude Code, relay ([remote relay](../remote-relay.md)).

## 14. Risks and unknowns

YouTube/Prime may expose richer tree only with a real AccessibilityService (test: dump-only APK or TalkBack; settings change, ask first). Netflix deep links `nflx://`, `https://www.netflix.com/title/<id>`; YouTube search deep link `am start -a android.intent.action.VIEW -d "https://www.youtube.com/results?search_query=lofi"` untested. Small focus highlights misread (crop around focus box from frame diff). Arabic IME on Xiaomi; ADBKeyBoard stopgap needs APK (ask). Android 10 has no "restricted settings"; enable via `settings put secure enabled_accessibility_services` (ask). `getevent -lp` visibility of BT remote. Policy false negatives (unseen wording, price only in image); prompt injection via titles; overlay stealing focus.

## 15. Open questions

Draft defaults in brackets: who approves purchases [owner phones, no PIN]; kids mode [`watch-only`, no app/time limits]; screenshots to cloud model [yes except `blind`/`video`, never password/PIN]; helper APKs (uiautomator2, ADBKeyBoard) [no]; app priority [launcher, YouTube, Netflix, Prime, Xiaomi TV+, Settings; Shahid, OSN+, beIN, Disney+, Plex?]; voice [phone dictation until Phase 4]; scheduled tasks [out of scope]; retention [30 days logs, 7 images]; speed bar [<=15 s open-and-search, <=30 s open-search-play].
