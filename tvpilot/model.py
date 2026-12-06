"""Minimal OpenAI-compatible chat client (standard library only).

Works with any endpoint that speaks /chat/completions: Z.ai's GLM API, a local
vLLM or SGLang server, Ollama's OpenAI endpoint, OpenRouter, etc.
"""
from __future__ import annotations

import base64
import json
import re
import urllib.request
from dataclasses import dataclass


@dataclass
class ModelConfig:
    base_url: str
    model: str
    api_key: str = ""
    temperature: float = 0.1
    # Reasoning models (e.g. GLM via Ollama) count hidden reasoning against max_tokens,
    # so a small limit yields empty or truncated replies.
    max_tokens: int = 4096
    reasoning_effort: str | None = None  # e.g. "low" for faster replies; None = endpoint default
    timeout: float = 90.0
    vision: bool = True  # send screenshots; turn off for text-only models


class ModelClient:
    def __init__(self, cfg: ModelConfig):
        self.cfg = cfg

    def chat(self, system: str, user_text: str, image_png: bytes | None = None) -> str:
        if image_png is not None and self.cfg.vision:
            b64 = base64.b64encode(image_png).decode()
            content = [
                {"type": "text", "text": user_text},
                {"type": "image_url", "image_url": {"url": f"data:image/png;base64,{b64}"}},
            ]
        else:
            content = user_text
        body = {
            "model": self.cfg.model,
            "messages": [{"role": "system", "content": system}, {"role": "user", "content": content}],
            "temperature": self.cfg.temperature,
            "max_tokens": self.cfg.max_tokens,
        }
        if self.cfg.reasoning_effort:
            body["reasoning_effort"] = self.cfg.reasoning_effort
        req = urllib.request.Request(
            self.cfg.base_url.rstrip("/") + "/chat/completions",
            data=json.dumps(body).encode(),
            headers={"Content-Type": "application/json",
                     **({"Authorization": f"Bearer {self.cfg.api_key}"} if self.cfg.api_key else {})},
            method="POST",
        )
        with urllib.request.urlopen(req, timeout=self.cfg.timeout) as resp:
            data = json.loads(resp.read().decode())
        msg = data["choices"][0]["message"]
        return msg.get("content") or ""


def extract_json(text: str) -> dict:
    """Pull the first JSON object out of a model reply (handles ```json fences and <think> blocks)."""
    text = re.sub(r"<think>.*?</think>", "", text, flags=re.S)
    fenced = re.search(r"```(?:json)?\s*(\{.*?\})\s*```", text, flags=re.S)
    if fenced:
        return json.loads(fenced.group(1))
    start = text.find("{")
    if start < 0:
        raise ValueError(f"No JSON object in model reply: {text[:200]!r}")
    depth, in_str, esc = 0, False, False
    for i in range(start, len(text)):
        ch = text[i]
        if in_str:
            if esc:
                esc = False
            elif ch == "\\":
                esc = True
            elif ch == '"':
                in_str = False
        elif ch == '"':
            in_str = True
        elif ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return json.loads(text[start:i + 1])
    raise ValueError(f"Unterminated JSON in model reply: {text[:200]!r}")
