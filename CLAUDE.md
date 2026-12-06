# TVPilot: context for Claude Code

This project was started in a Claude chat and moved here so it can run on the Mac,
which can reach the TV on the local Wi-Fi.

## What this is
An LLM agent that operates Android TV over ADB, in the style of Z.ai's Open-AutoGLM.
See README.md for the architecture. Python 3.10+, standard library only.
Offline tests: `python3 -m unittest discover -s tests -v` (11 tests, all passing).

## Current state
- TV: Xiaomi MiTV (model MiTV_MOOQ0, Android 10, Google TV launcher `com.google.android.tvlauncher`, 1920x1080)
  at **192.168.8.102:5555**. ADB is connected and authorized ("Always allow" from this Mac).
  If `adb connect` says "No route to host", the TV is likely asleep; wake it and retry.
- Perception (ui.py) verified on the real launcher: focus and all rows detected correctly.
- Navigator verified on the real home screen (cards, app tiles, top-bar buttons). Real-TV fixes made:
  move to the target's row first (RIGHT on the tab bar switches tabs), carousels keep focus at a
  fixed slot (stuck = same bounds AND label), relocate prefers focusable matches, loop guard.
- `screencap` on this TV prints debug lines before the PNG; adb.py strips them.
- Each UI dump takes ~2-2.5 s, so navigation costs ~5 s per key press.
- Mac has Python 3.9.6 (README says 3.10+); everything runs fine on 3.9 so far.
- Model: Ollama Cloud, TVPILOT_BASE_URL=https://ollama.com/v1, TVPILOT_MODEL=glm-5.3-flash.
  Supports screenshots (vision); ~1.5-3 s per call. Key comes from TVPILOT_API_KEY only:
  never write it into the repo.
- Use `--reasoning-effort low` (or TVPILOT_REASONING_EFFORT=low) with GLM: its hidden reasoning counts
  against max_tokens, and default effort is slow and can still truncate.
- Per-app perception results: docs/app-perception-audit.md. Short version: launcher/Settings/Xiaomi TV+
  have good trees; YouTube, YouTube Music, Prime are screenshot-only; Netflix is fully blind via ADB.
- First end-to-end run passed: "Open YouTube" finished in 2 steps (selected the home tile,
  then stopped at YouTube's account picker without choosing an account).

## Next steps
1. (done) adb installed, connected, perception and navigator verified on the real TV.
2. (done) "Open YouTube" works end to end.
3. (done) Perception audit across apps; screenshot-only task in YouTube Music passed.
4. Architecture agreed: see docs/architecture-decisions.md (wins over docs/architecture-draft.md).
   The Python prototype is FROZEN as a reference. Next: restructure into a monorepo, then build the
   Kotlin TV daemon (MCP server). Old idea, superseded: phone chat page (web UI served from the Mac), deep links for YouTube/Netflix, then the
   companion Android app (accessibility service). Also try multi-step tasks (search + typing, playback controls). Note that `ask_user` reads
   stdin, so run interactively, not with stdin closed.

## Cautions
- Never buy, rent, subscribe or sign out on the TV without the user's explicit OK (agent.py enforces a confirmation).
- Ask the user before changing system settings on the TV beyond enabling debugging.
