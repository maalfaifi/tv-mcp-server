"""Checks the server's real responses (written by ContractDump) against protocol/.

Run by apps/androidtv-mcp-server/test.sh with TVMCP_DUMP_DIR set. Reuses the contract's own validator and result checks
from protocol/tests/test_contract.py, so the server is held to exactly what the examples are held to.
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

DUMP_DIR = os.environ.get("TVMCP_DUMP_DIR", "")
IMPLEMENTED = contract.TASK_TOOLS | {"guide", "info", "snapshot", "list_apps", "launch", "open_link", "back",
               "home", "wait_for", "key", "screenshot", "focus", "select", "media", "volume", "type"}
# Result of calling each tool with {} on the fake TV: None = success, else the error code.
EMPTY_ARGS = {**dict.fromkeys(contract.TASK_TOOLS, "bad-args"), "type": "bad-args", "media": "bad-args", "volume": "bad-args", "launch": "bad-args", "open_link": "bad-args", "wait_for": "bad-args", "key": "bad-args",
              "focus": "bad-args"}
# Expected outcome of every named scenario ContractDump wrote: None = success, else the error code.
SCENARIOS = {
    "task_start.goal": None, "task_heartbeat.renew": None, "task_end.success": None,
    "snapshot.screenshot": None, "snapshot.focus": None, "snapshot.dialog": None,
    "snapshot.small": None, "launch.youtube": None, "snapshot.youtube": None,
    "back.to-launcher": None, "launch.netflix": None, "snapshot.netflix": None,
    "home.from-netflix": None, "home.again": None, "launch.not-installed": "app-not-installed",
    "open_link.youtube-search": None, "open_link.needs-confirmation": "needs-confirmation",
    "open_link.confirmed": None, "snapshot.settings": None, "launch.tvplus": None,
    "wait_for.app": None, "wait_for.text": None, "wait_for.timeout": "timeout",
    "wait_for.playing": None, "wait_for.playing-audio": None, "open_link.no-handler": "app-not-installed",
    "snapshot.accessibility-off": "permission-missing", "info.accessibility-off": None,
    "back.accessibility-off": "permission-missing", "list_apps.accessibility-off": None,
    "home.before-keys": None, "key.down": None, "key.right-x2": None, "key.long-press": None,
    "key.power": "bad-args", "key.long-press-times": "bad-args", "key.waiting-for-user": "permission-missing",
    "key.timeout": "timeout",
    "screenshot.launcher": None, "screenshot.png": None, "key.down-screenshot": None,
    "launch.netflix-again": None, "screenshot.netflix": "capture-blocked", "launch.tvplus-again": None,
    "screenshot.tvplus": None, "screenshot.waiting-for-user": "permission-missing",
    # Stage 3b: focus, select and the safety floor on the fake Google TV home screen.
    "snapshot.grid": None, "focus.predicted": None, "focus.target-stale": "target-stale",
    "focus.target-not-found": "target-not-found", "select.needs-confirmation": "needs-confirmation",
    "select.confirmed": None, "select.reused-confirmation": "needs-confirmation",
    "key.needs-confirmation": "needs-confirmation", "key.confirmed": None, "select.shahid": None,
    "select.focused": None, "focus.apps-tab": None, "focus.home-tab": None,
    "select.ask-again": "needs-confirmation", "select.target-stale": "target-stale",
    "focus.focus-failed": "focus-failed", "type.policy-blocked": "policy-blocked",
    # Stage 4: media (real YouTube media_session dumps), volume, typing.
    "media.pause-session": None, "media.play-session": None, "media.seek-session": None,
    "media.play-key": None, "media.seek-no-session": "action-unsupported",
    "media.seek-without-seconds": "bad-args", "volume.up": None, "volume.set": None,
    "volume.set-without-level": "bad-args", "snapshot.fields": None, "type.set-text": None,
    "type.append": None, "type.ime-arabic": None, "type.submit-needs-confirmation": "needs-confirmation",
    "type.submit-confirmed": None, "type.not-a-field": "not-actionable", "info.with-ime": None,
    # Contract 0.2.0: tv_key sequences.
    "key.sequence": None, "key.sequence-needs-confirmation": "needs-confirmation",
    "key.sequence-confirmed": None, "key.sequence-center-first": "bad-args",
    "key.sequence-with-times": "bad-args",
    # The server's own screen in front (security findings B1, B2).
    "snapshot.own-screen": None, "screenshot.own-screen": "capture-blocked", "key.own-screen": "policy-blocked",
}
# Errors raised after a key may have been sent.
COMMITTED = {"key.timeout", "focus.focus-failed", "key.sequence-needs-confirmation"}


def canonical(v):
    """JSON text with sorted keys: equality that keeps true != 1 and 1 != 1.0."""
    return json.dumps(v, sort_keys=True, ensure_ascii=False)


class ServerResponses(unittest.TestCase):
    # The contract's own checks for a tools/call result (validation, text block, wrapper, images).
    check_call_result = contract.TestExamples.check_call_result
    check_snapshot = contract.TestExamples.check_snapshot

    def setUp(self):
        self.assertTrue(os.path.isdir(DUMP_DIR), "set TVMCP_DUMP_DIR to ContractDump's output")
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
        self.assertEqual(len(result["tools"]), len(IMPLEMENTED))
        self.assertEqual(canonical(result["tools"]), canonical(self.bundle["tools"]))

    def test_initialize(self):
        result = self.response("initialize")
        self.assertEqual(result["protocolVersion"], "2025-06-18")
        self.assertEqual(result["capabilities"], {"tools": {"listChanged": False}})
        self.assertEqual(result["serverInfo"]["name"], "androidtv-mcp-server")
        self.assertEqual(result["serverInfo"]["title"], "Android TV MCP server")
        self.assertEqual(result["instructions"], contract.read_text(os.path.join(ROOT, "protocol", "guide.md")))
        self.assertEqual(result["_meta"], {"tvmcp/contract_version": bundle.contract_version()})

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
        launch = self.response("call.launch.youtube")["structuredContent"]
        self.assertTrue(launch["change"]["epoch_changed"])
        self.assertEqual(launch["snapshot"]["perception"]["tree"], "opaque")
        self.assertEqual(self.response("call.snapshot.netflix")["structuredContent"]["snapshot"]["perception"]["tree"], "none")
        again = self.response("call.home.again")["structuredContent"]
        self.assertFalse(again["change"]["epoch_changed"])
        conf = self.response("call.open_link.needs-confirmation")["structuredContent"]["error"]["details"]["confirmation"]
        self.assertEqual(conf["category"], "settings")
        shot = self.response("call.snapshot.screenshot")["structuredContent"]
        self.assertEqual(shot["capture"]["status"], "ok")
        self.assertEqual(self.response("call.launch.netflix")["structuredContent"]["capture"]["status"], "blocked")
        self.assertEqual(self.response("call.screenshot.tvplus")["structuredContent"]["capture"]["status"], "black")
        self.assertEqual(len(self.response("call.screenshot.launcher")["content"]), 2)
        self.assertEqual(len(self.response("call.key.down-screenshot")["content"]), 2)
        self.assertEqual(self.response("call.key.right-x2")["structuredContent"]["change"]["action"], "Pressed RIGHT x2")
        self.assertEqual(self.response("call.key.waiting-for-user")["structuredContent"]["error"]["details"],
                         {"permission": "local_adb"})
        predicted = self.response("call.focus.predicted")["structuredContent"]["change"]
        self.assertIn("(predicted path)", predicted["action"])
        self.assertEqual(predicted["focus_after"]["label"], "Buy Movie")
        conf = self.response("call.select.needs-confirmation")["structuredContent"]["error"]["details"]["confirmation"]
        self.assertEqual((conf["category"], conf["target"]["ref"], conf["epoch"]), ("purchase", 7, 1))
        self.assertEqual(self.response("call.select.confirmed")["structuredContent"]["via"], "center")
        self.assertEqual(self.response("call.select.shahid")["structuredContent"]["capture"]["status"], "unavailable")
        failed = self.response("call.focus.focus-failed")["structuredContent"]
        self.assertIn("change", failed)
        self.assertEqual(failed["error"]["details"]["focus"]["label"], "Netflix")
        self.assertEqual(self.response("call.key.sequence")["structuredContent"]["change"]["action"],
                         "Pressed DOWN, RIGHT")
        stopped = self.response("call.key.sequence-needs-confirmation")["structuredContent"]
        self.assertEqual(stopped["change"]["action"], "Pressed RIGHT x2, then stopped before CENTER")
        self.assertEqual(stopped["error"]["details"]["confirmation"]["target"]["label"], "Buy Movie")
        info_text = self.response("call.info")["content"][0]["text"]
        self.assertIn("Tools that work in this server build: " + ", ".join(sorted(IMPLEMENTED)) + ".", info_text)
        info = self.response("call.info.accessibility-off")["structuredContent"]
        self.assertFalse(info["capabilities"]["accessibility"])
        self.assertEqual(self.response("call.snapshot.accessibility-off")["structuredContent"]["error"]["details"],
                         {"permission": "accessibility"})

    def test_guide_matches_the_example(self):
        example = contract.load(os.path.join(contract.EXAMPLES_DIR, "guide.output.json"))["payload"]
        self.assertEqual(canonical(self.response("call.guide")), canonical(example))

    def test_bad_args_is_a_valid_error_result(self):
        result = self.response("call.guide.bad-args")
        path, tool = self.tools["guide"]
        self.check_call_result(result, tool, path)
        self.assertEqual(result["structuredContent"]["error"]["code"], "bad-args")


if __name__ == "__main__":
    unittest.main(verbosity=2)
