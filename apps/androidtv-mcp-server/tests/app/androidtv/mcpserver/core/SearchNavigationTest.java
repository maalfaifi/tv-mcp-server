package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.util.Arrays;
import java.util.Map;

/**
 * The navigator on {@link SearchTv}, an in-app search screen: a left tab bar, a wide search field and a
 * suggestion column under it, with the on-screen keyboard that takes the D-pad while it is open. Live session
 * (MovieBoxPro): moving from the field to a suggestion went LEFT into the tab bar.
 */
public class SearchNavigationTest {
    private final SearchTv tv = new SearchTv();
    private final RefRegistry registry = new RefRegistry();

    private Navigator.Result go(String label) throws Exception {
        Navigator.Tv nav = tv.nav(registry);
        Snapshot s = nav.look();
        return new Navigator(nav).focus(s, SafetyFloorTest.item(s, label));
    }

    public void testTheLayoutHasTheTrap() {
        // LEFT from the wide field has nothing in its beam: FocusFinder falls back to the side bar.
        T.eq("Home", tv.next("LEFT"));
        T.eq("Hokum", tv.next("DOWN"));
    }

    public void testFromTheFieldToASuggestionGoesDownNotLeft() throws Exception {
        Navigator.Result r = go("Holy Spider");
        T.check(r.ok, r.message);
        T.eq("Holy Spider", tv.focus);
        T.check(!tv.keys.contains("LEFT"), "never sideways: " + tv.keys);
        T.eq("DOWN", tv.keys.get(0));
    }

    public void testOpenKeyboardIsClosedWithBackFirst() throws Exception {
        tv.key("CENTER"); // the field opens the keyboard
        tv.keys.clear();
        T.check(tv.imeShown, "keyboard open");
        Navigator.Result r = go("Hokum");
        T.check(r.ok, r.message);
        T.check(r.closedIme, "closed the keyboard");
        T.eq(Arrays.asList("BACK", "DOWN"), tv.keys);
        T.eq("Hokum", tv.focus);
        T.check(!tv.imeShown, "keyboard closed");
    }

    public void testKeyboardLeftOpenAfterFocusMovedIsClosedToo() throws Exception {
        // Live: ACTION_FOCUS moved input focus to a suggestion and Gboard stayed open, taking the next CENTER.
        tv.key("CENTER");
        tv.focus = "Hokum";
        tv.keys.clear();
        Navigator.Result r = go("Hokum");
        T.check(r.ok, r.message);
        T.check(r.closedIme, "closed the keyboard");
        T.eq(Arrays.asList("BACK"), tv.keys);
        T.check(!tv.imeShown, "keyboard closed");
    }

    public void testKeyboardThatStaysOpenFails() throws Exception {
        tv.key("CENTER");
        tv.keys.clear();
        tv.imeIgnoresBack = true;
        Navigator.Result r = go("Hokum");
        T.check(!r.ok, "keyboard stayed");
        T.eq("keyboard", r.failure);
        T.contains(r.message, "keyboard stayed open");
        T.eq(Arrays.asList("BACK"), tv.keys);
    }

    public void testAFieldThatSwallowsDownFailsWithoutEnteringTheTabBar() throws Exception {
        tv.fieldEatsDown = true;
        Navigator.Result r = go("Hokum");
        T.check(!r.ok, "cannot get there");
        T.eq("dead-end", r.failure);
        T.eq("field", tv.focus);
        T.check(!tv.keys.contains("LEFT") && !tv.keys.contains("RIGHT"), "no sideways: " + tv.keys);
    }

    public void testDirectionsRespectOverlap() {
        Snapshot.Item field = item(250, 60, 1700, 140);
        T.eq(Arrays.asList("DOWN"), Navigator.directions(field, item(250, 200, 900, 270)));
        T.eq(Arrays.asList("UP"), Navigator.directions(item(250, 200, 900, 270), field));
        T.eq(Arrays.asList("RIGHT"), Navigator.directions(item(20, 200, 180, 280), item(250, 200, 900, 270)));
        // Neither overlaps: row first, as before.
        T.eq(Arrays.asList("DOWN", "RIGHT"), Navigator.directions(item(20, 60, 180, 140), item(250, 400, 900, 470)));
    }

    public void testSelectThroughTheKeyboardSaysSo() throws Exception {
        McpServer server = RealContract.server(tv, tv.adb);
        tv.key("CENTER");
        Map<String, Object> snap = map(FocusToolsTest.sc(FocusToolsTest.call(server, "snapshot", "{}")).get("snapshot"));
        T.eq(true, map(snap.get("ime")).get("visible"));
        int ref = -1;
        for (Object o : (java.util.List<?>) snap.get("elements")) {
            if ("Hokum: The Witch".equals(map(o).get("label"))) ref = ((Number) map(o).get("ref")).intValue();
        }
        Map<String, Object> r = FocusToolsTest.call(server, "focus", "{\"ref\":" + ref + "}");
        T.check(!r.containsKey("isError"), "ok: " + r);
        String action = (String) map(FocusToolsTest.sc(r).get("change")).get("action");
        T.contains(action, "after BACK closed the on-screen keyboard");
        T.contains(action, "BACK, DOWN x2");
        T.eq("Hokum: The Witch", tv.focus);
    }

    private static Snapshot.Item item(int l, int t, int r, int b) {
        Snapshot.Item it = new Snapshot.Item();
        it.bounds = new int[] {l, t, r, b};
        it.label = "";
        return it;
    }
}
