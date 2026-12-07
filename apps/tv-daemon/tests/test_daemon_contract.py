"""Checks the daemon's real responses (written by ContractDump) against protocol/.

Run by apps/tv-daemon/test.sh with TVPILOT_DUMP_DIR set. Reuses the contract's own validator and result checks
from protocol/tests/test_contract.py, so the daemon is held to exactly what the examples are held to.
Standard library only; Python 3.9+.
"""
import json
import os
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(os.path.dirname(HERE)))
sys.path.insert(0, os.path.join(ROOT, "protocol", "tests"))

import test_contract as contract  # noqa: E402  (also puts protocol/ on sys.path for bundle)
import bundle  # noqa: E402

DUMP_DIR = os.environ.get("TVPILOT_DUMP_DIR", "")
IMPLEMENTED = {"tv_guide", "tv_info", "tv_snapshot", "tv_list_apps", "tv_launch", "tv_open_link", "tv_back",
               "tv_home", "tv_wait_for", "tv_key", "tv_screenshot", "tv_focus", "tv_select", "tv_media", "tv_volume", "tv_type"}
# Result of calling each tool with {} on the fake TV: None = success, else the error code.
EMPTY_ARGS = {"tv_type": "bad-args", "tv_media": "bad-args", "tv_volume": "bad-args", "tv_launch": "bad-args", "tv_open_link": "bad-args", "tv_wait_for": "bad-args", "tv_key": "bad-args",
              "tv_focus": "bad-args"}
# Expected outcome of every named scenario ContractDump wrote: None = success, else the error code.
SCENARIOS = {
    "tv_snapshot.screenshot": None, "tv_snapshot.focus": None, "tv_snapshot.dialog": None,
    "tv_snapshot.small": None, "tv_launch.youtube": None, "tv_snapshot.youtube": None,
    "tv_back.to-launcher": None, "tv_launch.netflix": None, "tv_snapshot.netflix": None,
    "tv_home.from-netflix": None, "tv_home.again": None, "tv_launch.not-installed": "app-not-installed",
    "tv_open_link.youtube-search": None, "tv_open_link.needs-confirmation": "needs-confirmation",
    "tv_open_link.confirmed": None, "tv_snapshot.settings": None, "tv_launch.tvplus": None,
    "tv_wait_for.app": None, "tv_wait_for.text": None, "tv_wait_for.timeout": "timeout",
    "tv_wait_for.playing": None, "tv_wait_for.playing-audio": None, "tv_open_link.no-handler": "app-not-installed",
    "tv_snapshot.accessibility-off": "permission-missing", "tv_info.accessibility-off": None,
    "tv_back.accessibility-off": "permission-missing", "tv_list_apps.accessibility-off": None,
    "tv_home.before-keys": None, "tv_key.down": None, "tv_key.right-x2": None, "tv_key.long-press": None,
    "tv_key.power": "bad-args", "tv_key.long-press-times": "bad-args", "tv_key.waiting-for-user": "permission-missing",
    "tv_key.timeout": "timeout",
    "tv_screenshot.launcher": None, "tv_screenshot.png": None, "tv_key.down-screenshot": None,
    "tv_launch.netflix-again": None, "tv_screenshot.netflix": "capture-blocked", "tv_launch.tvplus-again": None,
    "tv_screenshot.tvplus": None, "tv_screenshot.waiting-for-user": "permission-missing",
    # Stage 3b: focus, select and the safety floor on the fake Google TV home screen.
    "tv_snapshot.grid": None, "tv_focus.predicted": None, "tv_focus.target-stale": "target-stale",
    "tv_focus.target-not-found": "target-not-found", "tv_select.needs-confirmation": "needs-confirmation",
    "tv_select.confirmed": None, "tv_select.reused-confirmation": "needs-confirmation",
    "tv_key.needs-confirmation": "needs-confirmation", "tv_key.confirmed": None, "tv_select.shahid": None,
    "tv_select.focused": None, "tv_focus.apps-tab": None, "tv_focus.home-tab": None,
    "tv_select.ask-again": "needs-confirmation", "tv_select.target-stale": "target-stale",
    "tv_focus.focus-failed": "focus-failed", "tv_type.policy-blocked": "policy-blocked",
    # Stage 4: media (real YouTube media_session dumps), volume, typing.
    "tv_media.pause-session": None, "tv_media.play-session": None, "tv_media.seek-session": None,
    "tv_media.play-key": None, "tv_media.seek-no-session": "action-unsupported",
    "tv_media.seek-without-seconds": "bad-args", "tv_volume.up": None, "tv_volume.set": None,
    "tv_volume.set-without-level": "bad-args", "tv_snapshot.fields": None, "tv_type.set-text": None,
    "tv_type.append": None, "tv_type.ime-arabic": None, "tv_type.submit-needs-confirmation": "needs-confirmation",
    "tv_type.submit-confirmed": None, "tv_type.not-a-field": "not-actionable", "tv_info.with-ime": None,
    # Contract 0.2.0: tv_key sequences.
    "tv_key.sequence": None, "tv_key.sequence-needs-confirmation": "needs-confirmation",
    "tv_key.sequence-confirmed": None, "tv_key.sequence-center-first": "bad-args",
    "tv_key.sequence-with-times": "bad-args",
}
# Errors raised after a key may have been sent.
COMMITTED = {"tv_key.timeout", "tv_focus.focus-failed", "tv_key.sequence-needs-confirmation"}


