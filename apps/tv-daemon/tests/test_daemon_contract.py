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
IMPLEMENTED = {"tv_guide", "tv_info"}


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
                    self.assertNotIn("isError", result)
                else:
                    self.assertIs(result["isError"], True)
                    self.assertEqual(result["structuredContent"]["error"]["code"], "action-unsupported")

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
