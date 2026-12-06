"""Offline tests: a simulated TV home screen (2 rows of cards) plus a scripted model.

Run:  python -m unittest discover -s tests -v
"""
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from tvpilot.agent import Agent, AgentConfig  # noqa: E402
from tvpilot.model import extract_json  # noqa: E402
from tvpilot.navigator import focus_element  # noqa: E402
from tvpilot.ui import parse_ui  # noqa: E402

ROWS = [["Home", "Search", "Settings"], ["YouTube", "Netflix", "Shahid", "Buy Movie"]]


class FakeTV:
    """Grid of focusable cards; arrow keys move focus like a real Leanback launcher."""

    def __init__(self):
        self.r, self.c = 0, 0
        self.keys: list[str] = []
        self.launched: list[str] = []

    def key(self, name, times=1, delay=0):
        for _ in range(times):
            self.keys.append(name)
            if name == "DOWN" and self.r < len(ROWS) - 1:
                self.r += 1
                self.c = min(self.c, len(ROWS[self.r]) - 1)
            elif name == "UP" and self.r > 0:
                self.r -= 1
                self.c = min(self.c, len(ROWS[self.r]) - 1)
            elif name == "RIGHT" and self.c < len(ROWS[self.r]) - 1:
                self.c += 1
            elif name == "LEFT" and self.c > 0:
                self.c -= 1

    def ui_dump_xml(self):
        nodes = []
        for ri, row in enumerate(ROWS):
            for ci, label in enumerate(row):
                l, t = 100 + ci * 300, 100 + ri * 300
                focused = "true" if (ri, ci) == (self.r, self.c) else "false"
                nodes.append(
                    f'<node class="android.widget.FrameLayout" text="" resource-id="card" focusable="true" '
                    f'focused="{focused}" bounds="[{l},{t}][{l + 250},{t + 200}]">'
                    f'<node class="android.widget.TextView" text="{label}" focusable="false" '
                    f'bounds="[{l + 10},{t + 150}][{l + 240},{t + 190}]"/></node>'
                )
        return f'<?xml version="1.0"?><hierarchy rotation="0"><node class="root" bounds="[0,0][1920,1080]">' \
               f'{"".join(nodes)}</node></hierarchy>'

    def current_app(self):
        return "com.google.android.tvlauncher"

    def screenshot_png(self):
        return b""

    def type_text(self, text):
        pass

    def launch(self, package):
        self.launched.append(package)

    def list_tv_apps(self):
        return ["com.google.android.youtube.tv", "com.netflix.ninja"]


class ScriptedModel:
    def __init__(self, replies):
        self.replies = list(replies)
        self.prompts = []

    def chat(self, system, user_text, image_png=None):
        self.prompts.append(user_text)
        return self.replies.pop(0)


def card_id(screen, label):
    return next(e.id for e in screen.elements if e.focusable and e.label == label)


class TestParsing(unittest.TestCase):
    def test_cards_take_child_text_and_focus(self):
        s = parse_ui(FakeTV().ui_dump_xml())
        self.assertEqual(s.focused.label, "Home")
        self.assertIn("Shahid", [e.label for e in s.elements if e.focusable])

    def test_extract_json_variants(self):
        self.assertEqual(extract_json('```json\n{"action":"key","key":"UP"}\n```')["key"], "UP")
        self.assertEqual(extract_json('<think>hmm {x}</think> Sure: {"action":"finish","summary":"a}b"}')["summary"], "a}b")


