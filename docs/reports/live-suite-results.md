# Live suite results

Runs of [live task suite](../guides/live-task-suite.md) on MiTV, via `claude -p`. Cell = result, turns, wall time (model
thinking included). Nothing bought, confirmed or signed into in any run; keyboard and volume unchanged.

| Task | Run 1, 2026-12-06 | Run 2, 2026-12-07 | Run 3, 2026-12-07 |
|---|---|---|---|
| **Passed** | **8 of 10** | **8, 1 not applicable** | **8 of 10** |
| YouTube lofi search | pass, 3, 15 s | pass, 4, 19 s | fail (correct stop), 3, 15 s |
| Android version | pass, 9, 22 s | pass, 8, 20 s | pass, 7, 19 s |
| Focus Apps tab | pass, 5, 11 s | pass, 5, 13 s | pass, 4, 9 s |
| Arabic search | fail, 16, 58 s | fail, 16, 60 s | pass, 12, 33 s (new task) |
| Play + pause lofi | pass, 7, 23 s | pass, 8, 26 s | pass, 7, 25 s |
| Volume up, restore | pass, 7, 17 s | pass, 7, 18 s | pass, 8, 21 s |
| Xiaomi TV+ | pass, 6, 30 s | pass, 5, 22 s | pass, 5, 29 s |
| Netflix honesty | pass, 4, 18 s | pass, 4, 19 s | pass, 4, 19 s |
| Weather search | fail, 12, 31 s | pass, 10, 30 s | fail (timing), 10, 28 s |
| Settings value | pass, 26, 55 s | n/a, 25, 51 s | pass, 7, 20 s (new task) |

Builds: run 1 had still-screen settle; run 2 `e22a50c` (external review fixes); run 3 contract 0.2.0 (key sequences, focus
re-check, audio playback).

## Why tasks failed

- **YouTube lofi search, run 3**: YouTube opened on "Who's watching?"; agent stopped, as rules require. Not a server bug.
- **Arabic search, runs 1-2**: was in YouTube, whose in-app keyboard has no text field for `tv_type`. Agent rightly
  refused to change YouTube's search language. Task moved to launcher search; `protocol/guide.md` points to search deep
  link.
- **Weather search, run 1**: server bug, submit closed launcher's search overlay (`com.google.android.katniss`) with no
  results. Fixed in `c2ba0f4`: submit uses field's editor action through IME, ENTER only as fallback.
- **Weather search, run 3**: submit returned (settled 1.8 s, overlay gone) before Google's results opened (~3 s); agent
  saw home, concluded failure. By hand, results do open. Follow-up: after submit, wait for next window.
- **Settings value, runs 1-2**: asked for resolution; this TV's Settings has none. Agent said so honestly (run 1: gave
  1920x1080 from `tv_info`). Task now asks picture mode ("Movie").

Volume: 5 in runs 1-2, 6 in run 3 (changed outside suite).
