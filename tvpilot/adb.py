"""Thin ADB wrapper for controlling an Android TV device.

Everything goes through the `adb` binary, so it works over USB or Wi-Fi
(`adb connect 192.168.1.50:5555`). No third-party Python packages needed.
"""
from __future__ import annotations

import re
import shlex
import subprocess
import time

# Android KeyEvent codes most useful on a TV remote.
KEYCODES = {
    "UP": 19, "DOWN": 20, "LEFT": 21, "RIGHT": 22,
    "CENTER": 23, "OK": 23, "ENTER": 66,
    "BACK": 4, "HOME": 3, "MENU": 82, "SETTINGS": 176,
    "PLAY_PAUSE": 85, "PLAY": 126, "PAUSE": 127, "STOP": 86,
    "NEXT": 87, "PREVIOUS": 88, "FAST_FORWARD": 90, "REWIND": 89,
    "VOLUME_UP": 24, "VOLUME_DOWN": 25, "MUTE": 164,
    "CHANNEL_UP": 166, "CHANNEL_DOWN": 167,
    "SEARCH": 84, "CAPTIONS": 175, "GUIDE": 172, "INFO": 165,
    "POWER": 26, "SLEEP": 223, "WAKEUP": 224, "DEL": 67,
}


class AdbError(RuntimeError):
    pass


class Adb:
    def __init__(self, serial: str | None = None, adb_path: str = "adb", timeout: float = 20.0):
        self.serial = serial
        self.adb_path = adb_path
        self.timeout = timeout

    # ---- low level -------------------------------------------------------
    def _base(self) -> list[str]:
        cmd = [self.adb_path]
        if self.serial:
            cmd += ["-s", self.serial]
        return cmd

    def run(self, *args: str, binary: bool = False, check: bool = True):
        proc = subprocess.run(self._base() + list(args), capture_output=True, timeout=self.timeout)
        if check and proc.returncode != 0:
            raise AdbError(f"adb {' '.join(args)} failed: {proc.stderr.decode(errors='replace').strip()}")
        return proc.stdout if binary else proc.stdout.decode(errors="replace")

    def shell(self, command: str, check: bool = True) -> str:
        return self.run("shell", command, check=check)

    def connect(self) -> str:
        if self.serial and ":" in self.serial:
            out = subprocess.run([self.adb_path, "connect", self.serial], capture_output=True,
                                 timeout=self.timeout).stdout.decode(errors="replace")
            if "connected" not in out:
                raise AdbError(f"Could not connect to {self.serial}: {out.strip()}")
            return out.strip()
        return "using USB / default device"

    # ---- input -----------------------------------------------------------
    def key(self, name: str, times: int = 1, delay: float = 0.15) -> None:
        name = name.upper()
        if name not in KEYCODES:
            raise ValueError(f"Unknown key {name!r}. Known: {', '.join(sorted(KEYCODES))}")
        for _ in range(max(1, times)):
            self.shell(f"input keyevent {KEYCODES[name]}")
            time.sleep(delay)

    def type_text(self, text: str) -> None:
        # `input text` needs spaces as %s and shell-special chars escaped.
        # Non-ASCII (e.g. Arabic) is not supported by `input text`; see README.
        escaped = text.replace("%", "\\%").replace(" ", "%s")
        self.shell(f"input text {shlex.quote(escaped)}")

    # ---- apps ------------------------------------------------------------
    def launch(self, package: str) -> None:
        # Prefer the TV (Leanback) launcher intent, fall back to the phone one.
        out = self.shell(f"monkey -p {shlex.quote(package)} -c android.intent.category.LEANBACK_LAUNCHER 1",
                         check=False)
        if "No activities found" in out or "aborted" in out.lower():
            self.shell(f"monkey -p {shlex.quote(package)} -c android.intent.category.LAUNCHER 1", check=False)

    def list_packages(self, third_party_only: bool = True) -> list[str]:
        out = self.shell("pm list packages" + (" -3" if third_party_only else ""))
        return sorted(line.split(":", 1)[1].strip() for line in out.splitlines() if line.startswith("package:"))

    def list_tv_apps(self) -> list[str]:
        """Packages that show up in the TV launcher, preinstalled ones included (YouTube, Netflix...)."""
        out = self.shell("cmd package query-activities --brief -a android.intent.action.MAIN "
                         "-c android.intent.category.LEANBACK_LAUNCHER", check=False)
        pkgs = {m.group(1) for m in re.finditer(r"^\s*([a-zA-Z0-9_.]+)/", out, flags=re.M)}
        return sorted(pkgs) or self.list_packages()

    def current_app(self) -> str:
        out = self.shell("dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'", check=False)
        m = re.search(r"([a-zA-Z0-9_.]+)/[a-zA-Z0-9_.$]+", out)
        return m.group(1) if m else "unknown"

    # ---- perception ------------------------------------------------------
    def screenshot_png(self) -> bytes:
        data = self.run("exec-out", "screencap", "-p", binary=True)
        # Some vendor builds (e.g. Xiaomi MiTV) print debug lines to stdout before the PNG.
        start = data.find(b"\x89PNG")
        return data[start:] if start > 0 else data

    def ui_dump_xml(self) -> str:
        # Dumping to /sdcard and reading back is the most portable method on TV builds.
        self.shell("uiautomator dump /sdcard/tvpilot_ui.xml", check=False)
        xml = self.shell("cat /sdcard/tvpilot_ui.xml", check=False)
        start = xml.find("<?xml")
        return xml[start:] if start >= 0 else xml
