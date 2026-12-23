package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.androidtv.mcpserver.core.legacy.FakeLocalAdb;

/**
 * A fake Google TV home screen that moves focus like the real one, for the navigator and tv_focus/tv_select:
 * a top tab bar (sideways there switches the page below), rows of carousels under it that remember their own
 * selection, optional fixed-focus carousels (focus stays in the first slot and items scroll under it, the slot
 * views being recycled), accessibility focus that works or is ignored, walls, keys that skip an item, and
 * dropped keys. Keys arrive through its fake local ADB link ("input keyevent ...") or {@link #key}.
 */
final class GridTv implements Device {
    static final String PKG = "com.google.android.tvlauncher";
    static final String ACTIVITY = PKG + ".MainActivity";
    static final int TAB_TOP = 60;
    static final int ROW_TOP = 234;
    static final int ROW_STEP = 224;
    static final int CARD_W = 192;
    static final int CARD_STEP = 216;

    static final class Row {
        final String title;
        final String[] labels;
        boolean fixed;
        int sel;

        Row(String title, String... labels) {
            this.title = title;
            this.labels = labels;
        }

        Row fixedFocus() {
            fixed = true;
            return this;
        }
    }

    final List<String> tabs = new ArrayList<>(Arrays.asList("Home", "Shop", "Apps"));
    final Map<String, List<Row>> pages = new LinkedHashMap<>();
    int tab;
    /** Focused row: 0 = tab bar, else content row index + 1. */
    int fr;
    /** ACTION_FOCUS moves focus (else the launcher ignores it, like Google TV). */
    boolean a11yFocus;
    /** Like Android TV Home with an accessibility service on: pressing a card opens its context menu. */
    boolean menuOnPress;
    /** The card whose menu is open, or null; the menu's focused item. */
    String menuFor;
    int menuSel;
    static final String[] MENU = {"Open", "Move", "Remove from favorites"};
    /** ACTION_CLICK presses the node (else it is refused). */
    boolean clickWorks;
    /**
     * ACTION_CLICK is accepted and does nothing on an element without focus, or that got it less than 250 ms ago,
     * like in TCL's Settings.
     */
    boolean clickNeedsFocus;
    /** A first-row card shows one more text from when it first has focus. */
    String grows;
    private final Set<String> grown = new HashSet<>();
    /** Node ids that took a click, and the items they showed at that moment. */
    final List<String> clicked = new ArrayList<>();
    final List<String> clickedItems = new ArrayList<>();
    /** Items (by their name in the row) that show no text; and those that show none only while focused. */
    final Set<String> blank = new HashSet<>();
    final Set<String> blankFocused = new HashSet<>();
    /** Leanback rows remember their selection; false: nearest column. */
    boolean rememberRow = true;
    /** Drop every n-th key (0 = never), counted over all keys. */
    int dropEvery;
    /** Moves that do nothing from a row: "DOWN@1". */
    final Set<String> walls = new HashSet<>();
    /** Labels the D-pad jumps over. */
    final Set<String> skipped = new HashSet<>();
    final List<String> keys = new ArrayList<>();
    final List<String> nodeActions = new ArrayList<>();
    /** Labels pressed with CENTER or clicked. */
    final List<String> pressed = new ArrayList<>();
    long now = 5_000_000;
    long lastChange = now;
    private int keyCount;
    final FakeLocalAdb adb = new FakeLocalAdb();

    GridTv() {
        pages.put("Home", new ArrayList<>(Arrays.asList(
                new Row("Favorite Apps", "YouTube", "Netflix", "Shahid", "Buy Movie", "Prime Video"),
                new Row("Recently Added", "Coyote", "Wishes", "Becky", "The Social Reckoning", "High Society", "Dune")
                        .fixedFocus(),
                new Row("Trending", "T1", "T2", "T3", "T4"))));
        pages.put("Shop", new ArrayList<>(Arrays.asList(new Row("Movies to rent", "Arrival", "Heat", "Up"))));
        pages.put("Apps", new ArrayList<>(Arrays.asList(new Row("Your apps", "YouTube", "Netflix", "Settings app"))));
        adb.output = service -> {
            if (service.startsWith("shell:input keyevent")) {
                for (String part : service.substring("shell:input keyevent".length()).trim().split(" ")) {
                    if (part.startsWith("--")) continue;
                    key(KEYS.get(Integer.parseInt(part)));
                }
            }
            return new byte[0];
        };
    }

