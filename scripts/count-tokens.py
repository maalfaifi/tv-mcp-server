#!/usr/bin/env python3
"""Count what this server costs an AI: tool list, instructions, typical results and whole tasks.

    apps/androidtv-mcp-server/test.sh                               # writes the server's real responses
    uv run --with tiktoken scripts/count-tokens.py [responses-dir]  # tokens; without tiktoken: characters / 4

Tokenizer: o200k_base (OpenAI's). Claude and Gemini count differently, so compare before with after, not with a bill.
Images are left out. Columns are what a client may put in front of the model for one result: its text (claude.ai,
Gemini, Cursor), its structuredContent (Claude Code, Codex; the text when there is none), or both.
"""
import json
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_DIR = os.path.join(ROOT, "apps", "androidtv-mcp-server", "build", "test", "responses")

SCREENS = ["snapshot.grid", "home.before-keys", "back.to-launcher", "launch.youtube", "snapshot.settings", "snapshot.fields",
           "snapshot.netflix", "key.down", "focus.predicted", "media.pause-session", "volume.up", "type.set-text",
           "wait_for.playing", "select.needs-confirmation", "guide", "info", "list_apps"]
TASKS = {
    "open an app": ["snapshot.grid", "launch.youtube"],
    "search and play a video": ["snapshot.grid", "open_link.youtube-search", "key.down-screenshot", "key.sequence",
                                "wait_for.playing"],
    "change a setting": ["home.before-keys", "open_link.needs-confirmation", "open_link.confirmed", "key.down",
                         "select.needs-confirmation", "select.confirmed"],
}

try:
    import tiktoken
    count = lambda text, _enc=tiktoken.get_encoding("o200k_base"): len(_enc.encode(text, disallowed_special=()))
    TOKENIZER = "o200k_base tokens"
except ImportError:
    count = lambda text: round(len(text) / 4)
    TOKENIZER = "characters / 4 (tiktoken not installed)"


def compact(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


def views(result):
    """(text, structured, both) token counts of one tools/call result."""
    text = "\n".join(c["text"] for c in result["content"] if c["type"] == "text")
    structured = result.get("structuredContent")
    shown = text if structured is None else compact(structured)
    if result.get("isError"):
        shown = text  # Claude Code shows an error's text
    return count(text), count(shown), count(text) + (0 if structured is None else count(compact(structured)))


def main():
    folder = sys.argv[1] if len(sys.argv) > 1 else DEFAULT_DIR

    def result(name):
        with open(os.path.join(folder, name + ".json"), encoding="utf-8") as f:
            return json.load(f)["result"]

    print(TOKENIZER)
    # A model gets a tool's name, description and input schema, not its title or annotations.
    tools = {t["name"]: count(compact({k: t[k] for k in ("name", "description", "inputSchema")}))
             for t in result("tools_list")["tools"]}
    print("\ntools/list %d (%s)" % (sum(tools.values()), ", ".join("%s %d" % t for t in sorted(tools.items(), key=lambda t: -t[1]))))
    instructions = result("initialize")["instructions"]
    print("instructions %d (%d characters; Claude Code cuts at 4096)" % (count(instructions), len(instructions)))

    print("\n%-34s %6s %10s %6s" % ("result", "text", "structured", "both"))
    for name in SCREENS:
        print("%-34s %6d %10d %6d" % ((name,) + views(result("call." + name))))
    print("\ntask (results only)")
    for task, calls in TASKS.items():
        print("%-34s %6d %10d %6d" % ((task,) + tuple(map(sum, zip(*(views(result("call." + c)) for c in calls))))))


if __name__ == "__main__":
    main()
