# TVPilot prototype (Python, ADB)

> **FROZEN: reference implementation.** This is the original Python + ADB prototype. It is kept as a working
> reference and test bed and is **not developed further** (see decision A7 in
> [`../docs/architecture-decisions.md`](../docs/architecture-decisions.md)). New work goes into the tool
> contract (`protocol/`) and the TV daemon (`apps/tv-daemon/`), driven by Claude Code in milestone 1 (the
> agent host `apps/host/` is postponed).
> Bug fixes that keep it runnable are fine; new features are not.

An LLM agent that operates **Android TV / Google TV** the way a person with a remote would.
Inspired by Z.ai's Open-AutoGLM (phone agent), redesigned for the TV's focus-based navigation.
In this prototype the Mac drives the TV directly over ADB; in the agreed architecture the TV-side work moves
into an on-TV daemon.

All commands below are run **from this folder** (`prototype/`):

```
cd prototype
python3 main.py --device 192.168.1.50:5555 "Open YouTube, find the newest Thmanyah podcast episode and play it"
```

## How it works

```
 ┌──────────── loop (max 30 steps) ────────────┐
 │ 1. Perceive  uiautomator dump → element list │  (+ screenshot if the model has vision)
 │ 2. Decide    model returns one JSON action   │  any OpenAI-compatible endpoint
 │ 3. Act       ADB key events / launch / type  │
 └──────────────────────────────────────────────┘
```

**What's different from a phone agent:**

| Phone agent (Open-AutoGLM) | TVPilot |
|---|---|
| Taps x,y coordinates | No touch on TV: moves **focus** with the D-pad |
| Model picks coordinates | Model picks an **element id**; `navigator.py` drives focus there, re-reading the screen after each press, detecting dead ends |
| Screenshot is the main input | UI tree with a `FOCUSED` marker is the main input; the screenshot is optional, so text-only models work too |
| — | Media keys built in: play/pause, captions, volume, sleep |
| — | Selecting anything that looks like Buy/Rent/Subscribe/Delete (English and Arabic) needs a human "yes" |

## Setup

1. **On the TV:** Settings → System (or Device Preferences) → About → click *Build* 7 times.
   Then Developer options → turn on **USB debugging** / **Network debugging**.
2. **On your computer:** install Android platform-tools (`adb`), then:
   ```
   adb connect <TV_IP>:5555      # accept the prompt on the TV the first time
   ```
3. **Pick a model.** Anything with an OpenAI-style `/chat/completions` API:
   ```
   # Z.ai GLM (cloud): set the model name to whichever GLM vision model you have access to
   export TVPILOT_BASE_URL=https://api.z.ai/api/paas/v4
   export TVPILOT_MODEL=glm-4.5v
   export TVPILOT_API_KEY=...

   # Local (vLLM / SGLang / Ollama / LM Studio on your Mac)
   export TVPILOT_BASE_URL=http://localhost:8000/v1
   export TVPILOT_MODEL=<your model>
   ```
   Text-only model? Add `--no-vision`.
4. **Run** from `prototype/` (standard library only, no pip packages; written for Python 3.10+, and the offline
   tests also pass on the Mac's Python 3.9):
   ```
   python3 main.py --device <TV_IP>:5555 "Turn on captions"
   python3 main.py --device <TV_IP>:5555          # interactive
   ```

## Tests

From `prototype/`:

```
python3 -m unittest discover -s tests -v
```

Or from the repo root, together with every other suite: `scripts/test.sh`.
These simulate a TV home screen and a scripted model, so they run without a TV or an API key.

## Layout (inside `prototype/`)

```
tvpilot/adb.py        ADB control: keys, launch (Leanback intent), type, screenshot, UI dump
tvpilot/ui.py         uiautomator XML → compact element list with focus state
tvpilot/navigator.py  D-pad pathing to a target element
tvpilot/model.py      OpenAI-compatible client (stdlib only) + robust JSON extraction
tvpilot/prompts.py    System prompt and action schema
tvpilot/agent.py      perceive → decide → act loop, safety confirmation
main.py               CLI
tests/test_offline.py Offline tests (fake TV + scripted model)
```

## Known limits (v0.1)

- **Speed:** `uiautomator dump` takes about 2-2.5 s on the MiTV, so each D-pad step costs about 5 s.
- **Video playback:** players expose little UI, and DRM content screenshots come back black. The agent
  relies on the UI tree and media keys there.
- **Typing:** `adb input text` only handles ASCII. For Arabic, use the app's voice search or install an ADB
  keyboard IME.
- **Compose / custom-drawn UIs** sometimes expose few nodes; the screenshot helps there if the model has vision.

## Original roadmap (superseded)

The prototype's roadmap (on-device AccessibilityService app, voice, app skills, local model, Arabic input) has
been replaced by the agreed architecture in
[`../docs/architecture-decisions.md`](../docs/architecture-decisions.md): an on-TV MCP daemon that executes
`tv_*` tools, driven by Claude Code in milestone 1 (later an agent host on the Mac, then an iOS app).