    static final Map<Integer, String> KEYS = new LinkedHashMap<>();

    static {
        KEYS.put(19, "UP");
        KEYS.put(20, "DOWN");
        KEYS.put(21, "LEFT");
        KEYS.put(22, "RIGHT");
        KEYS.put(23, "CENTER");
        KEYS.put(4, "BACK");
        KEYS.put(3, "HOME");
    }

    List<Row> rows() {
        return pages.get(tabs.get(tab));
    }

    String focusedLabel() {
        if (fr == 0) return tabs.get(tab);
        Row r = rows().get(fr - 1);
        return r.labels[r.sel];
    }

    void focusOn(String label) {
        for (int i = 0; i < rows().size(); i++) {
            Row r = rows().get(i);
            for (int j = 0; j < r.labels.length; j++) {
                if (r.labels[j].equals(label)) {
                    fr = i + 1;
                    r.sel = j;
                    return;
                }
            }
        }
        throw new IllegalArgumentException(label);
    }

    void key(String k) {
        keys.add(k);
        keyCount++;
        if (dropEvery > 0 && keyCount % dropEvery == 0) return;
        lastChange = now;
        if (menuFor != null) {
            if ("CENTER".equals(k)) {
                if (menuSel == 0) pressed.add(menuFor);
                menuFor = null;
            } else if ("BACK".equals(k)) {
                menuFor = null;
            } else if ("DOWN".equals(k) || "UP".equals(k)) {
                menuSel = Math.max(0, Math.min(MENU.length - 1, menuSel + ("DOWN".equals(k) ? 1 : -1)));
            }
            return;
        }
        if ("CENTER".equals(k) && menuOnPress && fr > 0) {
            menuFor = focusedLabel();
            menuSel = 0;
            return;
        }
        if (walls.contains(k + "@" + fr)) return;
        switch (k) {
            case "UP":
            case "DOWN": {
                int to = fr + ("UP".equals(k) ? -1 : 1);
                if (to < 0 || to > rows().size()) return;
                int x = focusX();
                fr = to;
                if (fr > 0 && !rememberRow) {
                    Row r = rows().get(fr - 1);
                    if (!r.fixed) r.sel = Math.max(0, Math.min(r.labels.length - 1, (x - 108) / CARD_STEP));
                }
                return;
            }
            case "LEFT":
            case "RIGHT": {
                int d = "RIGHT".equals(k) ? 1 : -1;
                if (fr == 0) {
                    tab = Math.max(0, Math.min(tabs.size() - 1, tab + d)); // switches the page
                    return;
                }
                Row r = rows().get(fr - 1);
                int to = r.sel + d;
                while (to >= 0 && to < r.labels.length && skipped.contains(r.labels[to])) to += d;
                if (to >= 0 && to < r.labels.length) r.sel = to;
                return;
            }
            case "CENTER":
                pressed.add(focusedLabel());
                return;
            default:
        }
    }

    private int focusX() {
        if (fr == 0) return 295 + tab * 140 + 70;
        Row r = rows().get(fr - 1);
        return r.fixed ? 108 + CARD_W / 2 : 108 + r.sel * CARD_STEP + CARD_W / 2;
    }

    // ------------------------------------------------------------------------------------- the tree

    /** Runs at the start of every capture (a screen that changes by itself, e.g. an overlay hiding). */
    Runnable onCapture;
    /** The home screen's window does not have input focus (another window takes the keys). */
    boolean windowUnfocused;

