package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.util.Map;

import app.androidtv.mcpserver.core.legacy.MediaDumpTest;

/**
 * A slow TV's Settings (one activity for all pages): the old page leaves, nothing happens for a while, then the new one
 * comes. An action that may open a page must not take that gap for the result.
 */
public class PageChangeTest {
    private static final String PKG = "com.android.tv.settings";
    private static final String ACTIVITY = PKG + ".MainSettings";
    /** Longer than the quiet period, as on the Skyworth. */
    private static final long GAP_MS = 900;

    private final FakeTv tv = new FakeTv();
    private final FakeInput input = new FakeInput();
    private long start;
    /** The focused element is a text field: an action on it submits it. */
    private boolean submits;

    public PageChangeTest() {
        page("old", "Apps", "Device Preferences");
        page("new", "See all apps");
        page("empty");
        page("old, other focus", "Device Preferences", "Apps");
        tv.show("old");
        tv.stack.clear();
        tv.acceptNodeActions = true;
    }

    /** A screen of rows with focus on the first. */
    private void page(String name, String... labels) {
        UiNode[] rows = new UiNode[labels.length];
        for (int i = 0; i < labels.length; i++) {
            rows[i] = SnapshotTest.button(labels[i], labels[i], 100, 100 + i * 100, 600, 160 + i * 100);
            rows[i].focused = i == 0;
        }
        tv.cache.put(name, SnapshotTest.screen(PKG, ACTIVITY, rows));
    }

    /** The app shows `now` at once and, unless null, `later` after the gap. */
    private void goesTo(String now, String later) {
        tv.show(now);
        tv.stack.clear();
        long at = tv.now + GAP_MS;
        tv.onSleep = () -> {
            if (later == null || tv.now < at) return;
            tv.onSleep = null;
            tv.show(later);
        };
    }

    /** The change of a tool call without ADB; the app reacts to a click, submitted text or a global action. */
    private Map<String, Object> change(String tool, String args, Runnable reaction) throws Exception {
        tv.onNodeAction = done -> {
            if (done.startsWith("click") || submits) reaction.run();
        };
        tv.duringGlobalAction = reaction;
        return change(RealContract.server(tv, Platforms.standard(input)), tool, args);
    }

    private Map<String, Object> change(McpServer server, String tool, String args) {
        return map(result(server, tool, args).get("change"));
    }

    private Map<String, Object> result(McpServer server, String tool, String args) {
        start = tv.now;
        Map<String, Object> r = FocusToolsTest.call(server, tool, args);
        T.check(!r.containsKey("isError"), tool + ": " + r);
        return FocusToolsTest.sc(r);
    }

    private void arrived(Map<String, Object> change) {
        T.check(change.get("focus_after") != null, "answered between the pages: " + change);
        T.eq("See all apps", map(change.get("focus_after")).get("label"));
        T.eq(true, change.get("settled"));
        T.check(((Number) change.get("elapsed_ms")).longValue() >= GAP_MS, "counts the wait: " + change);
        T.check(tv.now - start < GAP_MS + 700, "done soon after the page came: " + (tv.now - start));
    }

    private void fast(Map<String, Object> change) {
        T.eq(true, change.get("settled"));
        T.check(tv.now - start <= 400, "no extra wait: " + (tv.now - start));
    }

    public void testSelectWaitsForTheNewPage() throws Exception {
        arrived(change("select", "{}", () -> goesTo("empty", "new")));
    }

    public void testBackWaitsForTheNewPage() throws Exception {
        arrived(change("back", "{}", () -> goesTo("empty", "new")));
    }

    public void testKeyCenterWaitsForTheNewPage() throws Exception {
        tv.adb.output = service -> {
            if (service.contains("keyevent 23")) goesTo("empty", "new");
            return new byte[0];
        };
        arrived(change(RealContract.server(tv), "key", "{\"key\":\"CENTER\"}"));
    }

