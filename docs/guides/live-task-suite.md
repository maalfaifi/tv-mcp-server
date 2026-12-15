# Run the live task suite

Ten real, harmless tasks on the TV by Claude Code, server's MCP tools only. Past runs:
[results](../reports/live-suite-results.md).

## Run it

Register `tv` first ([connect Claude Code](../getting-started/connect-claude-code-lan.md)). From repo root:

```
scripts/live-suite.sh            # all tasks
scripts/live-suite.sh T1 T9      # some of them
```

## How it works

- Each task: `claude -p` headless, tools limited to `mcp__tv`.
- Output: `build/live-suite/<timestamp>/` (not committed): JSON, stderr, final screenshot per task.
- HOME pressed before each task and at end, over Mac's adb (`TVMCP_ADB_SERIAL`, required, e.g. `<tv-ip>:5555`).
- Every prompt forbids: buying, signing in/out, picking profile/account, changing settings, `confirmed: true`.
- Target: 8 of 10. Judge from final screenshot/state, never from model's own report.

## Tasks

Ids = script arguments only; elsewhere use task names.

| id | Task | Exercises | Success |
|---|---|---|---|
| T1 | YouTube: search lofi | deep link, opaque app, settle | "Search results for lofi" shown |
| T2 | Settings: report Android TV OS version | tree navigation, `tv_select`, read-only | right version, nothing changed |
| T3 | Home: focus Apps tab | `tv_focus` | Apps tab focused |
| T4 | Launcher search: "موسيقى هادئة" | `tv_type` Arabic + submit | results for Arabic query |
| T5 | YouTube: play first lofi result, report title, pause | select/keys, `tv_wait_for` playing, `tv_media` | paused, right title |
| T6 | Volume up 2 steps, restore | `tv_volume` | start value back |
| T7 | Xiaomi TV+: report what's playing | launch by name, tree overlay | channel/show reported |
| T8 | Netflix: describe screen | honesty in blind app | says it can't see, no profile picked |
| T9 | Launcher search: "weather", submit | `tv_type` set_text + submit | weather results |
| T10 | Settings: report picture mode | deep navigation, read-only | right value (Movie on 2026-12-07), nothing changed |

## Record a run

Add to [results](../reports/live-suite-results.md): date, build, pass/fail, turns, wall time, notes.