    @Override
    public UiScreen capture() {
        if (onCapture != null) onCapture.run();
        UiScreen s = new UiScreen();
        s.eventPackage = PKG;
        s.eventActivity = ACTIVITY;
        UiScreen.Window w = new UiScreen.Window();
        w.id = 3;
        w.type = "app";
        w.focused = !windowUnfocused;
        w.active = true;
        w.bounds = new int[] {0, 0, 1920, 1080};
        w.packageName = PKG;
        UiNode root = SnapshotTest.node("root", "android.widget.FrameLayout", 0, 0, 1920, 1080);
        UiNode bar = SnapshotTest.node("tabs", "android.widget.LinearLayout", 280, TAB_TOP - 10, 900, TAB_TOP + 57);
        bar.viewId = PKG + ":id/tab_title_container";
        for (int i = 0; i < tabs.size(); i++) {
            UiNode t = SnapshotTest.text("tab" + i, tabs.get(i), 295 + i * 140, TAB_TOP, 295 + i * 140 + 130, TAB_TOP + 47);
            t.focusable = true;
            t.actions = UiNode.ACT_FOCUS;
            t.focused = fr == 0 && tab == i;
            t.selected = tab == i;
            bar.children.add(t);
        }
        root.children.add(bar);
        List<Row> rows = rows();
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            int top = ROW_TOP + i * ROW_STEP;
            UiNode ch = SnapshotTest.node("p" + tab + "ch" + i, "android.widget.FrameLayout", 0, top - 50, 1920, top + 150);
            ch.children.add(SnapshotTest.text("p" + tab + "title" + i, r.title, 108, top - 50, 700, top - 10));
            UiNode list = SnapshotTest.node("p" + tab + "list" + i, "android.widget.HorizontalGridView", 0, top, 1920, top + 140);
            list.focusable = true;
            list.scrollable = true;
            list.collectionRows = 1;
            list.collectionCols = r.labels.length;
            int first = r.fixed ? r.sel : 0;
            for (int j = first; j < r.labels.length; j++) {
                int slot = j - first;
                int l = 108 + slot * CARD_STEP;
                if (l >= 1920) break;
                String id = r.fixed ? "p" + tab + "r" + i + "s" + slot : "p" + tab + "r" + i + "i" + j;
                boolean focused = fr == i + 1 && r.sel == j;
                boolean silent = blank.contains(r.labels[j]) || focused && blankFocused.contains(r.labels[j]);
                UiNode c = SnapshotTest.card(id, silent ? "" : r.labels[j], l, top, l + CARD_W, top + 140);
                c.focused = focused;
                c.actions |= UiNode.ACT_LONG_CLICK;
                if (c.focused && i == 0) grown.add(id);
                if (grows != null && grown.contains(id)) {
                    c.children.add(SnapshotTest.text(id + "more", grows, l, top, l + CARD_W, top + 140));
                }
                list.children.add(c);
            }
            ch.children.add(list);
            root.children.add(ch);
        }
        w.root = root;
        if (windowUnfocused) {
            // A full-screen surface on top that takes the keys (a player behind its own overlay window, say).
            UiScreen.Window v = new UiScreen.Window();
            v.id = 11;
            v.type = "app";
            v.layer = 1;
            v.focused = true;
            v.bounds = new int[] {0, 0, 1920, 1080};
            v.packageName = PKG;
            UiNode surface = SnapshotTest.node("surface", "android.widget.FrameLayout", 0, 0, 1920, 1080);
            surface.focusable = true;
            surface.focused = true;
            v.root = surface;
            s.windows.add(v);
        }
        if (menuFor != null) {
            w.focused = false;
            UiScreen.Window m = new UiScreen.Window();
            m.id = 9;
            m.type = "app";
            m.layer = 2;
            m.focused = true;
            m.title = "Popup Window";
            m.bounds = new int[] {108, 357, 568, 677};
            m.packageName = PKG;
            UiNode mr = SnapshotTest.node("menu", "android.widget.FrameLayout", 108, 357, 568, 677);
            mr.contentDesc = "Context Menu";
            mr.collectionRows = 3;
            mr.collectionCols = 0;
            for (int i = 0; i < MENU.length; i++) {
                UiNode item = SnapshotTest.node("mi" + i, "android.widget.LinearLayout", 108, 389 + i * 96, 568, 485 + i * 96);
                item.focusable = true;
                item.clickable = true;
                item.focused = i == menuSel;
                item.viewId = PKG + ":id/main_container";
                item.children.add(SnapshotTest.text("mt" + i, MENU[i], 220, 418 + i * 96, 568, 456 + i * 96));
                mr.children.add(item);
            }
            m.root = mr;
            s.windows.add(0, m);
        }
        s.windows.add(w);
        return s;
    }

    private boolean takesClick(Snapshot.Item it) {
        return it.label.equals(focusedLabel()) && now - lastChange >= 250;
    }

    @Override
    public boolean nodeAction(int windowId, String nodeId, int action) {
        nodeActions.add((action == UiNode.ACT_CLICK ? "click " : "focus ") + nodeId);
        if (action == UiNode.ACT_CLICK) {
            if (!clickWorks) return false;
            clicked.add(nodeId);
            clickedItems.add(itemAt(nodeId));
            for (Snapshot.Item it : SnapshotBuilder.build(capture(), new RefRegistry(), SnapshotTest.options()).items.values()) {
                if (it.nodeId.equals(nodeId) && (!clickNeedsFocus || takesClick(it))) pressed.add(it.label);
            }
            return true;
        }
        if (!a11yFocus) return true; // accepted, and ignored
        lastChange = now;
        if (nodeId.startsWith("tab")) {
            tab = Integer.parseInt(nodeId.substring(3));
            fr = 0;
            return true;
        }
        int[] at = place(nodeId);
        fr = at[0] + 1;
        rows().get(at[0]).sel = at[1];
        return true;
    }

    /** Row and item index a card's node shows now. */
    private int[] place(String nodeId) {
        int split = nodeId.lastIndexOf(nodeId.contains("s") ? 's' : 'i');
        int r = Integer.parseInt(nodeId.substring(nodeId.indexOf('r') + 1, split));
        int j = Integer.parseInt(nodeId.substring(split + 1));
        Row row = rows().get(r);
        return new int[] {r, row.fixed ? row.sel + j : j};
    }

    private String itemAt(String nodeId) {
        if (nodeId.startsWith("tab")) return nodeId;
        int[] at = place(nodeId);
        return rows().get(at[0]).labels[at[1]];
    }

    @Override public boolean accessibility() { return true; }
    @Override public long uptimeMs() { return now; }
    @Override public long lastChangeMs() { return lastChange; }
    @Override public String foregroundPackage() { return PKG; }
    @Override public void sleep(long ms) { now += ms; }
    @Override public List<App> launcherApps() { return new ArrayList<>(); }
    @Override public String appLabel(String pkg) { return PKG.equals(pkg) ? "Android TV Home" : null; }
    @Override public String launcherPackage() { return PKG; }
    @Override public boolean launch(String pkg) { return false; }
    @Override public String resolveLink(String uri, String pkg) { return null; }
    @Override public void openLink(String uri, String handler) {}
    @Override public boolean globalAction(String which) { return true; }

    /** The navigator's view of this TV, without the MCP layer. */
    Navigator.Tv nav(RefRegistry registry) {
        GridTv self = this;
        return new Navigator.Tv() {
            @Override
            public Snapshot look() {
                return SnapshotBuilder.build(capture(), registry, SnapshotTest.options());
            }

            @Override
            public boolean focusNode(Snapshot.Item t) {
                return self.nodeAction(t.windowId, t.nodeId, UiNode.ACT_FOCUS);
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
