package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import app.androidtv.mcpserver.core.legacy.LocalAdb;

/** tv_focus and tv_select over MCP on the fake Google TV home screen, keys through its fake local ADB link. */
public class FocusToolsTest {
    private final GridTv tv = new GridTv();
    private final McpServer server;

    public FocusToolsTest() throws Exception {
        server = RealContract.server(tv, tv.adb);
    }

    private Map<String, Object> call(String name, String args) {
        return call(server, name, args);
    }

    static Map<String, Object> call(McpServer server, String name, String args) {
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":\""
                + name + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8));
        T.eq(200, r.httpStatus);
        return map(r.body.get("result"));
    }

    static Map<String, Object> sc(Map<String, Object> r) {
        return map(r.get("structuredContent"));
    }

    static Map<String, Object> error(Map<String, Object> r) {
        T.eq(true, r.get("isError"));
        return map(sc(r).get("error"));
    }

    static String text(Map<String, Object> r) {
        return (String) map(((List<?>) r.get("content")).get(0)).get("text");
    }

    /** Ref and epoch of a label on the current screen. */
    private long[] ref(String label) {
        return ref(server, label);
    }

    private static long[] ref(McpServer server, String label) {
        Map<String, Object> s = map(sc(call(server, "snapshot", "{}")).get("snapshot"));
        long epoch = ((Number) map(s.get("epoch")).get("id")).longValue();
        for (Object o : (List<?>) s.get("elements")) {
            Map<String, Object> e = map(o);
            if (label.equals(e.get("label"))) return new long[] {((Number) e.get("ref")).longValue(), epoch};
        }
        throw new AssertionError("no " + label);
    }

    private String args(String label, String extra) {
        long[] r = ref(label);
        return "{\"ref\":" + r[0] + ",\"epoch\":" + r[1] + (extra.isEmpty() ? "" : "," + extra) + "}";
    }

    // ------------------------------------------------------------------------------------- tv_focus

    public void testFocusMovesWithAPredictedPath() {
        Map<String, Object> r = call("focus", args("Buy Movie", ""));
        T.check(!r.containsKey("isError"), "ok: " + r);
        Map<String, Object> change = map(sc(r).get("change"));
        T.contains((String) change.get("action"), "with DOWN, RIGHT x3 (predicted path)");
        T.eq("Buy Movie", map(change.get("focus_after")).get("label"));
        T.eq(true, change.get("focus_changed"));
        T.eq(Arrays.asList("shell:input keyevent 20", "shell:input keyevent 22 22 22"), tv.adb.ran);
        T.eq(Collections.emptyList(), tv.pressed);
        T.eq("Buy Movie", tv.focusedLabel());
    }

    public void testFocusUsesAccessibilityWhenItWorks() {
        tv.a11yFocus = true;
        Map<String, Object> r = call("focus", args("T3", ""));
        T.contains((String) map(sc(r).get("change")).get("action"), "(accessibility focus)");
        T.eq(Collections.emptyList(), tv.adb.ran);
        T.eq("T3", tv.focusedLabel());
    }

    public void testFocusOnTheTabBarAndBack() {
        call("focus", args("Apps", ""));
        T.eq(2, tv.tab);
        call("focus", args("Home", ""));
        T.eq(0, tv.tab);
        T.eq(0, tv.fr);
    }

    public void testFocusTargetErrors() {
        long[] r = ref("Netflix");
        Map<String, Object> e = error(call("focus", "{\"ref\":" + r[0] + ",\"epoch\":" + (r[1] + 7) + "}"));
        T.eq("target-stale", e.get("code"));
        T.eq(false, e.get("committed"));
        T.eq("target-not-found", error(call("focus", "{\"ref\":999}")).get("code"));
        T.eq("bad-args", error(call("focus", "{}")).get("code"));
        T.eq("bad-args", error(call("focus", "{\"ref\":0}")).get("code"));
        T.eq(Collections.emptyList(), tv.adb.ran);
    }

    public void testFocusFailedCarriesWhereFocusStoppedAndTheChange() {
        tv.focusOn("Netflix");
        tv.walls.add("DOWN@1");
        String a = args("Wishes", "");
        Map<String, Object> r = call("focus", a);
        Map<String, Object> e = error(r);
        T.eq("focus-failed", e.get("code"));
        T.eq(true, e.get("committed"));
        Map<String, Object> details = map(e.get("details"));
        T.eq("Netflix", map(details.get("focus")).get("label"));
        T.check(((Number) details.get("presses")).intValue() >= 1, "presses counted");
        T.contains((String) e.get("message"), "(dead end after DOWN");
        T.check(sc(r).containsKey("change"), "change of what the keys did");
        T.contains(text(r), (String) e.get("message"));
    }

    public void testFocusInAnOpaqueAppIsUnsupported() throws Exception {
        FakeTv fake = new FakeTv();
        McpServer s = RealContract.server(fake);
        call(s, "launch", "{\"app\":\"YouTube\"}");
        T.eq("action-unsupported", error(call(s, "focus", "{\"ref\":1}")).get("code"));
        T.eq("action-unsupported", error(call(s, "select", "{\"ref\":1}")).get("code"));
        // Without ref, select presses CENTER on whatever has focus: not classified in opaque apps.
        Map<String, Object> r = call(s, "select", "{}");
        T.check(!r.containsKey("isError"), "ok: " + r);
        T.eq("center", sc(r).get("via"));
        T.eq("shell:input keyevent 23", fake.adb.last());
    }

    // ------------------------------------------------------------------------------------- tv_select

    public void testSelectFocusesThenPressesCenter() {
        Map<String, Object> r = call("select", args("Shahid", ""));
        T.check(!r.containsKey("isError"), "ok: " + r);
        T.eq("center", sc(r).get("via"));
        T.contains((String) map(sc(r).get("change")).get("action"), ", then pressed CENTER");
        T.eq(Collections.singletonList("Shahid"), tv.pressed);
        T.eq("shell:input keyevent 23", tv.adb.last());
    }

    public void testLauncherCardMenuQuirkOpensTheApp() {
        tv.menuOnPress = true;
        Map<String, Object> r = call("select", args("Netflix", ""));
        T.check(!r.containsKey("isError"), "ok: " + r);
        T.contains((String) map(sc(r).get("change")).get("action"), "then CENTER on the card menu's first item");
        T.eq(Collections.singletonList("Netflix"), tv.pressed);
        T.eq(null, tv.menuFor);
        // A tab is not a card: no second press.
        tv.keys.clear();
        call("select", args("Home", ""));
        T.eq(1, Collections.frequency(tv.keys, "CENTER"));
        // tv_key CENTER is raw: it leaves the menu open for the model.
        tv.focusOn("Shahid");
        call("key", "{\"key\":\"CENTER\"}");
        T.eq("Shahid", tv.menuFor);
    }

    public void testFlaggedSelectAsksFirstWithoutMovingFocus() {
        String a = args("Buy Movie", "");
        Map<String, Object> e = error(call("select", a));
        T.eq("needs-confirmation", e.get("code"));
        T.eq(false, e.get("committed"));
        T.eq(Collections.emptyList(), tv.adb.ran); // focus was not moved before asking
        Map<String, Object> c = map(map(e.get("details")).get("confirmation"));
        T.eq("purchase", c.get("category"));
        T.eq(Collections.singletonList("buy"), c.get("matched"));
        T.contains((String) c.get("summary"), "Would press \"Buy Movie\" (row \"Favorite Apps\") in " + GridTv.PKG);
        T.contains((String) e.get("message"), "confirmed: true");
        // The user said yes: the same call with confirmed goes ahead once.
        Map<String, Object> ok = call("select", a.replace("}", ",\"confirmed\":true}"));
        T.check(!ok.containsKey("isError"), "confirmed: " + ok);
        T.eq(Collections.singletonList("Buy Movie"), tv.pressed);
        // A second confirmed press needs a new question.
        tv.adb.ran.clear();
        T.eq("needs-confirmation", error(call("select", a.replace("}", ",\"confirmed\":true}"))).get("code"));
        T.eq(Collections.emptyList(), tv.adb.ran);
    }

    public void testConfirmationExpiresAfter120Seconds() {
        String a = args("Buy Movie", "");
        call("select", a);
        tv.now += 121_000;
        T.eq("needs-confirmation", error(call("select", a.replace("}", ",\"confirmed\":true}"))).get("code"));
        T.eq(Collections.emptyList(), tv.pressed);
    }

    public void testConfirmedSelectIsStaleWhenTheTargetChanged() {
        String a = args("Buy Movie", "");
        call("select", a);
        tv.rows().get(0).labels[3] = "Buy Movie HD"; // same slot, another item: a new element
        Map<String, Object> e = error(call("select", a.replace("}", ",\"confirmed\":true}")));
        T.eq("target-stale", e.get("code"));
        T.eq(Collections.emptyList(), tv.adb.ran);
        T.eq(Collections.emptyList(), tv.pressed);
    }

    public void testConfirmationIsForThatTargetOnly() {
        call("select", args("Buy Movie", ""));
        // A confirmed call for another flagged element is asked about separately.
        tv.pages.get("Home").get(2).labels[0] = "Rent Dune $3.99";
        T.eq("needs-confirmation", error(call("select", args("Rent Dune $3.99", "\"confirmed\":true"))).get("code"));
        T.eq(Collections.emptyList(), tv.pressed);
    }

    public void testSelectWithoutRefPressesTheFocusedElementGuarded() {
        Map<String, Object> r = call("select", "{}");
        T.check(!r.containsKey("isError"), "Home tab is harmless");
        T.eq(Collections.singletonList("Home"), tv.pressed);
        tv.focusOn("Buy Movie");
        Map<String, Object> e = error(call("select", "{}"));
        T.eq("needs-confirmation", e.get("code"));
        T.contains((String) e.get("message"), "without ref");
        T.eq(Collections.singletonList("Home"), tv.pressed);
        T.check(!call("select", "{\"confirmed\":true}").containsKey("isError"), "confirmed");
        T.eq(Arrays.asList("Home", "Buy Movie"), tv.pressed);
        T.eq("bad-args", error(call("select", "{\"epoch\":3}")).get("code"));
    }

    /** A TV without D-pad keys (no local ADB, below Android 13) whose elements take clicks. */
    private static GridTv withoutKeys() {
        GridTv g = new GridTv();
        g.clickWorks = true;
        g.adb.status = new LocalAdb.Status(LocalAdb.UNAVAILABLE, "off");
        return g;
    }

    private static Object action(Map<String, Object> r) {
        return map(sc(r).get("change")).get("action");
    }

    public void testWithoutKeysSelectFocusesThenClicks() throws Exception {
        GridTv g = withoutKeys();
        g.a11yFocus = true;
        g.clickNeedsFocus = true;
        McpServer s = RealContract.server(g, g.adb);
        long ref = ref(s, "Shahid")[0];
        Map<String, Object> r = call(s, "select", "{\"ref\":" + ref + "}");
        T.check(!r.containsKey("isError"), "clicked: " + r);
        T.eq("click", sc(r).get("via"));
        T.eq("Focused [" + ref + "] (accessibility focus), then clicked [" + ref + "]", action(r));
        T.eq(Collections.singletonList("Shahid"), g.pressed);
        // Without ref, the focused element is clicked as it is.
        T.eq("Clicked [" + ref + "]", action(call(s, "select", "{}")));
        T.eq(Arrays.asList("Shahid", "Shahid"), g.pressed);
    }

    public void testWithoutKeysSelectClicksTheTargetWhereARowScrolledIt() throws Exception {
        GridTv g = withoutKeys();
        g.a11yFocus = true;
        McpServer s = RealContract.server(g, g.adb);
        Map<String, Object> r = call(s, "select", "{\"ref\":" + ref(s, "Becky")[0] + "}");
        T.check(!r.containsKey("isError"), "clicked: " + r);
        T.eq(Collections.singletonList("Becky"), g.pressed);
    }

    public void testWithoutKeysSelectStillClicksWhenTheAppIgnoresFocus() throws Exception {
        GridTv g = withoutKeys();
        McpServer s = RealContract.server(g, g.adb);
        long ref = ref(s, "Shahid")[0];
        T.eq("permission-missing", error(call(s, "focus", "{\"ref\":" + ref + "}")).get("code"));
        Map<String, Object> r = call(s, "select", "{\"ref\":" + ref + "}");
        T.eq("The app ignored accessibility focus; clicked [" + ref + "]", action(r));
        T.eq(Collections.singletonList("Shahid"), g.pressed);
    }

    /** The first-row "Shahid" card gets a longer label with focus; its node is p0r0i2. */
    private static GridTv growing(String text, GridTv.Row lastRow) {
        GridTv g = withoutKeys();
        g.a11yFocus = true;
        g.grows = text;
        if (lastRow != null) g.rows().set(2, lastRow);
        return g;
    }

    public void testWithoutKeysSelectPressesTheSameCardWhenItsLabelGrows() throws Exception {
        for (GridTv.Row row : new GridTv.Row[] {null, new GridTv.Row("Trending", "T1", "T2", "Shahid", "T4"),
                new GridTv.Row("Trending", "T1", "T2", "Shahid", "Shahid")}) {
            GridTv g = growing("2 h 10 min", row);
            McpServer s = RealContract.server(g, g.adb);
            long ref = ref(s, "Shahid")[0];
            Map<String, Object> r = call(s, "select", "{\"ref\":" + ref + "}");
            T.check(!r.containsKey("isError"), "clicked: " + r);
            T.eq(Collections.singletonList("p0r0i2"), g.clicked);
            T.contains((String) action(r), "then clicked [" + ref + "], now [");
        }
    }

    public void testWithoutKeysSelectNeverPressesALookAlikeThatNeedsConfirmation() throws Exception {
        GridTv g = growing("2 h 10 min", new GridTv.Row("Movies to rent", "T1", "T2", "Shahid", "T4"));
        McpServer s = RealContract.server(g, g.adb);
        T.check(!call(s, "select", "{\"ref\":" + ref(s, "Shahid")[0] + "}").containsKey("isError"), "harmless target");
        T.eq(Collections.singletonList("p0r0i2"), g.clicked);
        // The look-alike itself does ask.
        T.eq("needs-confirmation", error(call(s, "select", "{\"ref\":" + ref(s, "Shahid")[0] + "}")).get("code"));
        T.eq(1, g.clicked.size());
    }

    public void testWithoutKeysSelectAsksWhenFocusShowsAPrice() throws Exception {
        GridTv g = growing("Rent $3.99", null);
        McpServer s = RealContract.server(g, g.adb);
        Map<String, Object> e = error(call(s, "select", "{\"ref\":" + ref(s, "Shahid")[0] + "}"));
        T.eq("needs-confirmation", e.get("code"));
        T.eq(true, e.get("committed"));
        T.contains((String) e.get("message"), "Focus moved");
        T.eq(Collections.emptyList(), g.clicked);
        // The user says yes to what it says now.
        long now = ref(s, "Shahid · Rent $3.99")[0];
        T.contains((String) e.get("message"), "ref " + now + ",");
        T.check(!call(s, "select", "{\"ref\":" + now + ",\"confirmed\":true}").containsKey("isError"), "confirmed");
        T.eq(Collections.singletonList("p0r0i2"), g.clicked);
    }

    public void testWithoutKeysSelectPressesNothingWhenUnsure() throws Exception {
        // The row scrolls the first "Becky" to another node while a second one is in it: which is which?
        GridTv g = withoutKeys();
        g.a11yFocus = true;
        g.rows().set(1, new GridTv.Row("Recently Added", "Coyote", "Wishes", "Becky", "High Society", "Becky").fixedFocus());
        McpServer s = RealContract.server(g, g.adb);
        Map<String, Object> e = error(call(s, "select", "{\"ref\":" + ref(s, "Becky")[0] + "}"));
        T.eq("target-stale", e.get("code"));
        T.eq(true, e.get("committed"));
        T.contains((String) e.get("message"), "Nothing was pressed");
        T.eq(Collections.emptyList(), g.clicked);
    }

    /** A long row that scrolls under a fixed focus; row 2 of the screen, 216 px per card. */
    private static GridTv longRow() {
        GridTv g = withoutKeys();
        g.a11yFocus = true;
        g.rows().set(1, new GridTv.Row("Recently Added", "i0", "i1", "i2", "i3", "i4", "i5", "i6", "i7", "i8", "i9",
                "i10", "i11").fixedFocus());
        return g;
    }

    /** The ref of the card in this slot of the long row, labeled or not. */
    private static long refInSlot(McpServer s, int slot) {
        Map<String, Object> snap = map(sc(call(s, "snapshot", "{}")).get("snapshot"));
        for (Object o : (List<?>) snap.get("elements")) {
            List<?> b = (List<?>) map(o).get("bounds");
            if (((Number) b.get(0)).intValue() == 108 + slot * GridTv.CARD_STEP
                    && ((Number) b.get(1)).intValue() == GridTv.ROW_TOP + GridTv.ROW_STEP) {
                return ((Number) map(o).get("ref")).longValue();
            }
        }
        throw new AssertionError("no card in slot " + slot);
    }

    public void testWithoutKeysSelectDoesNotTrustAnUnlabeledNodeInARowThatScrolled() throws Exception {
        for (int slot = 1; slot <= 5; slot++) {
            for (boolean rowFocused : new boolean[] {false, true}) {
                GridTv g = longRow();
                Collections.addAll(g.blank, g.rows().get(1).labels);
                if (rowFocused) g.focusOn("i0");
                McpServer s = RealContract.server(g, g.adb);
                Map<String, Object> e = error(call(s, "select", "{\"ref\":" + refInSlot(s, slot) + "}"));
                T.eq("target-stale", e.get("code"));
                T.eq(true, e.get("committed"));
                T.eq(Collections.emptyList(), g.clickedItems);
                T.eq(1, g.nodeActions.size()); // focus is not asked for again: that would scroll on
                // It has focus now, so pressing the focused element is the way on.
                T.check(!call(s, "select", "{}").containsKey("isError"), "pressed");
                T.eq(Collections.singletonList("i" + slot), g.clickedItems);
            }
        }
    }

    public void testWithoutKeysSelectDoesNotTrustALabelThatWentBlank() throws Exception {
        // In a row that scrolled (another item's node), and on the focused node itself.
        for (int slot : new int[] {0, 2}) {
            GridTv g = longRow();
            g.blankFocused.add("i" + slot);
            McpServer s = RealContract.server(g, g.adb);
            Map<String, Object> r = call(s, "select", "{\"ref\":" + refInSlot(s, slot) + "}");
            T.eq("target-stale", error(r).get("code"));
            T.eq(Collections.emptyList(), g.clickedItems);
        }
    }

    public void testWithoutKeysSelectPressesAnUnlabeledElementThatIsCertain() throws Exception {
        // It takes the focus itself (no scrolling row), or the app ignores focus and nothing moved.
        for (boolean a11y : new boolean[] {true, false}) {
            GridTv g = withoutKeys();
            g.a11yFocus = a11y;
            g.rows().set(1, new GridTv.Row("Recently Added", "i0", "i1", "i2", "i3"));
            Collections.addAll(g.blank, "i0", "i1", "i2", "i3");
            McpServer s = RealContract.server(g, g.adb);
            Map<String, Object> r = call(s, "select", "{\"ref\":" + refInSlot(s, 2) + "}");
            T.check(!r.containsKey("isError"), "clicked: " + r);
            T.eq(Collections.singletonList("i2"), g.clickedItems);
        }
    }

    public void testWithoutKeysSelectErrors() throws Exception {
        GridTv g = withoutKeys();
        g.a11yFocus = true;
        McpServer s = RealContract.server(g, g.adb);
        // Flagged: asks before it moves focus.
        T.eq("needs-confirmation", error(call(s, "select", "{\"ref\":" + ref(s, "Buy Movie")[0] + "}")).get("code"));
        T.eq(Collections.emptyList(), g.nodeActions);
        // Refused click: focus did move, and the error says so.
        g.clickWorks = false;
        Map<String, Object> e = error(call(s, "select", "{\"ref\":" + ref(s, "Shahid")[0] + "}"));
        T.eq("not-actionable", e.get("code"));
        T.eq(true, e.get("committed"));
        T.eq(Collections.emptyList(), g.pressed);
    }

    // ------------------------------------------------------------------------------------- tv_key keys

    public void testKeySequenceRunsInOneCallWithOneSummary() {
        Map<String, Object> r = call("key", "{\"keys\":[\"DOWN\",\"RIGHT\",\"RIGHT\"]}");
        T.check(!r.containsKey("isError"), "ok: " + r);
        Map<String, Object> change = map(sc(r).get("change"));
        T.eq("Pressed DOWN, RIGHT x2", change.get("action"));
        T.eq("Home", map(change.get("focus_before")).get("label"));
        T.eq("Shahid", map(change.get("focus_after")).get("label"));
        // One key command per item, in order.
        T.eq(Arrays.asList("shell:input keyevent 20", "shell:input keyevent 22", "shell:input keyevent 22"), tv.adb.ran);
    }

    public void testKeySequenceFinalCenterIsClassifiedOnTheScreenBeforeIt() {
        // Focus starts on the Home tab, which is harmless: the floor must judge the card the arrows reach.
        Map<String, Object> e = error(call("key", "{\"keys\":[\"DOWN\",\"RIGHT\",\"RIGHT\",\"RIGHT\",\"CENTER\"]}"));
        T.eq("needs-confirmation", e.get("code"));
        T.eq(true, e.get("committed"));
        T.contains((String) e.get("message"), "Pressed DOWN, RIGHT x3, then stopped before CENTER.");
        T.contains((String) e.get("message"), "CENTER was not pressed.");
        T.eq(Collections.emptyList(), tv.pressed);
        T.eq("Buy Movie", tv.focusedLabel());
        T.eq("Buy Movie", map(map(map(e.get("details")).get("confirmation")).get("target")).get("label"));
        // The change summary says what the earlier keys did.
        Map<String, Object> r = call("key", "{\"key\":\"LEFT\"}");
        T.check(!r.containsKey("isError"), "keys still work");
        // A harmless final CENTER is pressed.
        tv.adb.ran.clear();
        Map<String, Object> ok = call("key", "{\"keys\":[\"LEFT\",\"CENTER\"]}");
        T.check(!ok.containsKey("isError"), "ok: " + ok);
        T.eq(Arrays.asList("Netflix"), tv.pressed);
        T.eq("Pressed LEFT, CENTER", map(sc(ok).get("change")).get("action"));
    }

    public void testKeySequenceConfirmedRetry() {
        String seq = "{\"keys\":[\"DOWN\",\"RIGHT\",\"RIGHT\",\"RIGHT\",\"CENTER\"]";
        T.eq("needs-confirmation", error(call("key", seq + "}")).get("code"));
        // The user said yes; the overlay-style retry repeats the sequence from the same start.
        tv.focusOn("YouTube");
        tv.fr = 0;
        Map<String, Object> r = call("key", seq + ",\"confirmed\":true}");
        T.check(!r.containsKey("isError"), "confirmed: " + r);
        T.eq(Arrays.asList("Buy Movie"), tv.pressed);
        // One yes, one press: the same sequence asks again.
        tv.focusOn("YouTube");
        tv.fr = 0;
        T.eq("needs-confirmation", error(call("key", seq + ",\"confirmed\":true}")).get("code"));
        // A confirmed retry that lands elsewhere is stale, and CENTER is not pressed.
        tv.focusOn("YouTube");
        tv.fr = 0;
        tv.rows().get(0).labels[3] = "Buy Movie HD"; // the approved element was replaced
        Map<String, Object> stale = error(call("key", seq + ",\"confirmed\":true}"));
        T.eq("target-stale", stale.get("code"));
        T.eq(true, stale.get("committed"));
        T.eq(Arrays.asList("Buy Movie"), tv.pressed);
    }

    public void testKeySequenceArgumentRules() {
        String[] bad = {
            "{\"keys\":[]}", "{\"keys\":\"DOWN\"}", "{\"keys\":[\"POWER\"]}", "{\"keys\":[\"CENTER\",\"DOWN\"]}",
            "{\"keys\":[\"DOWN\",\"CENTER\",\"CENTER\"]}", "{\"keys\":[\"DOWN\"],\"times\":2}",
            "{\"keys\":[\"DOWN\"],\"long_press\":true}", "{\"keys\":[\"DOWN\"],\"key\":\"UP\"}",
            "{\"keys\":[\"UP\",\"UP\",\"UP\",\"UP\",\"UP\",\"UP\",\"UP\",\"UP\",\"UP\",\"UP\",\"UP\"]}",
        };
        for (String b : bad) T.eq("bad-args", error(call("key", b)).get("code"));
        T.contains((String) error(call("key", "{\"keys\":[\"CENTER\",\"DOWN\"]}")).get("message"), "last key");
        T.eq(Collections.emptyList(), tv.adb.ran);
        // A one-key sequence is a plain key press (a lone CENTER is checked before anything happens).
        T.check(!call("key", "{\"keys\":[\"DOWN\"]}").containsKey("isError"), "one key");
        T.eq(Arrays.asList("shell:input keyevent 20"), tv.adb.ran);
    }

    // ------------------------------------------------------------------------------------- input focus

    public void testSelectChecksInputFocusRightBeforeThePress() {
        tv.a11yFocus = true;
        String a = args("T3", "");
        // Accessibility focus lands on the target; then (like a player's overlay hiding) focus falls back to the
        // tab bar before the press.
        int[] looks = {0};
        tv.onCapture = () -> {
            if (++looks[0] == 3) tv.fr = 0;
        };
        Map<String, Object> e = error(call("select", a));
        T.eq("focus-failed", e.get("code"));
        T.contains((String) e.get("message"), "so CENTER was not pressed");
        T.contains((String) e.get("message"), "tv_key with keys");
        T.eq(true, e.get("committed")); // ACTION_FOCUS was performed
        T.eq(Collections.emptyList(), tv.pressed);
        T.eq(Collections.emptyList(), tv.adb.ran);
        T.eq("Home", map(map(e.get("details")).get("focus")).get("label"));
        // Without the revert the same select presses.
        tv.onCapture = null;
        Map<String, Object> r = call("select", args("T3", ""));
        T.check(!r.containsKey("isError"), "ok: " + r);
        T.eq(Arrays.asList("T3"), tv.pressed);
    }

    /** With arrow keys: "Shahid" in the first row grows a label with focus, and the last row has its look-alike. */
    private GridTv growingWithKeys(boolean a11yFocus, String text) {
        tv.a11yFocus = a11yFocus;
        tv.grows = text;
        tv.rows().set(2, new GridTv.Row("Movies to rent", "T1", "T2", "Shahid", "T4"));
        return tv;
    }

    public void testSelectPressesCenterOnTheSameCardWhenItsLabelGrows() throws Exception {
        for (boolean a11yFocus : new boolean[] {true, false}) {
            FocusToolsTest t = new FocusToolsTest();
            GridTv g = t.growingWithKeys(a11yFocus, "2 h 10 min");
            Map<String, Object> r = t.call("select", t.args("Shahid", ""));
            T.check(!r.containsKey("isError"), "pressed: " + r);
            T.eq(Collections.singletonList("Shahid"), g.pressed);
            T.eq(1, g.fr); // the first row, not the look-alike's
        }
    }

    public void testSelectPressesNothingWhenArrowsReachALookAlike() {
        // The target gets another label on the way: arrows go on to the only "Shahid" left, in another row.
        growingWithKeys(false, null);
        String a = args("Shahid", "");
        tv.onCapture = () -> {
            if (!tv.keys.isEmpty()) tv.rows().get(0).labels[2] = "Shahid HD";
        };
        Map<String, Object> e = error(call("select", a));
        T.eq("focus-failed", e.get("code"));
        T.eq(3, tv.fr); // they got there
        T.eq(true, e.get("committed"));
        T.eq(Collections.emptyList(), tv.pressed);
    }

    public void testSelectAsksBeforeCenterWhenFocusShowsAPrice() throws Exception {
        for (boolean a11yFocus : new boolean[] {true, false}) {
            FocusToolsTest t = new FocusToolsTest();
            GridTv g = t.growingWithKeys(a11yFocus, "Rent $3.99");
            Map<String, Object> e = error(t.call("select", t.args("Shahid", "")));
            T.eq("needs-confirmation", e.get("code"));
            T.eq(true, e.get("committed"));
            T.eq(Collections.emptyList(), g.pressed);
            T.check(!t.call("select", t.args("Shahid · Rent $3.99", "\"confirmed\":true")).containsKey("isError"), "yes");
            T.eq(Collections.singletonList("Shahid"), g.pressed);
            T.eq(1, g.fr);
        }
    }

    public void testFocusInAWindowWithoutInputFocusDoesNotCount() {
        // The home screen's nodes say focused, but another window takes the keys: accessibility focus "works" on
        // the node, yet it is not input focus, so the navigator does not stop there and select never presses.
        tv.a11yFocus = true;
        tv.windowUnfocused = true;
        String a = args("T3", "");
        Map<String, Object> e = error(call("select", a));
        T.eq("focus-failed", e.get("code"));
        T.eq(Collections.emptyList(), tv.pressed);
        T.check(!tv.adb.ran.contains("shell:input keyevent 23"), "no CENTER: " + tv.adb.ran);
    }
}
