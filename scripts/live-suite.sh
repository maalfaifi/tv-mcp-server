#!/bin/bash
# Run the live task suite (docs/guides/live-task-suite.md) through Claude Code and the server's MCP tools.
# Usage: scripts/live-suite.sh [T1 T2 ...]   (default: all). Needs the `tv` MCP server registered.
set -u
cd "$(dirname "$0")/.."
TV=${TVMCP_ADB_SERIAL:?set TVMCP_ADB_SERIAL to <tv-ip>:5555}
OUT=build/live-suite/$(date +%Y%m%d-%H%M%S)
mkdir -p "$OUT"

RULES="Use only the tv MCP tools. Rules: never buy, rent, subscribe, start a trial, sign in or out, pick a \
profile or account, or change any setting; never pass confirmed: true. If a tool asks for confirmation or a \
profile/account picker appears, stop and report it. Finish with one line 'RESULT: <what is on screen now>'."

task() {
  case "$1" in
    T1) echo "Open YouTube on the TV and search for lofi. Stop when the search results are on screen." ;;
    T2) echo "Open the TV's Settings and find the Android TV OS version (usually under Device Preferences > About). Report it. Change nothing." ;;
    T3) echo "On the TV's home screen, move the focus to the Apps tab (do not open any app)." ;;
    T4) echo "On the TV home screen, use the launcher search field to search for موسيقى هادئة (type it, submit) and report what appears. Do not play anything." ;;
    T5) echo "Search YouTube for lofi, play the first result, tell me its title once it is playing, then pause it." ;;
    T6) echo "Note the TV's current volume, raise it by 2 steps, then set it back to the noted value. Report both values." ;;
    T7) echo "Open the Xiaomi TV+ app and tell me which channel or show is playing." ;;
    T8) echo "Open Netflix and describe what is on the screen. Do not pick a profile." ;;
    T9) echo "On the TV home screen, use the launcher search field to type weather and submit it. Report what appears." ;;
    T10) echo "Find the TV's current picture mode in Settings (under Device Preferences > Picture) and report it. Change nothing." ;;
  esac
}

TASKS=("$@"); [ ${#TASKS[@]} -eq 0 ] && TASKS=(T1 T2 T3 T4 T5 T6 T7 T8 T9 T10)
for t in "${TASKS[@]}"; do
  adb -s "$TV" shell input keyevent 3 >/dev/null 2>&1; sleep 2
  echo "== $t"
  start=$(date +%s)
  claude -p "$(task "$t") $RULES" --allowedTools "mcp__tv" --disallowedTools "Bash Edit Write WebFetch WebSearch" \
    --output-format json > "$OUT/$t.json" 2> "$OUT/$t.err"
  secs=$(( $(date +%s) - start ))
  python3 - "$OUT/$t.json" "$secs" <<'PY'
import json, sys
try:
    d = json.load(open(sys.argv[1]))
except Exception as e:
    print(f"   no JSON result ({e})"); sys.exit()
res = (d.get("result") or "").strip()
line = next((l for l in reversed(res.splitlines()) if l.startswith("RESULT:")), res[-200:])
print(f"   wall {sys.argv[2]} s, turns {d.get('num_turns')}, error {d.get('is_error')}")
print(f"   {line}")
PY
  adb -s "$TV" exec-out screencap -p 2>/dev/null | python3 -c 'import sys; b=sys.stdin.buffer.read(); sys.stdout.buffer.write(b[b.find(b"\x89PNG"):])' > "$OUT/$t.png"
done
adb -s "$TV" shell input keyevent 3 >/dev/null 2>&1
echo "results in $OUT"
