package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.androidtv.mcpserver.core.legacy.FakeLocalAdb;

/**
 * A fake in-app search screen that moves focus geometrically, like Android's FocusFinder: a left tab bar (Home,
 * Search, Library), a wide search field at the top, and a column of suggestions under the field. CENTER on the
 * field opens the on-screen keyboard (an IME window); while it is open the D-pad moves between its keys, not
 * the app's focus, and BACK closes only the keyboard. Keys arrive through its fake local ADB link.
 */
final class SearchTv implements Device {
    static final String PKG = "com.example.movies";
    static final String ACTIVITY = PKG + ".SearchActivity";

    /** Focusable views by label: left, top, right, bottom. */
    final Map<String, int[]> views = new LinkedHashMap<>();
    String focus = "field";
    boolean imeShown;
    /** The field swallows DOWN even with the keyboard closed (an app or IME quirk). */
    boolean fieldEatsDown;
    /** The keyboard stays open on BACK. */
    boolean imeIgnoresBack;
    final List<String> keys = new ArrayList<>();
    final FakeLocalAdb adb = new FakeLocalAdb();
    long now = 9_000_000;
    long lastChange = now;

    SearchTv() {
        views.put("Home", new int[] {20, 200, 180, 280});
        views.put("Search", new int[] {20, 300, 180, 380});
        views.put("Library", new int[] {20, 400, 180, 480});
        views.put("field", new int[] {250, 60, 1700, 140});
        views.put("Hokum", new int[] {250, 200, 900, 270});
        views.put("Hokum: The Witch", new int[] {250, 280, 900, 350});
        views.put("Holy Spider", new int[] {250, 360, 900, 430});
        adb.output = service -> {
            if (service.startsWith("shell:input keyevent")) {
                for (String part : service.substring("shell:input keyevent".length()).trim().split(" ")) {
                    if (!part.startsWith("--")) key(GridTv.KEYS.get(Integer.parseInt(part)));
                }
            }
            return new byte[0];
        };
    }

    void key(String k) {
        keys.add(k);
        lastChange = now;
        if (imeShown) {
            if ("BACK".equals(k) && !imeIgnoresBack) imeShown = false; // the keyboard takes BACK and every D-pad key
            return;
        }
        if ("CENTER".equals(k)) {
            if ("field".equals(focus)) imeShown = true;
            return;
        }
        if ("DOWN".equals(k) && fieldEatsDown && "field".equals(focus)) return;
        String next = next(k);
        if (next != null) focus = next;
    }

    /** FocusFinder-like: candidates beyond focus in that direction, those in the beam first, then nearest. */
    String next(String dir) {
        int[] f = views.get(focus);
        String best = null;
        long bestScore = Long.MAX_VALUE;
        for (Map.Entry<String, int[]> e : views.entrySet()) {
            int[] c = e.getValue();
            boolean beyond;
            boolean beam;
            long major;
            long minor;
            switch (dir) {
                case "UP": beyond = c[3] <= f[1]; beam = c[0] < f[2] && c[2] > f[0]; major = f[1] - c[3]; minor = Math.abs(cx(c) - cx(f)); break;
                case "DOWN": beyond = c[1] >= f[3]; beam = c[0] < f[2] && c[2] > f[0]; major = c[1] - f[3]; minor = Math.abs(cx(c) - cx(f)); break;
                case "LEFT": beyond = c[2] <= f[0]; beam = c[1] < f[3] && c[3] > f[1]; major = f[0] - c[2]; minor = Math.abs(cy(c) - cy(f)); break;
                case "RIGHT": beyond = c[0] >= f[2]; beam = c[1] < f[3] && c[3] > f[1]; major = c[0] - f[2]; minor = Math.abs(cy(c) - cy(f)); break;
                default: return null;
            }
            if (!beyond) continue;
            // A wide field has nothing to its left in its beam: FocusFinder then takes the nearest view out of
            // the beam, here a tab of the side bar.
            long score = (beam ? 0 : 1_000_000_000L) + 13 * major * major + minor * minor;
            if (score < bestScore) {
                bestScore = score;
                best = e.getKey();
            }
        }
        return best;
    }

    private static int cx(int[] b) {
        return (b[0] + b[2]) / 2;
    }