def canonical(v):
    """JSON text with sorted keys: equality that keeps true != 1 and 1 != 1.0."""
    return json.dumps(v, sort_keys=True, ensure_ascii=False)


class DaemonResponses(unittest.TestCase):
    # The contract's own checks for a tools/call result (validation, text block, wrapper, images).
    check_call_result = contract.TestExamples.check_call_result
    check_snapshot = contract.TestExamples.check_snapshot

    def setUp(self):
        self.assertTrue(os.path.isdir(DUMP_DIR), "set TVPILOT_DUMP_DIR to ContractDump's output")
        self.tools = contract.tools()
        self.bundle = bundle.bundle()  # what tools/list serves (no outputSchema)
        self.bundled = {t["name"]: t for t in bundle.bundle(output_schemas=True)["tools"]}

    def response(self, name):
        with open(os.path.join(DUMP_DIR, name + ".json"), encoding="utf-8") as f:
            r = json.load(f)
        self.assertEqual(r["jsonrpc"], "2.0")
        self.assertNotIn("error", r)
        return r["result"]

    def test_tools_list_is_exactly_the_bundle(self):
        result = self.response("tools_list")
        self.assertEqual(set(result), {"tools"})
        self.assertEqual(len(result["tools"]), 16)
        self.assertEqual(canonical(result["tools"]), canonical(self.bundle["tools"]))

    def test_initialize(self):
        result = self.response("initialize")
        self.assertEqual(result["protocolVersion"], "2025-06-18")
        self.assertEqual(result["capabilities"], {"tools": {"listChanged": False}})
        self.assertEqual(result["serverInfo"]["name"], "tvpilot")
        self.assertEqual(result["serverInfo"]["title"], "TVPilot TV daemon")
        self.assertEqual(result["instructions"], contract.read_text(os.path.join(ROOT, "protocol", "guide.md")))
        self.assertEqual(result["_meta"], {"tvpilot/contract_version": bundle.contract_version()})

    def test_every_tool_result_satisfies_its_output_schema(self):
        for name in sorted(self.bundled):
            with self.subTest(tool=name):
                result = self.response("call." + name)
                path, tool = self.tools[name]
                self.check_call_result(result, tool, path)
                if name in IMPLEMENTED:
                    expected = EMPTY_ARGS.get(name)
                    if expected is None:
                        self.assertNotIn("isError", result)
                    else:
                        self.assertEqual(result["structuredContent"]["error"]["code"], expected)
                else:
                    self.assertIs(result["isError"], True)
                    self.assertEqual(result["structuredContent"]["error"]["code"], "action-unsupported")

    def test_scenarios(self):
        for case, expected in sorted(SCENARIOS.items()):
            with self.subTest(case=case):
                result = self.response("call." + case)
                path, tool = self.tools[case.split(".")[0]]
                self.check_call_result(result, tool, path)
                sc = result["structuredContent"]
                if expected is None:
                    self.assertNotIn("isError", result)
                else:
                    self.assertEqual(sc["error"]["code"], expected)
                    self.assertIs(sc["error"]["committed"], case in COMMITTED)
        # Spot checks of the flow.
        launch = self.response("call.tv_launch.youtube")["structuredContent"]
        self.assertTrue(launch["change"]["epoch_changed"])
        self.assertEqual(launch["snapshot"]["perception"]["tree"], "opaque")
        self.assertEqual(self.response("call.tv_snapshot.netflix")["structuredContent"]["snapshot"]["perception"]["tree"], "none")
        again = self.response("call.tv_home.again")["structuredContent"]
        self.assertFalse(again["change"]["epoch_changed"])
        conf = self.response("call.tv_open_link.needs-confirmation")["structuredContent"]["error"]["details"]["confirmation"]
        self.assertEqual(conf["category"], "settings")
        shot = self.response("call.tv_snapshot.screenshot")["structuredContent"]
        self.assertEqual(shot["capture"]["status"], "ok")
        self.assertEqual(self.response("call.tv_launch.netflix")["structuredContent"]["capture"]["status"], "blocked")
        self.assertEqual(self.response("call.tv_screenshot.tvplus")["structuredContent"]["capture"]["status"], "black")
        self.assertEqual(len(self.response("call.tv_screenshot.launcher")["content"]), 2)
        self.assertEqual(len(self.response("call.tv_key.down-screenshot")["content"]), 2)
        self.assertEqual(self.response("call.tv_key.right-x2")["structuredContent"]["change"]["action"], "Pressed RIGHT x2")
        self.assertEqual(self.response("call.tv_key.waiting-for-user")["structuredContent"]["error"]["details"],
                         {"permission": "local_adb"})
        predicted = self.response("call.tv_focus.predicted")["structuredContent"]["change"]
        self.assertIn("(predicted path)", predicted["action"])
        self.assertEqual(predicted["focus_after"]["label"], "Buy Movie")
        conf = self.response("call.tv_select.needs-confirmation")["structuredContent"]["error"]["details"]["confirmation"]
        self.assertEqual((conf["category"], conf["target"]["ref"], conf["epoch"]), ("purchase", 7, 1))
        self.assertEqual(self.response("call.tv_select.confirmed")["structuredContent"]["via"], "center")
        self.assertEqual(self.response("call.tv_select.shahid")["structuredContent"]["capture"]["status"], "unavailable")
        failed = self.response("call.tv_focus.focus-failed")["structuredContent"]
        self.assertIn("change", failed)
        self.assertEqual(failed["error"]["details"]["focus"]["label"], "Netflix")
        self.assertEqual(self.response("call.tv_key.sequence")["structuredContent"]["change"]["action"],
                         "Pressed DOWN, RIGHT")
        stopped = self.response("call.tv_key.sequence-needs-confirmation")["structuredContent"]
        self.assertEqual(stopped["change"]["action"], "Pressed RIGHT x2, then stopped before CENTER")
        self.assertEqual(stopped["error"]["details"]["confirmation"]["target"]["label"], "Buy Movie")
        info = self.response("call.tv_info.accessibility-off")["structuredContent"]
        self.assertFalse(info["capabilities"]["accessibility"])
        self.assertEqual(self.response("call.tv_snapshot.accessibility-off")["structuredContent"]["error"]["details"],
                         {"permission": "accessibility"})

    def test_tv_guide_matches_the_example(self):
        example = contract.load(os.path.join(contract.EXAMPLES_DIR, "tv_guide.output.json"))["payload"]
        self.assertEqual(canonical(self.response("call.tv_guide")), canonical(example))

    def test_bad_args_is_a_valid_error_result(self):
        result = self.response("call.tv_guide.bad-args")
        path, tool = self.tools["tv_guide"]
        self.check_call_result(result, tool, path)
        self.assertEqual(result["structuredContent"]["error"]["code"], "bad-args")


if __name__ == "__main__":
    unittest.main(verbosity=2)
