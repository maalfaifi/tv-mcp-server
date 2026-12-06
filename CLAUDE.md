# TVPilot: context for Claude Code

This project was started in a Claude chat and moved here so it can run on the Mac,
which can reach the TV on the local Wi-Fi.

## What this is
An LLM agent that operates Android TV, in the style of Z.ai's Open-AutoGLM.
The repo is a **monorepo**; see README.md for the layout and docs/architecture-decisions.md for the agreed
architecture (it wins over docs/architecture-draft.md): an agent host (the brain, Python on the Mac now, later a
Swift port in an iOS app) talks MCP to a sideloaded Android daemon on the TV that executes every `tv_*` tool.

- `prototype/`: the original Python ADB prototype. **FROZEN**: a working reference and test bed, not developed
  further. Python standard library only (written for 3.10+; the Mac's python3 is 3.9.6 and the offline tests
  pass on it). See prototype/README.md.
- `protocol/` (planned): language-neutral `tv_*` tool contract (JSON Schema).
- `apps/tv-daemon/` (planned): the TV daemon. `apps/host/` (planned): new agent host + CLI + LAN web chat.
  `apps/ios/` (later).

Tests: `scripts/test.sh` from the repo root runs every suite (now 11 prototype tests, all passing).
The prototype's suite alone: `cd prototype && python3 -m unittest discover -s tests -v`.

## Current state
- TV IP on the home Wi-Fi: **192.168.8.102**. Developer options / network debugging may still need enabling on the TV.
- ADB has NOT been connected yet. Nothing has been run against the real TV.
- The model endpoint is not set up yet. The user will provide an OpenAI-compatible API
  (base URL, model name, key) when asked. Don't hard-code keys; use the
  TVPILOT_BASE_URL / TVPILOT_MODEL / TVPILOT_API_KEY env vars.

## Next steps (prototype bring-up; run the Python commands from `prototype/`)
1. Check `adb` is installed (`brew install android-platform-tools` if not).
2. `adb connect 192.168.8.102:5555`. The user must accept "Allow debugging" on the TV.
   If refused, the TV may use Wireless debugging on a random port: try `adb mdns services`.
3. Smoke-test perception without a model:
   `cd prototype && python3 -c "from tvpilot import Adb; from tvpilot.ui import parse_ui; a=Adb('192.168.8.102:5555'); print(parse_ui(a.ui_dump_xml(), a.current_app()).to_prompt())"`
   Check that the focused element is detected on the real launcher. Fix prototype/tvpilot/ui.py if it isn't.
4. Test the D-pad navigator on the home screen (prototype/tvpilot/navigator.py, `focus_element`) before involving the model.
5. Ask the user for the API details, then run a simple task:
   `cd prototype && python3 main.py --device 192.168.8.102:5555 "Open YouTube"`.

Beyond the prototype, the agreed next work is the tool contract in `protocol/` and the TV daemon in
`apps/tv-daemon/` (decisions A5-A9 in docs/architecture-decisions.md).

## Cautions
- Never buy, rent, subscribe or sign out on the TV without the user's explicit OK (prototype/tvpilot/agent.py enforces a confirmation).
- Ask the user before changing system settings on the TV beyond enabling debugging.

## Working style
- Small, verified commits: one coherent change per commit, `scripts/test.sh` green at every commit.
- Android builds (the TV daemon) use the no-Gradle `build.sh` approach, like the user's earlier TV Helper app:
  - JDK: Homebrew openjdk@17 at `/opt/homebrew/opt/openjdk@17`.
  - SDK pieces in `~/Android/sdk-min`: `android-14` = build-tools 34, `android-10` = platform 29 `android.jar`.
- Never reinstall toolchains that already exist.
