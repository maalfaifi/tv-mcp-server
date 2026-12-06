"""CLI entry point.

Examples:
  python main.py --device 192.168.1.50:5555 "Open YouTube and play the latest MKBHD video"
  python main.py --device 192.168.1.50:5555 --base-url http://localhost:8000/v1 --model my-local-vlm "Turn on captions"
  python main.py --device 192.168.1.50:5555           # interactive mode
"""
from __future__ import annotations

import argparse
import os
import sys

from tvpilot import Adb, Agent, AgentConfig, ModelClient, ModelConfig


def main() -> int:
    p = argparse.ArgumentParser(description="TVPilot - control Android TV with an LLM agent")
    p.add_argument("task", nargs="?", help="What you want done. Omit for interactive mode.")
    p.add_argument("--device", default=os.getenv("TVPILOT_DEVICE"), help="ip:port for Wi-Fi ADB, or USB serial")
    p.add_argument("--base-url", default=os.getenv("TVPILOT_BASE_URL", "https://api.z.ai/api/paas/v4"),
                   help="OpenAI-compatible endpoint")
    p.add_argument("--model", default=os.getenv("TVPILOT_MODEL", "glm-4.5v"), help="Model name at that endpoint")
    p.add_argument("--api-key", default=os.getenv("TVPILOT_API_KEY", ""))
    p.add_argument("--reasoning-effort", default=os.getenv("TVPILOT_REASONING_EFFORT"),
                   help='Reasoning effort for thinking models, e.g. "low" (faster). Omit for endpoint default')
    p.add_argument("--no-vision", action="store_true", help="Text-only: don't send screenshots")
    p.add_argument("--max-steps", type=int, default=30)
    args = p.parse_args()

    adb = Adb(serial=args.device)
    print(adb.connect())
    model = ModelClient(ModelConfig(base_url=args.base_url, model=args.model, api_key=args.api_key,
                                    vision=not args.no_vision, reasoning_effort=args.reasoning_effort))
    agent = Agent(device=adb, model=model,
                  config=AgentConfig(max_steps=args.max_steps, use_screenshot=not args.no_vision))

    if args.task:
        print("\nResult:", agent.run(args.task))
        return 0
    print("Interactive mode. Type a task, or 'quit'.")
    while True:
        try:
            task = input("\nTask> ").strip()
        except (EOFError, KeyboardInterrupt):
            return 0
        if task.lower() in ("quit", "exit", "q"):
            return 0
        if task:
            print("Result:", agent.run(task))


if __name__ == "__main__":
    sys.exit(main())
