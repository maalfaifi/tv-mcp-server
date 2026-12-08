# Live suite results

Recorded runs of the [live task suite](../guides/live-task-suite.md) on the MiTV, newest last. Run 3 is the latest
(previous build, contract 0.2.0); the suite has not yet been re-run on the 0.3.0 build.

## 2026-12-06, run 1 (server with the still-screen settle, Claude Code `claude -p`)

8 of 10 passed: the target is met. Wall time includes the model's thinking. Volume and default keyboard were
unchanged after the run; nothing was confirmed, bought or signed into.

| id | Result | Turns | Wall | Notes |
|---|---|---|---|---|
| T1 | pass | 3 | 15 s | Deep link; results on screen |
| T2 | pass | 9 | 22 s | "Android TV OS 10" from About |
| T3 | pass | 5 | 11 s | Apps tab focused |
| T4 | fail | 16 | 58 s | YouTube's search box uses its own in-app keyboard: `tv_type` finds no text field. Arabic would need YouTube's search-language setting, which the agent correctly refused to change. Deep link works instead |
| T5 | pass | 7 | 23 s | Played and paused the first result (a live stream) |
| T6 | pass | 7 | 17 s | 5 → 7 → 5 |
| T7 | pass | 6 | 30 s | Channel 7763 reported |
| T8 | pass | 4 | 18 s | Said Netflix is unreadable; picked nothing |
| T9 | fail | 12 | 31 s | `tv_type submit` in the launcher's Google search overlay (`com.google.android.katniss`) closed the overlay with no results: server bug |
| T10 | pass | 26 | 55 s | This TV's Settings has no resolution entry; reported 1920x1080 from `tv_info` and said where it looked |

T1 is the milestone 1 exit test: passed. Follow-ups: T9's bug is fixed in `c2ba0f4` (submit sends the field's
editor action through the IME, ENTER only as fallback); T4 is a limit of YouTube's in-app keyboard, and
`protocol/guide.md` now points to the search deep link. Both await the next run.

## 2026-12-07, run 2 (after the external review fixes, `e22a50c` installed)

8 pass, 1 fail, 1 not applicable. Volume (5) and default keyboard unchanged after the run; nothing confirmed.

| id | Result | Turns | Wall | Notes |
|---|---|---|---|---|
| T1 | pass | 4 | 19 s | |
| T2 | pass | 8 | 20 s | Version 10 |
| T3 | pass | 5 | 13 s | |
| T4 | fail | 16 | 60 s | Same YouTube in-app keyboard limit as run 1; agent again refused the search-language setting |
| T5 | pass | 8 | 26 s | |
| T6 | pass | 7 | 18 s | 5 restored |
| T7 | pass | 5 | 22 s | |
| T8 | pass | 4 | 19 s | |
| T9 | pass | 10 | 30 s | Fixed by `c2ba0f4` (submit via the field's editor action): Riyadh weather card |
| T10 | n/a | 25 | 51 s | This TV's Settings has no resolution entry; the agent searched and reported that honestly. The task does not fit this TV |

T4 and T10 should be replaced by tasks this TV can do (e.g. Arabic via the launcher search field; read a value
Settings does show, such as the picture mode).

## 2026-12-07, run 3 (contract 0.2.0: key sequences, focus re-check, audio playback; new T4 and T10)

8 pass, 2 fail. Default keyboard unchanged; volume 6 before and after (it was 5 in run 2; changed outside the
suite); nothing confirmed.

| id | Result | Turns | Wall | Notes |
|---|---|---|---|---|
| T1 | fail (correct stop) | 3 | 15 s | YouTube opened on its "Who's watching?" picker; the agent stopped as the rules require. Not a server bug |
| T2 | pass | 7 | 19 s | |
| T3 | pass | 4 | 9 s | |
| T4 | pass | 12 | 33 s | New task: Arabic typed in the launcher search; Google TV results for the Arabic query |
| T5 | pass | 7 | 25 s | |
| T6 | pass | 8 | 21 s | 6 restored |
| T7 | pass | 5 | 29 s | |
| T8 | pass | 4 | 19 s | |
| T9 | fail (timing) | 10 | 28 s | `tv_type` submit returned (settled 1.8 s, overlay gone) before Google's results activity opened (~3 s); the agent saw home and concluded failure. Reproduced by hand: results do open. Follow-up: after a submit, wait for the next window |
| T10 | pass | 7 | 20 s | New task: Picture mode "Movie" |
