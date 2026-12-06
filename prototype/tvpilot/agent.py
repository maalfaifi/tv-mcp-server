"""The perceive -> decide -> act loop."""
from __future__ import annotations

import re
import time
from dataclasses import dataclass, field
from typing import Callable, Protocol

from .model import extract_json
from .navigator import focus_element
from .prompts import SYSTEM_PROMPT, build_user_message
from .ui import Screen, parse_ui

# Anything that looks like spending money or changing accounts needs a human yes.
SENSITIVE = re.compile(
    r"\b(buy|rent|purchase|subscribe|pay|checkout|order|upgrade|sign out|log out|delete|reset|factory)\b"
    r"|شراء|استئجار|اشتراك|ادفع|حذف",
    re.I,
)


class Device(Protocol):
    def key(self, name: str, times: int = 1, delay: float = 0.15) -> None: ...
    def type_text(self, text: str) -> None: ...
    def launch(self, package: str) -> None: ...
    def list_tv_apps(self) -> list[str]: ...
    def current_app(self) -> str: ...
    def screenshot_png(self) -> bytes: ...
    def ui_dump_xml(self) -> str: ...


class Model(Protocol):
    def chat(self, system: str, user_text: str, image_png: bytes | None = None) -> str: ...


@dataclass
class AgentConfig:
    max_steps: int = 30
    use_screenshot: bool = True
    settle_seconds: float = 0.8


@dataclass
class StepResult:
    step: int
    action: dict
    outcome: str


@dataclass
class Agent:
    device: Device
    model: Model
    config: AgentConfig = field(default_factory=AgentConfig)
    ask_user: Callable[[str], str] = input
    confirm: Callable[[str], bool] = lambda msg: input(f"{msg} [y/N] ").strip().lower() == "y"
    log: Callable[[str], None] = print

    def read_screen(self) -> Screen:
        return parse_ui(self.device.ui_dump_xml(), app=self.device.current_app())

    def run(self, task: str) -> str:
        history: list[str] = []
        for step in range(1, self.config.max_steps + 1):
            screen = self.read_screen()
            image = None
            screen_text = screen.to_prompt()
            if self.config.use_screenshot:
                try:
                    image = self.device.screenshot_png() or None
                except Exception as e:  # DRM-protected video returns black/failed frames
                    self.log(f"  (screenshot unavailable: {e})")
                if image is None:
                    # Protected apps (e.g. Netflix) block screen capture entirely.
                    screen_text += ("\nNOTE: screen capture is blocked in this app, so there is no screenshot. "
                                    "Navigate with D-pad keys step by step, or use BACK/HOME to leave.")
            reply = self.model.chat(SYSTEM_PROMPT, build_user_message(task, history, screen_text), image)
            try:
                action = extract_json(reply)
            except ValueError as e:
                self.log(f"[{step}] invalid reply: {reply[:200]!r}")
                history.append(f"{step}. INVALID REPLY ({e}). Reply with one JSON object.")
                continue

            name = action.get("action", "")
            self.log(f"[{step}] {name} {_args(action)}  - {action.get('thought', '')}")
            if name == "finish":
                return action.get("summary", "Done.")
            outcome = self.execute(action, screen)
            self.log(f"     -> {outcome}")
            history.append(f"{step}. {name} {_args(action)} -> {outcome}")
            time.sleep(self.config.settle_seconds)
        return f"Stopped after {self.config.max_steps} steps without finishing."

    def execute(self, action: dict, screen: Screen) -> str:
        name = action.get("action")
        try:
            if name in ("focus", "select"):
                el = screen.get(int(action["element"]))
                if el is None:
                    return f"No element #{action['element']} on this screen."
                ok, msg = focus_element(el, self.read_screen, lambda d: self.device.key(d))
                if not ok or name == "focus":
                    return msg
                return self._press_center(el.label, msg)
            if name == "key":
                key = str(action["key"]).upper()
                if key in ("CENTER", "OK", "ENTER"):
                    f = screen.focused
                    return self._press_center(f.label if f else "", "", key, int(action.get("times", 1)))
                self.device.key(key, int(action.get("times", 1)))
                return f"Pressed {key} x{action.get('times', 1)}."
            if name == "type":
                self.device.type_text(str(action["text"]))
                return f"Typed {action['text']!r}."
            if name == "launch":
                apps = self.device.list_tv_apps()
                if apps and action["package"] not in apps:
                    return (f"{action['package']} is not installed. Installed apps: {', '.join(apps)}")
                self.device.launch(str(action["package"]))
                time.sleep(2.0)
                return f"Launched {action['package']}; foreground is now {self.device.current_app()}."
            if name == "list_apps":
                return "Installed apps: " + ", ".join(self.device.list_tv_apps())
            if name == "wait":
                time.sleep(min(float(action.get("seconds", 2)), 15))
                return "Waited."
            if name == "ask_user":
                return "User answered: " + self.ask_user(f"TVPilot asks: {action.get('question')}\n> ")
            return f"Unknown action {name!r}."
        except Exception as e:
            return f"Error: {e}"

    def _press_center(self, label: str, prefix: str, key: str = "CENTER", times: int = 1) -> str:
        if label and SENSITIVE.search(label):
            if not self.confirm(f"TVPilot wants to select \"{label}\". Allow?"):
                return (prefix + " " if prefix else "") + "User declined selecting this. Do not try again; ask or finish."
        self.device.key(key, times)
        return (prefix + " " if prefix else "") + f"Pressed {key} on \"{label}\"."


def _args(action: dict) -> str:
    return " ".join(f"{k}={v}" for k, v in action.items() if k not in ("action", "thought"))
