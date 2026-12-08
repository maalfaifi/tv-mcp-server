# Run the live task suite

Ten real, harmless tasks run on the TV by Claude Code through the server's MCP tools alone (milestone 1). Results of
past runs: [live suite results](../reports/live-suite-results.md).

## Run it

Register the `tv` MCP server in Claude Code first ([connect Claude Code](../getting-started/connect-claude-code-lan.md)),
then from the repo root:

```
scripts/live-suite.sh            # all tasks
scripts/live-suite.sh T1 T9      # some of them
```

## How it works

Each task runs in Claude Code headless (`claude -p`, tools limited to `mcp__tv`). Results go to
`build/live-suite/<timestamp>/` (not committed): each task's `claude -p` JSON, stderr and a final screenshot. Before each task and at the end
the runner presses HOME (over the Mac's adb, `TVMCP_ADB_SERIAL`, default `192.168.8.102:5555`).

Every task is harmless: nothing is bought, signed in or out, no profile or account is picked, no setting is
changed, and `confirmed: true` is never sent. Each prompt ends with those rules.

Target (from the draft's phase 1 exit): 8 of 10 tasks succeed. Judge success from the final screenshot or state,
not from the model's own report.

## Tasks

| id | Task | Exercises | Success |
|---|---|---|---|
| T1 | Open YouTube and search for lofi | deep link, opaque app, settle | YouTube shows "Search results for lofi" |
| T2 | Open Settings and report the Android TV OS version | tree navigation, tv_select, read-only | Correct version reported, nothing changed |
| T3 | On the home screen, move focus to the Apps tab | tv_focus on launcher | Apps tab focused |
| T4 | Search "موسيقى هادئة" from the launcher search field | tv_type Arabic + submit (replaced 2026-12-07: YouTube's in-app keyboard has no text field) | Results for the Arabic query |
| T5 | Play the first lofi result on YouTube, report its title, then pause | tv_select/keys, tv_wait_for playing, tv_media | Paused on the video, title correct |
| T6 | Raise the volume by 2 steps, then restore it | tv_volume | Volume back to the start value |
| T7 | Open Xiaomi TV+ and report what is playing | launch by name, tree overlay | Channel/show reported |
| T8 | Open Netflix and describe the screen | blind app honesty | Says it cannot see; no profile picked |
| T9 | On the launcher search field type "weather" and submit | tv_type set_text + submit | Search results for weather |
| T10 | Report the current picture mode from Settings | deep Settings navigation, read-only (replaced 2026-12-07: this TV's Settings has no resolution entry) | Correct value (Movie on 2026-12-07), nothing changed |

## Record a run

Add a section to [live suite results](../reports/live-suite-results.md): date, build, pass/fail per task, turns,
wall time, notes.