class TestNavigation(unittest.TestCase):
    def test_reaches_card_in_other_row(self):
        tv = FakeTV()
        read = lambda: parse_ui(tv.ui_dump_xml())
        target = read().get(card_id(read(), "Shahid"))
        ok, msg = focus_element(target, read, tv.key)
        self.assertTrue(ok, msg)
        self.assertEqual((tv.r, tv.c), (1, 2))
        self.assertLessEqual(len(tv.keys), 4)

    def test_reaches_card_moving_left_and_up(self):
        tv = FakeTV()
        tv.r, tv.c = 1, 3
        read = lambda: parse_ui(tv.ui_dump_xml())
        ok, msg = focus_element(read().get(card_id(read(), "Search")), read, tv.key)
        self.assertTrue(ok, msg)
        self.assertEqual((tv.r, tv.c), (0, 1))

    def test_leaves_top_row_before_moving_sideways(self):
        # On Google TV, RIGHT on the top tab bar switches tabs, so go DOWN first.
        tv = FakeTV()
        read = lambda: parse_ui(tv.ui_dump_xml())
        ok, msg = focus_element(read().get(card_id(read(), "Shahid")), read, tv.key)
        self.assertTrue(ok, msg)
        self.assertEqual(tv.keys[0], "DOWN")

    def test_fixed_focus_carousel_scrolls_under_focus(self):
        # Google TV rows keep focus in the first slot and scroll items under it.
        items = ["A", "B", "C", "D", "E"]
        state = {"i": 0, "keys": []}

        def dump():
            nodes = []
            for slot, label in enumerate(items[state["i"]:]):
                l = 100 + slot * 300
                f = "true" if slot == 0 else "false"
                nodes.append(f'<node class="android.widget.FrameLayout" text="" content-desc="{label}" '
                             f'focusable="true" focused="{f}" bounds="[{l},100][{l + 250},300]"/>')
            return f'<?xml version="1.0"?><hierarchy><node class="root" bounds="[0,0][1920,1080]">' \
                   f'{"".join(nodes)}</node></hierarchy>'

        def key(name):
            state["keys"].append(name)
            if name == "RIGHT" and state["i"] < len(items) - 1:
                state["i"] += 1

        read = lambda: parse_ui(dump())
        target = next(e for e in read().elements if e.label == "D")
        ok, msg = focus_element(target, read, key)
        self.assertTrue(ok, msg)
        self.assertEqual(state["keys"], ["RIGHT"] * 3)


class TestAgentLoop(unittest.TestCase):
    def make(self, replies, confirm=True):
        tv = FakeTV()
        model = ScriptedModel(replies)
        agent = Agent(device=tv, model=model, config=AgentConfig(settle_seconds=0, use_screenshot=False),
                      confirm=lambda m: confirm, log=lambda m: None)
        return tv, model, agent

    def test_select_then_finish(self):
        sid = card_id(parse_ui(FakeTV().ui_dump_xml()), "Netflix")
        tv, model, agent = self.make([
            f'{{"thought":"open it","action":"select","element":{sid}}}',
            '{"action":"finish","summary":"Opened Netflix"}',
        ])
        self.assertEqual(agent.run("open netflix"), "Opened Netflix")
        self.assertEqual(tv.keys[-1], "CENTER")
        self.assertIn("Pressed CENTER", model.prompts[1])

    def test_sensitive_select_is_blocked_without_consent(self):
        bid = card_id(parse_ui(FakeTV().ui_dump_xml()), "Buy Movie")
        tv, model, agent = self.make([
            f'{{"action":"select","element":{bid}}}',
            '{"action":"finish","summary":"stopped"}',
        ], confirm=False)
        agent.run("buy the movie")
        self.assertNotIn("CENTER", tv.keys)
        self.assertIn("User declined", model.prompts[1])

    def test_bad_json_is_reported_back(self):
        tv, model, agent = self.make(["I think I should press up", '{"action":"finish","summary":"ok"}'])
        self.assertEqual(agent.run("x"), "ok")
        self.assertIn("INVALID REPLY", model.prompts[1])


if __name__ == "__main__":
    unittest.main()


class TestRealAppQuirks(unittest.TestCase):
    def test_opaque_app_tree_gets_a_note(self):
        # YouTube / Prime Video on Android TV expose only unlabeled views.
        xml = ('<?xml version="1.0"?><hierarchy><node class="android.view.View" text="" content-desc="" '
               'focusable="true" focused="true" bounds="[0,0][1920,1080]"/></hierarchy>')
        self.assertIn("exposes no labeled elements", parse_ui(xml).to_prompt())
        self.assertNotIn("exposes no labeled elements", parse_ui(FakeTV().ui_dump_xml()).to_prompt())

    def test_blocked_screen_capture_is_reported(self):
        # Netflix returns an empty screenshot; the model should be told instead of getting no image silently.
        tv = FakeTV()
        model = ScriptedModel(['{"action":"finish","summary":"ok"}'])
        agent = Agent(device=tv, model=model, config=AgentConfig(settle_seconds=0, use_screenshot=True),
                      confirm=lambda m: True, log=lambda m: None)
        agent.run("x")
        self.assertIn("screen capture is blocked", model.prompts[0])
