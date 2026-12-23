package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import app.androidtv.mcpserver.core.legacy.LegacyPlatform;
import app.androidtv.mcpserver.core.legacy.LocalAdb;
import app.androidtv.mcpserver.core.legacy.MediaDumpTest;

/**
 * What each tool sends on either path of the shipped platform: ADB when the link is connected, else global actions,
 * focus moves and AudioManager. {@link ToolBehaviorTest} holds what is the same on both.
 */
public class PlatformPathTest {
    private final FakeTv tv = new FakeTv();
    private final FakeInput input = new FakeInput();
    private final McpServer server;

    public PlatformPathTest() throws Exception {
        server = RealContract.server(tv, Platforms.legacy(input, Platforms.parts(tv.adb, tv.codec)));
        LegacyPlatform.override(LegacyPlatform.AUTO);
    }

    private Map<String, Object> call(String tool, String args) {
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":"
                + "\"" + tool + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8));
        T.eq(200, r.httpStatus);
        return map(r.body.get("result"));
    }

    private static Map<String, Object> ok(Map<String, Object> r) {
        T.check(!r.containsKey("isError"), "success: " + r);
        return map(r.get("structuredContent"));
    }

    private static Map<String, Object> error(Map<String, Object> r) {
        T.eq(true, r.get("isError"));
        return map(map(r.get("structuredContent")).get("error"));
    }

    private static void needsUsbDebugging(Map<String, Object> e) {
        T.eq("permission-missing", e.get("code"));
        T.eq("local_adb", map(e.get("details")).get("permission"));
        T.contains((String) e.get("message"), "needs USB debugging");
    }

    private void adbOff() {
        tv.adb.status = new LocalAdb.Status(LocalAdb.UNAVAILABLE, "nothing listens on the TV's ADB port");
    }

    /** Left, Mid (focused), Right in a row; Below under Mid. */
    private void showRow() {
        UiNode left = SnapshotTest.button("left", "Left", 100, 100, 300, 160);
        UiNode mid = SnapshotTest.button("mid", "Mid", 400, 100, 600, 160);
        mid.focused = true;
        UiNode right = SnapshotTest.button("right", "Right", 700, 100, 900, 160);
        UiNode below = SnapshotTest.button("below", "Below", 400, 300, 600, 360);
        tv.cache.put("row", SnapshotTest.screen("com.example.app", "com.example.app.Main", left, mid, right, below));
        tv.show("row");
    }

    /** What the app does with ACTION_FOCUS: focus lands on these nodes, one per request (the last one repeats). */
    private void focusLandsOn(String... ids) {
        tv.acceptNodeActions = true;
        int[] n = {0};
        tv.onNodeAction = action -> {
            String id = ids[Math.min(n[0]++, ids.length - 1)];
            for (UiNode c : tv.cache.get("row").windows.get(0).root.children) c.focused = id.equals(c.id);
        };
    }

    private String hint() {
        return (String) map(map(ok(call("snapshot", "{}")).get("snapshot")).get("perception")).get("hint");
    }

    private int ref(String label) {
        for (Object o : (List<?>) map(ok(call("snapshot", "{}")).get("snapshot")).get("elements")) {
            if (label.equals(map(o).get("label"))) return ((Number) map(o).get("ref")).intValue();
        }
        throw new AssertionError("no element " + label);
    }

    private void showRent() {
        UiNode rent = SnapshotTest.button("rent", "Rent HD $3.99", 100, 100, 600, 160);
        rent.focused = true;
        UiNode trailer = SnapshotTest.button("tr", "Trailer", 700, 100, 1000, 160);
        tv.cache.put("rent", SnapshotTest.screen("com.google.android.videos", "com.google.android.videos.Details",
                rent, trailer));
        tv.show("rent");
    }

    // ---------------------------------------------------------------------------------- ladder selection

    public void testAdbConnectedUsesAdb() {
        ok(call("key", "{\"key\":\"DOWN\"}"));
        T.eq("shell:input keyevent 20", tv.adb.last());
        T.eq(0, input.calls.size());
    }

    public void testAdbDownBackAndHomeAreGlobalActions() {
        adbOff();
        ok(call("key", "{\"key\":\"BACK\"}"));
        ok(call("key", "{\"key\":\"HOME\"}"));
        T.eq(Arrays.asList("global 1", "global 2"), input.calls);
        T.eq(0, tv.adb.ran.size());
    }

    public void testWaitingForUserFallsBackToo() {
        tv.adb.status = new LocalAdb.Status(LocalAdb.WAITING_FOR_USER, "prompt");
        ok(call("key", "{\"key\":\"BACK\"}"));
        T.eq(Arrays.asList("global 1"), input.calls);
    }

    public void testApi33DpadIsGlobalActions() {
        adbOff();
        input.sdk = 33;
        showRow();
        ok(call("key", "{\"keys\":[\"UP\",\"DOWN\",\"LEFT\",\"RIGHT\"]}"));
        ok(call("key", "{\"key\":\"DOWN\",\"times\":2}"));
        ok(call("key", "{\"key\":\"CENTER\"}"));
        T.eq(Arrays.asList("global 16", "global 17", "global 18", "global 19", "global 17", "global 17", "global 20"),
                input.calls);
        T.eq(0, tv.nodeActions.size());
    }

    public void testBelow33ArrowsMoveFocusAlongTheTree() {
        adbOff();
        tv.acceptNodeActions = true;
        showRow();
        ok(call("key", "{\"key\":\"RIGHT\"}"));
        ok(call("key", "{\"key\":\"LEFT\"}"));
        ok(call("key", "{\"key\":\"DOWN\"}"));
        T.eq(Arrays.asList("focus 41 right", "focus 41 left", "focus 41 below"), tv.nodeActions);
        T.eq(0, input.calls.size());
    }

    public void testBelow33CenterClicksTheFocusedElement() {
        adbOff();
        tv.acceptNodeActions = true;
        showRow();
        ok(call("key", "{\"key\":\"CENTER\"}"));
        T.eq(Arrays.asList("click 41 mid"), tv.nodeActions);
    }

    public void testBelow33NoNeighborOrRefusedFocusIsAnError() {
        adbOff();
        tv.acceptNodeActions = true;
        showRow();
        needsUsbDebugging(error(call("key", "{\"key\":\"UP\"}")));
        tv.acceptNodeActions = false;
        Map<String, Object> e = error(call("key", "{\"key\":\"RIGHT\"}"));
        needsUsbDebugging(e);
        T.contains((String) e.get("message"), "refused");
        T.eq(false, e.get("committed"));
    }

    public void testOpaqueTreeIsAnError() {
        adbOff();
        tv.acceptNodeActions = true;
        tv.show("netflix");
        Map<String, Object> e = error(call("key", "{\"key\":\"DOWN\"}"));
        needsUsbDebugging(e);
        T.contains((String) e.get("message"), "no usable accessibility tree");
        T.eq(false, e.get("committed"));
        needsUsbDebugging(error(call("key", "{\"key\":\"CENTER\"}")));
        T.eq(0, tv.nodeActions.size());
    }

    public void testKeysWithoutAnAccessibilityActionAreErrors() {
        adbOff();
        needsUsbDebugging(error(call("key", "{\"key\":\"MENU\"}")));
        needsUsbDebugging(error(call("key", "{\"key\":\"DEL\"}")));
        needsUsbDebugging(error(call("key", "{\"key\":\"BACK\",\"long_press\":true}")));
        T.eq(0, input.calls.size());
    }

    /** An error after earlier keys went through: committed, and the text and the change summary say so. */
    private static void stoppedAfterEarlierKeys(String action, Map<String, Object> r) {
        Map<String, Object> e = error(r);
        T.eq(true, e.get("committed"));
        String message = (String) e.get("message");
        T.contains(message, "Earlier ");
        T.contains(message, "went through");
        T.check(!message.contains("Nothing was"), message);
        T.eq(action, map(map(r.get("structuredContent")).get("change")).get("action"));
    }

    public void testASequenceThatStopsPartwaySaysTheEarlierKeysWentThrough() {
        adbOff();
        Map<String, Object> r = call("key", "{\"keys\":[\"BACK\",\"MENU\",\"HOME\"]}");
        needsUsbDebugging(error(r));
        stoppedAfterEarlierKeys("Pressed BACK, then stopped at MENU", r);
        T.eq(Arrays.asList("global 1"), input.calls);

        input.accept = false; // the media key and every later global action are refused
        r = call("key", "{\"keys\":[\"PLAY\",\"BACK\"]}");
        T.eq(false, error(r).get("committed"));
        T.contains((String) error(r).get("message"), "Nothing was pressed.");

        input.accept = true;
        input.refuseAfter = input.calls.size() + 1;
        stoppedAfterEarlierKeys("Pressed BACK, then stopped at HOME", call("key", "{\"keys\":[\"BACK\",\"HOME\"]}"));
    }

    public void testRepeatedPressesThatStopPartwaySaySo() {
        adbOff();
        input.sdk = 33;
        input.refuseAfter = 1;
        stoppedAfterEarlierKeys("Pressed DOWN 1 of 3 times, then stopped", call("key", "{\"key\":\"DOWN\",\"times\":3}"));
    }

    public void testAccessibilityTurnedOffPartwaySaysTheEarlierKeysWentThrough() {
        adbOff();
        for (String second : new String[] {"HOME", "CENTER", "DOWN"}) { // an action, the safety floor, a focus move
            tv.accessibility = true;
            input.accept = true;
            input.calls.clear();
            input.onAction = () -> {
                tv.accessibility = false;
                input.accept = false;
            };
            // BACK itself goes through; the service is off right after it.
            Map<String, Object> e = error(call("key", "{\"keys\":[\"BACK\",\"" + second + "\"]}"));
            T.eq("permission-missing", e.get("code"));
            T.eq("accessibility", map(e.get("details")).get("permission"));
            T.eq(true, e.get("committed"));
            T.contains((String) e.get("message"), "Earlier steps of this call went through");
        }
    }

    public void testNavigationThatStopsPartwaySaysTheEarlierKeysWentThrough() {
        adbOff();
        input.sdk = 33;
        showRow(); // the fake never moves focus: the navigator presses more than once
        int right = ref("Right");
        for (String tool : new String[] {"focus", "select"}) {
            input.calls.clear();
            input.refuseAfter = 1;
            stoppedAfterEarlierKeys("Tried to move focus to [" + right + "]", call(tool, "{\"ref\":" + right + "}"));
        }
    }

    public void testFocusThatLandsElsewhereIsAskedForOnceMore() {
        adbOff();
        showRow();
        int right = ref("Right");
        focusLandsOn("left", "right"); // a container gives focus to the child that had it last
        ok(call("focus", "{\"ref\":" + right + "}"));
        T.eq(Arrays.asList("focus 41 right", "focus 41 right"), tv.nodeActions);
    }

    public void testFocusThatStaysElsewhereSaysItMoved() {
        adbOff();
        showRow();
        int right = ref("Right");
        focusLandsOn("left");
        Map<String, Object> r = call("focus", "{\"ref\":" + right + "}");
        needsUsbDebugging(error(r));
        stoppedAfterEarlierKeys("Tried to move focus to [" + right + "]", r);
        Map<String, Object> change = map(map(r.get("structuredContent")).get("change"));
        T.eq("Left", map(change.get("focus_after")).get("label"));
        T.eq(2, tv.nodeActions.size()); // never more than one more try
    }

    public void testRefusedFocusSentNothing() {
        adbOff();
        showRow();
        Map<String, Object> e = error(call("focus", "{\"ref\":" + ref("Right") + "}"));
        T.eq(false, e.get("committed"));
        T.contains((String) e.get("message"), "Nothing was sent.");
        T.eq(1, tv.nodeActions.size());
    }

    public void testSelectWhoseCenterFailsDoesNotClaimThePress() {
        adbOff();
        input.sdk = 33;
        showRow();
        // The first arrow lands on the target; CENTER is refused.
        input.onAction = () -> {
            for (UiNode n : tv.cache.get("row").windows.get(0).root.children) n.focused = "right".equals(n.id);
        };
        input.refuseAfter = 1;
        int right = ref("Right");
        Map<String, Object> r = call("select", "{\"ref\":" + right + "}");
        stoppedAfterEarlierKeys("Focused [" + right + "] with RIGHT (predicted path), then tried to press CENTER", r);
        T.eq(Arrays.asList("global 19", "global 20"), input.calls);
    }

    /** The no-ADB platform on its own, as a TV without the legacy platform runs it. */
    public void testTheStandardPlatformAloneNeverMentionsAdb() throws Exception {
        McpServer standard = RealContract.server(tv, Platforms.standard(input));
        for (String[] c : new String[][] {{"key", "{\"key\":\"MENU\"}"}, {"media", "{\"cmd\":\"seek_to\",\"seconds\":5}"}}) {
            Map<String, Object> r = map(standard.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                    + "\"params\":{" + T.DATA + "\"name\":\"" + c[0] + "\",\"arguments\":" + c[1] + "}}")
                    .getBytes(StandardCharsets.UTF_8)).body.get("result"));
            Map<String, Object> e = error(r);
            T.eq("action-unsupported", e.get("code"));
            T.eq(false, e.get("committed"));
            String message = (String) e.get("message");
            T.contains(message, "is not supported on this TV");
            T.contains(message, "Nothing was sent.");
            T.check(!message.contains("ADB") && !message.contains("USB"), message);
        }
    }

    public void testDebugOverrideForcesEitherPath() {
        try {
            T.eq(true, LegacyPlatform.override(LegacyPlatform.ACCESSIBILITY));
            ok(call("key", "{\"key\":\"BACK\"}"));
            T.eq(Arrays.asList("global 1"), input.calls);
            T.eq(0, tv.adb.ran.size());
            T.eq(true, LegacyPlatform.override(LegacyPlatform.ADB));
            tv.adb.status = new LocalAdb.Status(LocalAdb.WAITING_FOR_USER, "prompt");
            Map<String, Object> e = error(call("key", "{\"key\":\"BACK\"}"));
            T.eq("permission-missing", e.get("code"));
            T.contains((String) e.get("message"), "Allow USB debugging?");
            T.eq(1, input.calls.size());
            T.eq(false, LegacyPlatform.override("both"));
        } finally {
            LegacyPlatform.override(LegacyPlatform.AUTO);
        }
    }

    // ---------------------------------------------------------------------------------- advice on blind screens

    public void testAdviceOnlyNamesWhatWorksNow() {
        tv.show("youtube");
        T.contains(hint(), "request a screenshot and navigate with tv_key");
        adbOff();
        String links = "use tv_open_link deep links, tv_back and tv_home";
        T.contains(hint(), links);
        String refused = (String) error(call("select", "{\"ref\":1}")).get("message");
        T.contains(refused, links);
        for (String s : new String[] {hint(), refused}) T.check(!s.contains("request a screenshot"), s);
        input.sdk = 31; // screenshots, still no arrows: seeing is not pressing
        refused = (String) error(call("select", "{\"ref\":1}")).get("message");
        for (String s : new String[] {hint(), refused}) {
            T.contains(s, "request a screenshot to see it");
            T.contains(s, links);
            T.check(!s.contains("tv_key"), s);
        }
        input.sdk = 33;
        T.contains(hint(), "request a screenshot and navigate with tv_key");
    }

    public void testUnlabeledElementsSuggestAScreenshotOnlyWhenThereIsOne() {
        tv.show("movieboxpro");
        T.contains(hint(), "check with a screenshot");
        adbOff();
        T.contains(hint(), "a guess at what it is");
        T.check(!hint().contains("screenshot"), hint());
    }

    // ---------------------------------------------------------------------------------- media and volume

    public void testMediaKeysThroughAudioManager() {
        adbOff();
        Map<String, Object> sc = ok(call("media", "{\"cmd\":\"pause\"}"));
        T.eq("key", sc.get("via"));
        ok(call("key", "{\"key\":\"PLAY_PAUSE\"}"));
        T.eq(Arrays.asList("media 127", "media 85"), input.calls);
        needsUsbDebugging(error(call("media", "{\"cmd\":\"seek_relative\",\"seconds\":10}")));
        T.eq(0, tv.adb.ran.size());
    }

    public void testMediaUsesAdbWhenConnected() {
        ok(call("media", "{\"cmd\":\"pause\"}"));
        T.eq(0, input.calls.size());
        T.eq("shell:input keyevent 127", tv.adb.last());
    }

    public void testVolumeThroughAudioManager() {
        adbOff();
        Map<String, Object> v = map(ok(call("volume", "{\"cmd\":\"up\"}")).get("volume"));
        T.eq(Json.obj("level", 40, "muted", false, "controllable", true), v);
        ok(call("volume", "{\"cmd\":\"set\",\"level\":50}"));
        ok(call("volume", "{\"cmd\":\"mute\"}"));
        T.eq(false, map(ok(call("volume", "{\"cmd\":\"unmute\"}")).get("volume")).get("muted"));
        ok(call("key", "{\"key\":\"VOLUME_DOWN\"}"));
        T.eq(Arrays.asList("adjust 1", "set 8", "adjust -100", "adjust 100", "adjust -1"), input.calls);
        T.eq(0, tv.adb.ran.size());
    }

    // ---------------------------------------------------------------------------------- safety floor

    public void testSafetyFloorStillGuardsCenterBelow33() {
        adbOff();
        tv.acceptNodeActions = true;
        showRent();
        Map<String, Object> e = error(call("key", "{\"key\":\"CENTER\"}"));
        T.eq("needs-confirmation", e.get("code"));
        T.eq(0, tv.nodeActions.size());
        ok(call("key", "{\"key\":\"CENTER\",\"confirmed\":true}"));
        T.eq(Arrays.asList("click 41 rent"), tv.nodeActions);
    }

    public void testSafetyFloorStillGuardsCenterOnApi33() {
        adbOff();
        input.sdk = 33;
        showRent();
        T.eq("needs-confirmation", error(call("key", "{\"key\":\"CENTER\"}")).get("code"));
        T.eq("needs-confirmation", error(call("key", "{\"keys\":[\"LEFT\",\"CENTER\"]}")).get("code"));
        T.eq(Arrays.asList("global 18"), input.calls); // LEFT went, CENTER did not
        ok(call("key", "{\"key\":\"CENTER\",\"confirmed\":true}"));
        T.eq(Arrays.asList("global 18", "global 20"), input.calls);
    }

    // ---------------------------------------------------------------------------------- tv_info

    public void testInfoSaysWhichKeyPathIsUsed() {
        adbOff();
        Map<String, Object> r = call("info", "{}");
        Map<String, Object> sc = ok(r);
        T.eq(false, map(sc.get("capabilities")).get("local_adb"));
        String text = (String) map(((List<?>) r.get("content")).get(0)).get("text");
        T.contains(text, "Keys now: accessibility");
        T.contains(text, "arrows move focus along the accessibility tree");
    }

    public void testInfoWhileConnectingReportsTheAccessibilityPath() {
        tv.adb.status = new LocalAdb.Status(LocalAdb.CONNECTING, "connecting");
        Map<String, Object> r = call("info", "{}");
        Map<String, Object> caps = map(ok(r).get("capabilities"));
        T.eq(false, caps.get("local_adb"));
        T.eq(false, caps.get("screenshot"));
        T.eq(false, caps.get("media_session"));
        String text = (String) map(((List<?>) r.get("content")).get(0)).get("text");
        T.contains(text, "Keys now: accessibility");
        tv.adb.status = new LocalAdb.Status(LocalAdb.CONNECTED, "up");
        r = call("info", "{}");
        T.eq(true, map(ok(r).get("capabilities")).get("screenshot"));
        T.contains((String) map(((List<?>) r.get("content")).get(0)).get("text"), "Keys now: local ADB");
    }

    // ---------------------------------------------------------------------------------- tools use the interfaces

    public void testScreenshotGoesThroughScreenshots() {
        adbOff();
        needsUsbDebugging(error(call("screenshot", "{}")));
        Map<String, Object> r = call("back", "{\"screenshot\":true}");
        T.eq("unavailable", map(ok(r).get("capture")).get("status"));
        T.eq(0, tv.adb.ran.size());
        tv.adb.status = new LocalAdb.Status(LocalAdb.CONNECTED, "up");
        ok(call("screenshot", "{}"));
        T.eq("exec:screencap", tv.adb.last());
    }

    public void testWaitForPlaybackGoesThroughMedia() {
        tv.mediaDump = MediaDumpTest.dump("media_session.playing");
        try {
            LegacyPlatform.override(LegacyPlatform.ACCESSIBILITY);
            Map<String, Object> e = error(call("wait_for", "{\"condition\":\"paused\"}"));
            T.eq("action-unsupported", e.get("code"));
            T.check(!((String) e.get("message")).contains("screenshot"), e.toString()); // none on this path either
            T.eq(null, map(ok(call("snapshot", "{}")).get("snapshot")).get("playback"));
            T.eq(0, tv.adb.reads.size()); // the link is up, but this path never reads dumpsys
        } finally {
            LegacyPlatform.override(LegacyPlatform.AUTO);
        }
        T.eq(true, ok(call("wait_for", "{\"condition\":\"playing\",\"timeout_s\":2}")).get("met"));
    }

    public void testVolumeGoesThroughVolume() {
        try {
            LegacyPlatform.override(LegacyPlatform.ACCESSIBILITY);
            ok(call("volume", "{\"cmd\":\"down\"}"));
            T.eq(Arrays.asList("adjust -1"), input.calls);
            T.eq(0, tv.adb.ran.size());
            T.eq(0, tv.adb.reads.size());
        } finally {
            LegacyPlatform.override(LegacyPlatform.AUTO);
        }
        ok(call("volume", "{\"cmd\":\"down\"}"));
        T.eq("shell:input keyevent 25", tv.adb.last());
        T.eq(1, input.calls.size());
    }
}
