package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import app.androidtv.mcpserver.core.legacy.FakeLocalAdb;
import app.androidtv.mcpserver.core.legacy.LocalAdb;
import app.androidtv.mcpserver.core.legacy.adb.AdbException;

/** tv_key over the fake TV and a fake local ADB link. */
public class KeyToolTest {
    private final FakeTv tv = new FakeTv();
    private final McpServer server;

    public KeyToolTest() throws Exception {
        server = RealContract.server(tv);
    }

    private Map<String, Object> call(String args) {
        return call("key", args);
    }

    private Map<String, Object> call(String tool, String args) {
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":\""
                + tool + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8));
        T.eq(200, r.httpStatus);
        return map(r.body.get("result"));
    }

    private static Map<String, Object> error(Map<String, Object> result) {
        T.eq(true, result.get("isError"));
        return map(map(result.get("structuredContent")).get("error"));
    }

    private static String text(Map<String, Object> result) {
        return (String) map(((List<?>) result.get("content")).get(0)).get("text");
    }

    public void testTimesAreBatchedIntoOneCommand() {
        Map<String, Object> r = call("{\"key\":\"DOWN\",\"times\":2}");
        T.check(!r.containsKey("isError"), "success: " + r);
        T.eq(1, tv.adb.ran.size());
        T.eq("shell:input keyevent 20 20", tv.adb.last());
        Map<String, Object> change = map(map(r.get("structuredContent")).get("change"));
        T.eq("Pressed DOWN x2", change.get("action"));
        T.eq(false, change.get("epoch_changed"));
        T.contains(text(r), "Pressed DOWN x2. Settled after ");
    }

    public void testKeycodes() {
        String[][] cases = {{"UP", "19"}, {"RIGHT", "22"}, {"CENTER", "23"}, {"BACK", "4"}, {"HOME", "3"},
                {"MUTE", "164"}, {"PLAY_PAUSE", "85"}, {"DEL", "67"}, {"SETTINGS", "176"}};
        for (String[] c : cases) {
            call("{\"key\":\"" + c[0] + "\"}");
            T.eq("shell:input keyevent " + c[1], tv.adb.last());
        }
        T.eq(27, KeyTool.KEYCODES.size());
        T.check(!KeyTool.KEYCODES.containsKey("POWER") && !KeyTool.KEYCODES.containsKey("SLEEP"), "never power/sleep");
    }

    public void testLongPress() {
        Map<String, Object> r = call("{\"key\":\"CENTER\",\"long_press\":true}");
        T.eq("shell:input keyevent --longpress 23", tv.adb.last());
        T.eq("Long-pressed CENTER", map(map(r.get("structuredContent")).get("change")).get("action"));
    }

    public void testBadArgsSendNothing() {
        T.eq("bad-args", error(call("{\"key\":\"POWER\"}")).get("code"));
        T.eq("bad-args", error(call("{\"key\":\"SLEEP\"}")).get("code"));
        T.eq("bad-args", error(call("{}")).get("code"));
        T.eq("bad-args", error(call("{\"key\":\"UP\",\"times\":11}")).get("code"));
        T.eq("bad-args", error(call("{\"key\":\"UP\",\"times\":0}")).get("code"));
        T.contains((String) error(call("{\"key\":\"CENTER\",\"times\":2,\"long_press\":true}")).get("message"), "times 1");
        T.contains((String) error(call("{\"key\":\"CENTER\",\"times\":2,\"confirmed\":true}")).get("message"), "times 1");
        T.eq(0, tv.adb.ran.size());
    }

    public void testCenterIsOnePressPerCall() {
        Map<String, Object> e = error(call("{\"key\":\"CENTER\",\"times\":2}"));
        T.eq("bad-args", e.get("code"));
        T.contains((String) e.get("message"), "once per press");
        T.eq(0, tv.adb.ran.size());
    }

    public void testLinkNotConnectedIsPermissionMissing() {
        tv.adb.status = new LocalAdb.Status(LocalAdb.WAITING_FOR_USER, "prompt");
        Map<String, Object> e = error(call("{\"key\":\"DOWN\"}"));
        T.eq("permission-missing", e.get("code"));
        T.eq(false, e.get("committed"));
        T.eq("local_adb", map(e.get("details")).get("permission"));
        T.contains((String) e.get("message"), "Allow USB debugging?");
        T.eq(0, tv.adb.ran.size());
    }

    public void testFailuresSayWhetherAKeyMayHaveBeenSent() {
        tv.adb.failure = new AdbException("timed out", true, true);
        Map<String, Object> e = error(call("{\"key\":\"DOWN\"}"));
        T.eq("timeout", e.get("code"));
        T.eq(true, e.get("committed"));
        tv.adb.failure = new AdbException("refused", false, false);
        e = error(call("{\"key\":\"DOWN\"}"));
        T.eq("internal", e.get("code"));
        T.eq(false, e.get("committed"));
        tv.adb.failure = new AdbException("lost", true, false);
        T.eq(true, error(call("{\"key\":\"DOWN\"}")).get("committed"));
        tv.adb.failure = null;
        tv.adb.output = s -> FakeLocalAdb.utf8("java.lang.SecurityException: Injecting to another application");
        T.eq(true, error(call("{\"key\":\"DOWN\"}")).get("committed"));
    }

    /** Shows a screen whose focused button looks like a purchase. */
    private UiNode showRentScreen() {
        UiNode rent = SnapshotTest.button("rent", "Rent HD $3.99", 100, 100, 600, 160);
        rent.focused = true;
        UiNode trailer = SnapshotTest.button("tr", "Trailer", 700, 100, 1000, 160);
        tv.cache.put("rent", SnapshotTest.screen("com.google.android.videos", "com.google.android.videos.Details",
                rent, trailer));
        tv.show("rent");
        return rent;
    }

    public void testCenterOnAFlaggedElementNeedsConfirmation() {
        UiNode rent = showRentScreen();
        Map<String, Object> e = error(call("{\"key\":\"CENTER\"}"));
        T.eq("needs-confirmation", e.get("code"));
        T.eq(false, e.get("committed"));
        T.eq(0, tv.adb.ran.size()); // nothing pressed
        Map<String, Object> c = map(map(e.get("details")).get("confirmation"));
        T.eq("purchase", c.get("category"));
        T.eq("Press CENTER on [1]", c.get("action"));
        T.eq(java.util.Arrays.asList("rent", "$3.99"), c.get("matched"));
        T.eq(120L, ((Number) c.get("expires_in_s")).longValue());
        T.eq("Rent HD $3.99", map(c.get("target")).get("label"));
        T.contains((String) e.get("message"), "call tv_key again with key CENTER, times 1, no long_press and confirmed: true");
        // Arrows are never checked. With focus on a harmless element, CENTER is not flagged.
        T.check(!call("{\"key\":\"RIGHT\"}").containsKey("isError"), "arrows pass");
        rent.focused = false;
        tv.cache.get("rent").windows.get(0).root.children.get(1).focused = true;
        T.check(!call("{\"key\":\"CENTER\"}").containsKey("isError"), "trailer is harmless");
        T.eq("shell:input keyevent 23", tv.adb.last());
    }

    /** Focus reaches the purchase while the action reads what plays, after its first look at the screen. */
    private void focusMovesToRentDuringTheCall() {
        UiNode rent = showRentScreen();
        UiNode trailer = tv.cache.get("rent").windows.get(0).root.children.get(1);
        rent.focused = false;
        trailer.focused = true;
        java.util.function.Function<String, byte[]> output = tv.adb.output;
        tv.adb.output = service -> {
            if (service.equals("exec:dumpsys media_session")) {
                trailer.focused = false;
                rent.focused = true;
            }
            return output.apply(service);
        };
    }

    public void testCenterIsCheckedOnTheScreenItLandsOn() {
        focusMovesToRentDuringTheCall();
        T.eq("needs-confirmation", error(call("{\"key\":\"CENTER\"}")).get("code"));
        T.check(!tv.adb.ran.contains("shell:input keyevent 23"), "nothing pressed");
        T.check(!call("{\"key\":\"CENTER\",\"confirmed\":true}").containsKey("isError"), "the one asked about");
    }

    public void testSelectWithoutARefIsCheckedOnTheScreenItLandsOn() {
        focusMovesToRentDuringTheCall();
        T.eq("needs-confirmation", error(call("select", "{}")).get("code"));
        T.check(!tv.adb.ran.contains("shell:input keyevent 23"), "nothing pressed");
        T.check(!call("select", "{\"confirmed\":true}").containsKey("isError"), "the one asked about");
    }

    public void testConfirmationLifecycle() {
        showRentScreen();
        T.eq("needs-confirmation", error(call("{\"key\":\"CENTER\"}")).get("code"));
        Map<String, Object> ok = call("{\"key\":\"CENTER\",\"confirmed\":true}");
        T.check(!ok.containsKey("isError"), "confirmed goes ahead: " + ok);
        T.eq("shell:input keyevent 23", tv.adb.last());
        // One confirmation covers one press.
        tv.adb.ran.clear();
        T.eq("needs-confirmation", error(call("{\"key\":\"CENTER\",\"confirmed\":true}")).get("code"));
        T.eq(0, tv.adb.ran.size());
        // That re-asked; after 120 s it has expired.
        tv.now += 121_000;
        T.eq("needs-confirmation", error(call("{\"key\":\"CENTER\",\"confirmed\":true}")).get("code"));
        T.eq(0, tv.adb.ran.size());
        // Within the window it is accepted.
        tv.now += 100_000;
        T.check(!call("{\"key\":\"CENTER\",\"confirmed\":true}").containsKey("isError"), "within 120 s");
        T.eq(1, tv.adb.ran.size());
    }

    public void testAConfirmationCoversOnlyThePressKindAskedAbout() {
        showRentScreen();
        // Asked about a short press; a confirmed long press is asked about again, nothing pressed.
        T.eq("needs-confirmation", error(call("{\"key\":\"CENTER\"}")).get("code"));
        Map<String, Object> e = error(call("{\"key\":\"CENTER\",\"long_press\":true,\"confirmed\":true}"));
        T.eq("needs-confirmation", e.get("code"));
        T.eq(0, tv.adb.ran.size());
        Map<String, Object> c = map(map(e.get("details")).get("confirmation"));
        T.eq("Long-press CENTER on [1]", c.get("action"));
        T.contains((String) e.get("message"), "long_press: true and confirmed: true");
        // A long press confirmed as such goes ahead, as a long press.
        T.check(!call("{\"key\":\"CENTER\",\"long_press\":true,\"confirmed\":true}").containsKey("isError"), "ok");
        T.eq(java.util.Arrays.asList("shell:input keyevent --longpress 23"), tv.adb.ran);
        // A long-press approval never covers a short press.
        tv.adb.ran.clear();
        T.eq("needs-confirmation", error(call("{\"key\":\"CENTER\",\"long_press\":true}")).get("code"));
        Map<String, Object> shortPress = call("{\"key\":\"CENTER\",\"confirmed\":true}");
        // The short press approved at the start is still pending and goes ahead; a second one is asked again.
        T.check(!shortPress.containsKey("isError"), "the short press the user approved first");
        T.eq("needs-confirmation", error(call("{\"key\":\"CENTER\",\"confirmed\":true}")).get("code"));
        T.eq(java.util.Arrays.asList("shell:input keyevent 23"), tv.adb.ran);
    }

    public void testConfirmedCenterIsRecheckedAgainstTheScreen() {
        UiNode rent = showRentScreen();
        T.eq("needs-confirmation", error(call("{\"key\":\"CENTER\"}")).get("code"));
        rent.text = "Buy HD $9.99"; // the slot now shows another offer
        Map<String, Object> e = error(call("{\"key\":\"CENTER\",\"confirmed\":true}"));
        T.eq("target-stale", e.get("code"));
        T.eq(false, e.get("committed"));
        T.eq(0, tv.adb.ran.size());
        T.check(!((String) e.get("message")).contains("Buy"), "no screen text in messages");
        // The stale confirmation was used up.
        T.eq("needs-confirmation", error(call("{\"key\":\"CENTER\",\"confirmed\":true}")).get("code"));
    }

    public void testConfirmedIsIgnoredWhenNothingIsFlagged() {
        T.check(!call("{\"key\":\"CENTER\",\"confirmed\":true}").containsKey("isError"), "launcher Home tab");
        T.check(!call("{\"key\":\"CENTER\"}").containsKey("isError"), "not flagged");
        T.eq(2, tv.adb.ran.size());
    }

    public void testOpaqueHintNowSuggestsTvKey() {
        call("{\"key\":\"DOWN\"}");
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":"
                + "\"launch\",\"arguments\":{\"app\":\"YouTube\"}}}").getBytes(StandardCharsets.UTF_8));
        Map<String, Object> snap = map(map(map(r.body.get("result")).get("structuredContent")).get("snapshot"));
        T.contains((String) map(snap.get("perception")).get("hint"), "navigate with tv_key");
    }
}