    private static int cy(int[] b) {
        return (b[1] + b[3]) / 2;
    }

    @Override
    public UiScreen capture() {
        UiScreen s = new UiScreen();
        s.eventPackage = PKG;
        s.eventActivity = ACTIVITY;
        UiScreen.Window w = new UiScreen.Window();
        w.id = 5;
        w.focused = true;
        w.active = true;
        w.bounds = new int[] {0, 0, 1920, 1080};
        w.packageName = PKG;
        UiNode root = SnapshotTest.node("root", "android.widget.FrameLayout", 0, 0, 1920, 1080);
        UiNode bar = SnapshotTest.node("bar", "android.widget.LinearLayout", 0, 180, 200, 500);
        UiNode list = SnapshotTest.node("list", "androidx.recyclerview.widget.RecyclerView", 250, 190, 900, 440);
        list.focusable = true;
        list.scrollable = true;
        list.collectionRows = 3;
        list.collectionCols = 1;
        for (Map.Entry<String, int[]> e : views.entrySet()) {
            int[] b = e.getValue();
            UiNode n;
            if ("field".equals(e.getKey())) {
                n = SnapshotTest.node("field", "android.widget.EditText", b[0], b[1], b[2], b[3]);
                n.editable = true;
                n.focusable = true;
                n.clickable = true;
                n.hint = "Search movies";
                n.text = "Search movies";
                n.showingHint = true;
                n.actions = UiNode.ACT_FOCUS | UiNode.ACT_CLICK | UiNode.ACT_SET_TEXT;
                root.children.add(n);
            } else {
                n = SnapshotTest.button("v" + e.getKey().hashCode(), e.getKey(), b[0], b[1], b[2], b[3]);
                n.collectionItem = b[0] >= 250;
                (b[0] < 250 ? bar : list).children.add(n);
            }
            n.focused = e.getKey().equals(focus);
        }
        root.children.add(bar);
        root.children.add(list);
        w.root = root;
        s.windows.add(w);
        if (imeShown) {
            UiScreen.Window ime = new UiScreen.Window();
            ime.id = 6;
            ime.type = "ime";
            ime.layer = 3;
            ime.bounds = new int[] {540, 600, 1380, 1080};
            ime.packageName = "com.google.android.inputmethod.latin";
            UiNode kb = SnapshotTest.node("kb", "android.widget.FrameLayout", 540, 600, 1380, 1080);
            for (String k : Arrays.asList("q", "w", "e")) {
                UiNode key = SnapshotTest.button("k" + k, k, 560 + 60 * "qwe".indexOf(k), 620, 610 + 60 * "qwe".indexOf(k), 680);
                kb.children.add(key);
            }
            ime.root = kb;
            s.windows.add(0, ime);
        }
        return s;
    }

    @Override
    public boolean nodeAction(int windowId, String nodeId, int action) {
        return true; // accepted and ignored, like Google TV: the D-pad rungs do the work
    }

    @Override public boolean accessibility() { return true; }
    @Override public long uptimeMs() { return now; }
    @Override public long lastChangeMs() { return lastChange; }
    @Override public String foregroundPackage() { return PKG; }
    @Override public void sleep(long ms) { now += ms; }
    @Override public List<App> launcherApps() { return new ArrayList<>(); }
    @Override public String appLabel(String pkg) { return null; }
    @Override public String launcherPackage() { return "com.google.android.tvlauncher"; }
    @Override public boolean launch(String pkg) { return false; }
    @Override public String resolveLink(String uri, String pkg) { return null; }
    @Override public void openLink(String uri, String handler) {}
    @Override public boolean globalAction(String which) { return true; }

    /** The navigator's view of this TV, without the MCP layer. */
    Navigator.Tv nav(RefRegistry registry) {
        return new Navigator.Tv() {
            @Override
            public Snapshot look() {
                return SnapshotBuilder.build(capture(), registry, SnapshotTest.options());
            }

            @Override
            public boolean focusNode(Snapshot.Item t) {
                return true;
            }

            @Override
            public boolean keys() {
                return true;
            }

            @Override
            public void press(List<String> ks) {
                for (String k : ks) key(k);
            }

            @Override
            public void settle(long quietMs, long maxMs) {
                now += quietMs;
            }

            @Override
            public long now() {
                return now;
            }
        };
    }
}