    public void testSubmittingTextWaitsForTheNewPage() throws Exception {
        UiNode field = SnapshotTest.button("field", "dune", 100, 100, 600, 160);
        field.className = "android.widget.EditText";
        field.editable = true;
        field.focused = true;
        field.actions |= UiNode.ACT_SET_TEXT | UiNode.ACT_IME_ENTER;
        tv.cache.put("old", SnapshotTest.screen(PKG, ACTIVITY, field,
                SnapshotTest.button("search", "Search", 700, 100, 900, 160)));
        submits = true;
        arrived(change("type", "{\"text\":\"dune\",\"submit\":true}", () -> goesTo("empty", "new")));
    }

    public void testKeySequenceWaitsForTheNewPage() throws Exception {
        tv.adb.output = service -> {
            if (service.contains("keyevent 23")) goesTo("empty", "new");
            return new byte[0];
        };
        arrived(change(RealContract.server(tv), "key", "{\"keys\":[\"DOWN\",\"CENTER\"]}"));
    }

    /** One screenshot, of the page that came. */
    public void testScreenshotWaitsForTheNewPage() throws Exception {
        input.sdk = 31;
        String[] shown = new String[1];
        input.screen = () -> {
            shown[0] = tv.current;
            return FakeInput.shows(false);
        };
        arrived(change("back", "{\"screenshot\":true}", () -> goesTo("empty", "new")));
        T.eq(1, input.screenshots);
        T.eq("new", shown[0]);
    }

    /** The look before the screenshot must not use up what the result says about a new screen. */
    public void testScreenshotOfANewAppKeepsItsEpochNew() throws Exception {
        input.sdk = 31;
        tv.duringGlobalAction = () -> goesTo("youtube", null);
        Map<String, Object> r = result(RealContract.server(tv, Platforms.standard(input)), "back",
                "{\"screenshot\":true}");
        T.eq(true, map(map(r.get("snapshot")).get("epoch")).get("is_new"));
        T.eq(1, input.screenshots);
    }

    /** A reading from just before the press still says the video plays. */
    public void testLeavingAVideoWaitsForTheNewPage() throws Exception {
        tv.mediaDump = MediaDumpTest.dump("media_session.playing");
        tv.duringGlobalAction = () -> {
            tv.mediaDump = MediaDumpTest.dump("media_session.idle");
            goesTo("empty", "new");
        };
        arrived(change(RealContract.server(tv), "back", "{}"));
    }

    public void testPageThatNeverComesIsNotSettled() throws Exception {
        Map<String, Object> change = change("select", "{}", () -> goesTo("empty", null));
        T.eq(false, change.get("settled"));
        T.eq(2, ((Number) change.get("removed")).intValue());
        T.check(tv.now - start >= 3000 && tv.now - start < 3200, "the usual maximum: " + (tv.now - start));
    }

    public void testNoChangeAndMovedFocusStayFast() throws Exception {
        fast(change("select", "{}", () -> { }));
        fast(change("select", "{}", () -> goesTo("old, other focus", null)));
    }

    /** A player hides its controls: an empty tree is its normal state. */
    public void testPlayingVideoStaysFast() throws Exception {
        input.audioPlaying = true;
        fast(change("back", "{}", () -> goesTo("empty", null)));
    }

    /** The keyboard came up over the page. */
    public void testKeyboardStaysFast() throws Exception {
        UiScreen s = SnapshotTest.screen(PKG, ACTIVITY);
        UiScreen.Window ime = new UiScreen.Window();
        ime.id = 50;
        ime.type = "ime";
        ime.layer = 1;
        ime.bounds = new int[] {0, 700, 1920, 1080};
        ime.packageName = s.imePackage;
        ime.root = SnapshotTest.node("keys", "android.widget.FrameLayout", 0, 700, 1920, 1080);
        s.windows.add(ime);
        tv.cache.put("keyboard", s);
        fast(change("select", "{}", () -> goesTo("keyboard", null)));
    }

    /** An app that shows nothing readable when it opens, such as Netflix. */
    public void testBlindAppStaysFast() throws Exception {
        tv.cache.put("blind", SnapshotTest.screen("com.netflix.ninja", "com.netflix.ninja.MainActivity"));
        fast(change("select", "{}", () -> goesTo("blind", null)));
    }

    /** From a screen without readable elements, an empty one says nothing. */
    public void testBlindScreenStaysFast() throws Exception {
        goesTo("empty", null);
        fast(change("back", "{}", () -> tv.lastChange = tv.now));
    }
}
