package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Turns a captured {@link UiScreen} into the contract's Snapshot (protocol/README.md section 6): element
 * filtering, labels, roles, rows, texts, focus, text fields, perception, priority ordering and caps. Refs and
 * epochs come from the {@link RefRegistry}. Pure Java.
 */
public final class SnapshotBuilder {
    public static final int TEXTS_MAX = 40;
    public static final int TEXT_MAX_CHARS = 300;
    public static final int TEXTS_TOTAL_CHARS = 4000;
    public static final int LABEL_MAX = 120;
    public static final int DETAIL_MAX = 200;
    public static final int WINDOWS_MAX = 16;
    public static final int ROWS_MAX = 50;
    public static final int ROW_REFS_MAX = 200;

    /** App windows of these packages are system dialogs (permission prompts, "Allow debugging", installers). */
    static final Set<String> DIALOG_PACKAGES = new HashSet<>(Arrays.asList(
            "android", "com.android.systemui", "com.android.permissioncontroller",
            "com.google.android.permissioncontroller", "com.android.packageinstaller",
            "com.google.android.packageinstaller"));

    /** Per-call options. */
    public static final class Options {
        public String region = "all";
        public int maxElements = InfoTool.MAX_ELEMENTS_DEFAULT;
        /** Launcher label of a package (UNTRUSTED), or null. */
        public Function<String, String> appLabel = p -> null;
        /** Whether screenshots / key injection work in this build: hints only suggest what is available. */
        public boolean screenshots;
        public boolean keys;
        /** The server IME's package, or null when this build has none. */
        public String ownImePackage;
        /** Status of a screenshot taken with this snapshot, recorded as the epoch's capture; null if none. */
        public String captureStatus;
        /**
         * The server's package while its own screen is in front ({@link Device#ownScreen()}), else null. Then the
         * snapshot names it as the app and lists nothing: other windows' events and nodes would be stale.
         */
        public String ownScreen;
    }

    // --------------------------------------------------------------------------------------- internals

    private static final class Win {
        UiScreen.Window w;
        String type;
    }

    private static final class El {
        UiNode node;
        Win win;
        Row container;
        String identity;
        int ref;
        String role;
        String label;
        /** For unlabeled elements: the view id in words (UNTRUSTED), or null. */
        String labelHint;
        String detail;
        boolean ime;
        boolean focused;
        int finalRow = -1;
    }

    private static final class Row {
        String key;
        UiNode node; // null for y-band rows
        Win win;
        final List<El> els = new ArrayList<>();
        String title;
        String orientation;
        boolean before;
        boolean after;
        UiNode titleNode;
    }

    private static final class Txt {
        String text;
        Win win;
        Row row;
        int[] bounds;
        UiNode node;
    }

    private final UiScreen screen;
    private final RefRegistry registry;
    private final Options opt;
    private final List<Win> wins = new ArrayList<>();
    private final List<El> els = new ArrayList<>();
    private final Map<UiNode, El> elByNode = new IdentityHashMap<>();
    private final Map<UiNode, Row> rowByNode = new IdentityHashMap<>();
    private final List<Row> bandRows = new ArrayList<>();
    private final List<Txt> txts = new ArrayList<>();
    private final Map<UiNode, Boolean> hasCandidateBelow = new IdentityHashMap<>();
    private final Map<UiNode, UiNode> parentOf = new IdentityHashMap<>();

    private SnapshotBuilder(UiScreen screen, RefRegistry registry, Options opt) {
        this.screen = screen;
        this.registry = registry;
        this.opt = opt;
    }

    /** Builds a snapshot. Holds the registry's monitor for the whole build. */
    public static Snapshot build(UiScreen screen, RefRegistry registry, Options options) {
        synchronized (registry) {
            return new SnapshotBuilder(screen, registry, options).run();
        }
    }

    private Snapshot run() {
        // 0. Split PINs (one digit per box) are masked before anything reads a box.
        for (UiScreen.Window w : screen.windows) UiNode.markSplitPins(w.root);
        // 1. Windows, top-most first.
        List<UiScreen.Window> ws = opt.ownScreen != null ? new ArrayList<>() : new ArrayList<>(screen.windows);
        ws.sort((a, b) -> Integer.compare(b.layer, a.layer));
        UiScreen.Window fg = foregroundWindow(ws);
        String pkg = opt.ownScreen != null ? opt.ownScreen : fg != null && fg.packageName != null ? fg.packageName
                : screen.eventPackage != null ? screen.eventPackage : "";
        for (UiScreen.Window w : ws) {
            Win win = new Win();
            win.w = w;
            win.type = windowType(w, pkg, fg);
            wins.add(win);
        }

        // 2. Epoch.
        String activity = pkg.equals(screen.eventPackage) ? screen.eventActivity : null;
        RefRegistry.Entered epoch = registry.enter(pkg, activity, fg == null ? null : fg.title);
        if (opt.captureStatus != null) registry.capture(opt.captureStatus);

        // 3. Elements, containers and texts.
        for (Win win : wins) {
            if (win.w.root == null) continue;
            markCandidates(win.w.root, null);
            walk(win.w.root, win, null, null);
        }
        groupBands();
        for (Row r : allRows()) finishRow(r);

        // 4. Labels, roles, identities, refs (assigned in reading order so new screens read 1, 2, 3...).
        for (El e : els) {
            e.label = label(e);
            // Hints are for buttons and cards, not for full-screen surfaces (a player's or a web app's view).
            boolean small = (long) e.node.width() * e.node.height() * 4
                    < (long) Math.max(1, screen.width) * Math.max(1, screen.height);
            e.labelHint = e.label.isEmpty() && small ? idWords(e.node.viewId) : null;
            e.detail = detail(e);
            e.role = role(e);
            e.identity = e.win.w.id + "|" + e.node.id + "|" + e.label;
        }
        List<Row> rowsInOrder = readingOrder(allRows());
        List<El> reading = new ArrayList<>();
        for (Row r : rowsInOrder) reading.addAll(r.els);
        List<El> loose = new ArrayList<>();
        for (El e : els) if (e.container == null) loose.add(e);
        loose.sort(BY_POSITION);
        reading.addAll(loose);
        for (El e : reading) e.ref = registry.ref(e.identity);

        // 5. Focus: the innermost focused node, preferring the focused window.
        El focus = focusedElement();
        if (focus != null) focus.focused = true;

        // 6. Region and priority order.
        List<El> visible = new ArrayList<>();
        for (El e : reading) {
            if (e.ime && !"ime".equals(opt.region)) continue;
            visible.add(e);
        }
        List<El> chosen;
        boolean untruncated = false;
        switch (opt.region) {
            case "focus":
                chosen = new ArrayList<>();
                if (focus != null) {
                    chosen.add(focus);
                    if (focus.container != null) {
                        for (El e : nearestFirst(focus.container.els, focus)) if (e != focus) chosen.add(e);
                    }
                }
                untruncated = true;
                break;
            case "dialog":
                chosen = new ArrayList<>();
                for (El e : priority(visible, focus, rowsInOrder)) if ("system_dialog".equals(e.win.type)) chosen.add(e);
                break;
            default:
                chosen = priority(visible, focus, rowsInOrder);
        }
        int cap = untruncated ? InfoTool.MAX_ELEMENTS_MAX : opt.maxElements;
        int omitted = Math.max(0, chosen.size() - cap);
        List<El> kept = chosen.subList(0, Math.min(chosen.size(), cap));
        Set<El> keptSet = Collections.newSetFromMap(new IdentityHashMap<>());
        keptSet.addAll(kept);

        // 7. Rows that survived, in reading order, re-indexed.
        List<Map<String, Object>> rowsJson = new ArrayList<>();
        List<Integer> rowsTruncated = new ArrayList<>();
        Map<Row, Integer> rowIndex = new IdentityHashMap<>();
        for (Row r : rowsInOrder) {
            List<Object> refs = new ArrayList<>();
            boolean cut = false;
            for (El e : r.els) {
                if (keptSet.contains(e)) refs.add(e.ref);
                else if (!e.ime || "ime".equals(opt.region)) cut = true;
            }
            if (refs.isEmpty() || rowsJson.size() >= ROWS_MAX) continue;
            if (refs.size() > ROW_REFS_MAX) {
                refs = new ArrayList<>(refs.subList(0, ROW_REFS_MAX));
                cut = true;
            }
            int index = rowsJson.size();
            rowIndex.put(r, index);
            if (cut && rowsTruncated.size() < 50) rowsTruncated.add(index);
            rowsJson.add(Json.obj("index", index, "title", r.title == null ? null : clip(r.title, LABEL_MAX),
                    "orientation", r.orientation, "refs", refs, "more_before", r.before, "more_after", r.after));
        }
        List<Object> elementsJson = new ArrayList<>();
        for (El e : kept) {
            Integer ri = e.container == null ? null : rowIndex.get(e.container);
            e.finalRow = ri == null ? -1 : ri;
            // A kept element whose row was dropped (row cap) is listed without a row.
            elementsJson.add(elementJson(e));
        }

        // 8. Texts.
        List<Object> textsJson = new ArrayList<>();
        int textsOmitted = texts(textsJson, keptSet, rowIndex, focus);

        // 9. Windows, IME, focus, perception.
        List<Object> windowsJson = new ArrayList<>();
        Map<Integer, Map<String, Object>> windowsById = new LinkedHashMap<>();
        boolean imeVisible = false;
        for (Win win : wins) {
            if ("ime".equals(win.type)) imeVisible = true;
            Map<String, Object> wj = windowJson(win);
            if (windowsJson.size() < WINDOWS_MAX) windowsJson.add(wj);
            windowsById.put(win.w.id, wj);
        }
        Object imeTarget = null;
        if (imeVisible && focus != null && "text_field".equals(focus.role)) imeTarget = focus.ref;
        Map<String, Object> ime = Json.obj("visible", imeVisible,
                "package", screen.imePackage == null ? null : clip(screen.imePackage, 200),
                "tvmcp_ime", screen.imePackage != null && screen.imePackage.equals(opt.ownImePackage),
                "target", imeTarget);
        Map<String, Object> focusJson = null;
        if (focus != null) {
            boolean listed = keptSet.contains(focus);
            focusJson = Json.obj("ref", listed ? (Object) focus.ref : null, "role", focus.role,
                    "label", focus.label, "row", listed && focus.finalRow >= 0 ? (Object) focus.finalRow : null);
        }
        Map<String, Object> perception = perception(focus);

        // 10. Reindex bookkeeping and truncation note.
        Set<String> identities = new HashSet<>();
        for (El e : els) if (!e.ime) identities.add(e.identity);
        boolean reindexed = registry.present(identities) && !epoch.isNew;
        registry.markDelivered();
        String note = null;
        if (omitted > 0) {
            note = omitted + " elements were cut. Move focus into the row you need and call tv_snapshot with "
                    + "region=\"focus\", or raise max_elements (now " + opt.maxElements + ", max "
                    + InfoTool.MAX_ELEMENTS_MAX + ").";
        }
        if (textsOmitted > 0) note = (note == null ? "" : note + " ") + textsOmitted + " text blocks were cut.";
        if ("focus".equals(opt.region) && focus == null) {
            note = "Nothing has focus, so region=\"focus\" is empty. Call tv_snapshot with region=\"all\".";
        }

        long snapshotId = registry.nextSnapshotId();
        Map<String, Object> app = Json.obj("package", clip(pkg, 200),
                "activity", activity == null ? null : clip(shortActivity(pkg, activity), 200),
                "label", labelOf(pkg));
        Map<String, Object> json = Json.obj(
                "snapshot_id", snapshotId,
                "taken_at_ms", Math.max(0, screen.takenAtMs),
                "region", opt.region,
                "epoch", Json.obj("id", epoch.id, "is_new", epoch.isNew, "reindexed", reindexed),
                "app", app,
                "screen", Json.obj("width", Math.max(1, screen.width), "height", Math.max(1, screen.height)),
                "windows", windowsJson,
                "ime", ime,
                "focus", focusJson,
                "elements", elementsJson,
                "rows", rowsJson,
                "texts", textsJson,
                "playback", null,
                "perception", perception,
                "truncation", Json.obj("elements_omitted", omitted, "texts_omitted", textsOmitted,
                        "rows_truncated", new ArrayList<Object>(rowsTruncated),
                        "note", note == null ? null : clip(note, 300)));

        Set<Integer> refs = new LinkedHashSet<>();
        Map<Integer, String> labels = new HashMap<>();
        Map<Integer, String> roles = new HashMap<>();
        List<String> searchable = new ArrayList<>();
        for (El e : reading) {
            if (e.ime) continue;
            refs.add(e.ref);
            labels.put(e.ref, e.label);
            roles.put(e.ref, e.role);
            if (!e.label.isEmpty()) searchable.add(e.label.toLowerCase(Locale.ROOT));
            if (e.detail != null) searchable.add(e.detail.toLowerCase(Locale.ROOT));
        }
        for (Txt t : txts) searchable.add(t.text.toLowerCase(Locale.ROOT));
        Snapshot snap = new Snapshot(json, snapshotId, epoch.id, pkg, activity, focusJson, refs, labels, roles,
                windowsById, imeVisible, searchable, (String) perception.get("tree"));
        facts(snap, reading, rowsInOrder, rowIndex, focus, fg);
        return snap;
    }

    /** The node or a visible descendant is a switch, checkbox or slider. */
    private static boolean control(UiNode n) {
        String cls = n.shortClass().toLowerCase(Locale.ROOT);
        if (n.checkable || n.range || cls.contains("switch") || cls.contains("checkbox") || cls.contains("seekbar")
                || cls.contains("slider") || cls.contains("toggle")) {
            return true;
        }
        for (UiNode c : n.children) if (c.visible && control(c)) return true;
        return false;
    }

    /** The untruncated per-element facts tools need beyond the JSON (navigation, the safety floor). */
    private void facts(Snapshot snap, List<El> reading, List<Row> rowsInOrder, Map<Row, Integer> rowIndex, El focus,
            UiScreen.Window fg) {
        for (El e : reading) {
            if (e.ime) continue;
            UiNode n = e.node;
            Snapshot.Item it = new Snapshot.Item();
            it.ref = e.ref;
            it.role = e.role;
            it.label = e.label;
            it.labelHint = e.labelHint;
            it.detail = e.detail;
            it.bounds = n.bounds.clone();
            if (e.container != null) {
                it.rowKey = e.container.key;
                it.rowTitle = e.container.title == null ? null : clip(e.container.title, LABEL_MAX);
                it.rowOrientation = e.container.orientation;
            }
            it.windowId = e.win.w.id;
            it.windowType = e.win.type;
            it.windowPackage = e.win.w.packageName;
            it.windowFocused = e.win.w.focused;
            it.windowTitle = e.win.w.title == null ? null : clip(norm(e.win.w.title), LABEL_MAX);
            it.nodeId = n.id;
            it.className = n.shortClass();
            it.focusable = n.focusable;
            it.clickable = n.clickable;
            it.checkable = n.checkable;
            it.control = control(n);
            it.enabled = n.enabled;
            it.editable = n.editable;
            it.sensitive = n.editable && n.isSensitive();
            if (n.editable) {
                // The field's own value: "" when it shows its hint; the mask for sensitive fields (never the text).
                String v = n.showingHint || n.text == null ? "" : n.text;
                it.value = it.sensitive ? UiNode.mask(v) : v;
                it.focused = n.focused;
            }
            String hint = norm(n.hint);
            it.hint = hint == null || hint.isEmpty() ? null : clip(hint, LABEL_MAX);
            it.actions = n.actions;
            snap.items.put(it.ref, it);
        }
        for (Row r : rowsInOrder) {
            Snapshot.RowInfo ri = new Snapshot.RowInfo();
            ri.key = r.key;
            ri.orientation = r.orientation;
            ri.title = r.title == null ? null : clip(r.title, LABEL_MAX);
            Integer idx = rowIndex.get(r);
            ri.index = idx == null ? -1 : idx;
            for (El e : r.els) if (!e.ime) ri.refs.add(e.ref);
            if (!ri.refs.isEmpty()) snap.rows.add(ri);
        }
        snap.focusRef = focus == null || focus.ime ? 0 : focus.ref;
        for (Txt t : txts) {
            if ("ime".equals(t.win.type)) continue;
            snap.texts.add(t.text);
            if ("system_dialog".equals(t.win.type)) snap.dialogTexts.add(t.text);
        }
        snap.windowTitle = fg == null || fg.title == null ? null : clip(norm(fg.title), LABEL_MAX);
    }

    // ------------------------------------------------------------------------------------- windows

    /** The top-most app window that is not a system dialog and covers most of the screen, else any app window. */
    private UiScreen.Window foregroundWindow(List<UiScreen.Window> ws) {
        long screenArea = (long) Math.max(1, screen.width) * Math.max(1, screen.height);
        UiScreen.Window any = null;
        for (UiScreen.Window w : ws) {
            if (!"app".equals(w.type) || w.packageName == null || DIALOG_PACKAGES.contains(w.packageName)) continue;
            long area = (long) Math.max(0, w.bounds[2] - w.bounds[0]) * Math.max(0, w.bounds[3] - w.bounds[1]);
            if (area * 2 >= screenArea) return w;
            if (any == null) any = w;
        }
        if (any != null) return any;
        for (UiScreen.Window w : ws) if ("app".equals(w.type)) return w;
        return null;
    }

    private static String windowType(UiScreen.Window w, String fgPackage, UiScreen.Window fg) {
        switch (w.type) {
            case "ime":
                return "ime";
            case "overlay":
                return "overlay";
            case "app":
                if (w.packageName != null && DIALOG_PACKAGES.contains(w.packageName)) return "system_dialog";
                if (w != fg && w.packageName != null && !w.packageName.equals(fgPackage)) return "overlay";
                return "app";
            case "system":
                return "android".equals(w.packageName) ? "system_dialog" : "system";
            default:
                return "system";
        }
    }

    private static Map<String, Object> windowJson(Win win) {
        return Json.obj("id", win.w.id, "type", win.type,
                "package", win.w.packageName == null ? null : clip(win.w.packageName, 200),
                "title", win.w.title == null ? null : clip(norm(win.w.title), LABEL_MAX),
                "focused", win.w.focused, "layer", win.w.layer);
    }

    // ------------------------------------------------------------------------------------- tree walk

    private boolean usable(UiNode n) {
        if (!n.visible) return false;
        int l = Math.max(0, n.bounds[0]);
        int t = Math.max(0, n.bounds[1]);
        int r = Math.min(Math.max(1, screen.width), n.bounds[2]);
        int b = Math.min(Math.max(1, screen.height), n.bounds[3]);
        return r > l && b > t;
    }

    private static boolean interactive(UiNode n) {
        return n.focusable || n.clickable || n.editable || n.checkable;
    }

    private static boolean containerish(UiNode n) {
        return n.scrollable || n.isCollection();
    }

    /** Post-order: records whether each node has an interactive, usable node somewhere below it. */
    private boolean markCandidates(UiNode n, UiNode parent) {
        parentOf.put(n, parent);
        boolean below = false;
        for (UiNode c : n.children) {
            if (markCandidates(c, n)) below = true;
        }
        hasCandidateBelow.put(n, below);
        return below || (usable(n) && interactive(n));
    }

    private boolean isElement(UiNode n) {
        if (!usable(n) || !interactive(n)) return false;
        // A scrolling list or collection with items inside is a row container, not an element.
        return !(containerish(n) && hasCandidateBelow.get(n));
    }

    private void walk(UiNode n, Win win, Row container, El owner) {
        if (!n.visible) return; // invisible subtrees are off screen or hidden
        Row here = container;
        El ownerHere = owner;
        if (containerish(n) && hasCandidateBelow.get(n) && usable(n)) {
            Row r = new Row();
            r.key = win.w.id + "|" + n.id;
            r.node = n;
            r.win = win;
            rowByNode.put(n, r);
            here = r;
        }
        if (isElement(n)) {
            El e = new El();
            e.node = n;
            e.win = win;
            e.container = container; // the nearest container above, not the node itself
            e.ime = "ime".equals(win.type);
            els.add(e);
            elByNode.put(n, e);
            if (container != null) container.els.add(e);
            ownerHere = e;
        } else if (owner == null && usable(n)) {
            String t = ownText(n);
            if (!t.isEmpty() && !n.editable) {
                Txt x = new Txt();
                x.text = t;
                x.win = win;
                x.row = container;
                x.bounds = n.bounds;
                x.node = n;
                txts.add(x);
            }
        }
        for (UiNode c : n.children) walk(c, win, here, ownerHere);
    }

    private List<Row> allRows() {
        List<Row> out = new ArrayList<>();
        for (Row r : rowByNode.values()) if (!r.els.isEmpty()) out.add(r);
        out.addAll(bandRows);
        return out;
    }

    /** Elements in no container are grouped by y-band; a band of two or more is a horizontal row. */
    private void groupBands() {
        Map<Win, List<El>> byWin = new LinkedHashMap<>();
        for (El e : els) {
            if (e.container != null) continue;
            byWin.computeIfAbsent(e.win, k -> new ArrayList<>()).add(e);
        }
        for (Map.Entry<Win, List<El>> entry : byWin.entrySet()) {
            List<El> list = entry.getValue();
            list.sort(BY_POSITION);
            List<List<El>> bands = new ArrayList<>();
            for (El e : list) {
                List<El> home = null;
                for (List<El> band : bands) {
                    El first = band.get(0);
                    if (sameBand(first.node.bounds, e.node.bounds)) {
                        home = band;
                        break;
                    }
                }
                if (home == null) {
                    home = new ArrayList<>();
                    bands.add(home);
                }
                home.add(e);
            }
            int i = 0;
            for (List<El> band : bands) {
                if (band.size() < 2) continue;
                Row r = new Row();
                r.key = entry.getKey().w.id + "|band" + i++;
                r.win = entry.getKey();
                r.orientation = "horizontal";
                for (El e : band) {
                    e.container = r;
                    r.els.add(e);
                }
                r.els.sort(BY_POSITION_X);
                bandRows.add(r);
            }
        }
    }

    /** Two boxes share a band when each one's vertical centre lies inside the other's vertical extent. */
    private static boolean sameBand(int[] a, int[] b) {
        int ca = (a[1] + a[3]) / 2;
        int cb = (b[1] + b[3]) / 2;
        return ca >= b[1] && ca <= b[3] && cb >= a[1] && cb <= a[3];
    }

    private void finishRow(Row r) {
        if (r.node == null) return; // band rows are already finished
        r.before = r.node.has(UiNode.ACT_SCROLL_BACKWARD);
        r.after = r.node.has(UiNode.ACT_SCROLL_FORWARD);
        r.orientation = orientation(r);
        r.els.sort("horizontal".equals(r.orientation) ? BY_POSITION_X : BY_POSITION);
        r.title = rowTitle(r);
    }

    private static String orientation(Row r) {
        UiNode n = r.node;
        if (n.collectionRows == 1 && n.collectionCols > 1) return "horizontal";
        if (n.collectionCols == 1 && n.collectionRows > 1) return "vertical";
        if (n.collectionRows > 1 && n.collectionCols > 1) return "grid";
        if (r.els.size() < 2) return n.width() >= n.height() ? "horizontal" : "vertical";
        boolean sameY = true;
        boolean sameX = true;
        int[] f = r.els.get(0).node.bounds;
        for (El e : r.els) {
            int[] b = e.node.bounds;
            if (!sameBand(f, b)) sameY = false;
            int cx = (b[0] + b[2]) / 2;
            int fx = (f[0] + f[2]) / 2;
            if (!(cx >= f[0] && cx <= f[2] && fx >= b[0] && fx <= b[2])) sameX = false;
        }
        if (sameY) return "horizontal";
        if (sameX) return "vertical";
        return "grid";
    }

    /**
     * The row heading: the container's own description or pane title, else the closest text just above the
     * container among its parent's other descendants (Leanback's "channel_title" pattern).
     */
    private String rowTitle(Row r) {
        UiNode n = r.node;
        String own = n.paneTitle != null && !norm(n.paneTitle).isEmpty() ? norm(n.paneTitle)
                : n.contentDesc != null ? norm(n.contentDesc) : "";
        if (!own.isEmpty()) return own;
        // A heading inside the list, above its first item (Settings' "General Settings").
        int firstTop = minTop(r);
        for (Txt t : txts) {
            if (isInside(t.node, n) && t.bounds[3] <= firstTop + 8 && isHeading(t.node, n)) {
                r.titleNode = t.node;
                return t.text;
            }
        }
        UiNode parent = parentOf.get(n);
        if (parent == null) return null;
        Txt best = null;
        int bestGap = Integer.MAX_VALUE;
        for (Txt t : txts) {
            if (!isInside(t.node, parent) || isInside(t.node, n)) continue;
            int gap = n.bounds[1] - t.bounds[3];
            boolean overlapsX = t.bounds[0] < n.bounds[2] && t.bounds[2] > n.bounds[0];
            if (gap < -40 || gap > 120 || !overlapsX) continue;
            if (Math.abs(gap) < bestGap) {
                bestGap = Math.abs(gap);
                best = t;
            }
        }
        if (best == null) return null;
        r.titleNode = best.node;
        return best.text;
    }

    /** The node or one of its ancestors below the container is marked as a heading. */
    private boolean isHeading(UiNode n, UiNode container) {
        for (UiNode p = n; p != null && p != container; p = parentOf.get(p)) if (p.heading) return true;
        return false;
    }

    private boolean isInside(UiNode n, UiNode ancestor) {
        for (UiNode p = n; p != null; p = parentOf.get(p)) if (p == ancestor) return true;
        return false;
    }

    private static List<Row> readingOrder(List<Row> rows) {
        List<Row> out = new ArrayList<>(rows);
        out.sort(Comparator.<Row>comparingInt(r -> minTop(r)).thenComparingInt(r -> minLeft(r)));
        return out;
    }

    private static int minTop(Row r) {
        int m = Integer.MAX_VALUE;
        for (El e : r.els) m = Math.min(m, e.node.bounds[1]);
        return m;
    }

    private static int minLeft(Row r) {
        int m = Integer.MAX_VALUE;
        for (El e : r.els) m = Math.min(m, e.node.bounds[0]);
        return m;
    }

    private static final Comparator<El> BY_POSITION = Comparator.<El>comparingInt(e -> e.node.bounds[1])
            .thenComparingInt(e -> e.node.bounds[0]);
    private static final Comparator<El> BY_POSITION_X = Comparator.<El>comparingInt(e -> e.node.bounds[0])
            .thenComparingInt(e -> e.node.bounds[1]);

    // ------------------------------------------------------------------------------------- labels

    /** Normalized own text: text, else content description. Editable fields never use their value. */
    private static String ownText(UiNode n) {
        String t = n.editable ? null : norm(n.text);
        if (t != null && !t.isEmpty()) return t;
        String d = norm(n.contentDesc);
        return d == null ? "" : d;
    }

    private String label(El e) {
        UiNode n = e.node;
        String own;
        if (n.editable) {
            own = norm(n.contentDesc);
            if (own == null || own.isEmpty()) own = norm(n.hint);
            if ((own == null || own.isEmpty()) && n.showingHint && !n.isSensitive()) own = norm(n.text);
        } else {
            own = ownText(n);
        }
        if (own != null && !own.isEmpty()) return clip(own, LABEL_MAX);
        return clip(String.join(" · ", descendantTexts(n)), LABEL_MAX);
    }

    /** Leading view-id words that only name the widget type (iv_play, tv_title, ll_bar): dropped from hints. */
    private static final Set<String> WIDGET_WORDS = new HashSet<>(Arrays.asList("iv", "tv", "ic", "img", "ll", "rl",
            "fl", "cl", "lay", "layout", "view", "id"));
    /** View ids that say nothing about the element. */
    private static final Set<String> GENERIC_IDS = new HashSet<>(Arrays.asList("content", "container", "root",
            "main container", "item", "layout", "view", "frame", "parent"));

    /**
     * The view id resource name in words, for unlabeled elements: "pkg:id/search_btn" becomes "search btn",
     * "tv_meidaTrack" "meida track", "ll_bottom_controller_more" "bottom controller more". Null when there is no
     * id or it says nothing (content, container, ...). UNTRUSTED: the app chose it.
     */
    static String idWords(String viewId) {
        if (viewId == null || viewId.isEmpty()) return null;
        int slash = viewId.indexOf(":id/");
        String name = slash >= 0 ? viewId.substring(slash + 4) : viewId.substring(viewId.lastIndexOf('/') + 1);
        name = name.replaceAll("([a-z0-9])([A-Z])", "$1 $2").replaceAll("([A-Z]+)([A-Z][a-z])", "$1 $2");
        List<String> words = new ArrayList<>();
        for (String w : name.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) if (!w.isEmpty()) words.add(w);
        if (words.size() > 1 && WIDGET_WORDS.contains(words.get(0))) words.remove(0); // once: ivTvGuide is "tv guide"
        String out = String.join(" ", words);
        if (out.isEmpty() || out.matches("[0-9 ]+") || GENERIC_IDS.contains(out.replaceAll("( [0-9]+)+$", ""))) return null;
        return clip(out, 60);
    }

    /** Secondary text inside an element that has its own label (subtitle, badge, progress). */
    private String detail(El e) {
        String own = e.node.editable ? null : ownText(e.node);
        if (own == null || own.isEmpty()) return null;
        List<String> rest = new ArrayList<>();
        for (String s : descendantTexts(e.node)) if (!s.equals(own)) rest.add(s);
        return rest.isEmpty() ? null : clip(String.join(" · ", rest), DETAIL_MAX);
    }

    /** Texts below n, not descending into other elements, de-duplicated, in tree order. */
    private List<String> descendantTexts(UiNode n) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        collectTexts(n, n, out);
        return new ArrayList<>(out);
    }

    private void collectTexts(UiNode root, UiNode n, Set<String> out) {
        for (UiNode c : n.children) {
            if (!c.visible || elByNode.containsKey(c)) continue;
            String t = ownText(c);
            if (!t.isEmpty()) out.add(t);
            if (out.size() >= 8) return;
            collectTexts(root, c, out);
        }
    }

    // ------------------------------------------------------------------------------------- roles

    private String role(El e) {
        UiNode n = e.node;
        String cls = n.shortClass().toLowerCase(Locale.ROOT);
        if (e.ime) return "keyboard_key";
        if (n.editable) return "text_field";
        if (n.range || cls.contains("seekbar") || cls.contains("slider")) return "slider";
        if (n.checkable || cls.contains("switch") || cls.contains("checkbox") || cls.contains("radiobutton")
                || cls.contains("toggle")) return "toggle";
        if (cls.endsWith("tab") || cls.contains("tabview") || cls.contains("tabitem") || idHas(n, "tab") || idHas(parentOf.get(n), "tab")) return "tab";
        if (cls.contains("menuitem") || idHas(n, "menu_item")) return "menu_item";
        if (cls.contains("button")) return "button";
        Row r = e.container;
        if (r != null && r.node != null) {
            if ("vertical".equals(r.orientation)) return "list_item";
            return "card";
        }
        if (cls.contains("image")) return n.clickable || n.focusable ? "button" : "image";
        if (n.clickable) return "button";
        return "view";
    }

    private static boolean idHas(UiNode n, String part) {
        if (n == null || n.viewId == null) return false;
        String id = n.viewId;
        int slash = id.indexOf(":id/");
        String name = (slash >= 0 ? id.substring(slash + 4) : id).toLowerCase(Locale.ROOT);
        for (String token : name.split("_")) if (token.equals(part) || token.equals(part + "s")) return true;
        return name.contains(part) && part.contains("_");
    }

    // ------------------------------------------------------------------------------------- focus

    private El focusedElement() {
        El best = null;
        boolean bestInFocusedWindow = false;
        long bestArea = Long.MAX_VALUE;
        for (El e : els) {
            UiNode n = e.node;
            if (!n.focused || !(n.focusable || n.editable)) continue;
            boolean inFocused = e.win.w.focused;
            long area = (long) n.width() * n.height();
            boolean better = best == null || (inFocused && !bestInFocusedWindow)
                    || (inFocused == bestInFocusedWindow && area < bestArea);
            if (better) {
                best = e;
                bestInFocusedWindow = inFocused;
                bestArea = area;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------------------------- priority

    /**
     * Section 6.7: dialog elements (top-most window first), the focused element, text fields, the rest of the
     * focused row nearest first, other rows nearest to the focused row first, then elements in no row.
     */
    private List<El> priority(List<El> visible, El focus, List<Row> rowsInOrder) {
        List<El> out = new ArrayList<>();
        Set<El> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<El> allowed = Collections.newSetFromMap(new IdentityHashMap<>());
        allowed.addAll(visible);
        for (Win win : wins) {
            if (!"system_dialog".equals(win.type)) continue;
            for (El e : visible) if (e.win == win && seen.add(e)) out.add(e);
        }
        if (focus != null && allowed.contains(focus) && seen.add(focus)) out.add(focus);
        for (El e : visible) if ("text_field".equals(e.role) && seen.add(e)) out.add(e);
        if ("ime".equals(opt.region)) for (El e : visible) if (e.ime && seen.add(e)) out.add(e);
        List<Row> rows = new ArrayList<>(rowsInOrder);
        int focusRow = focus == null || focus.container == null ? -1 : rows.indexOf(focus.container);
        if (focusRow >= 0) {
            for (El e : nearestFirst(rows.get(focusRow).els, focus)) if (allowed.contains(e) && seen.add(e)) out.add(e);
            final int fr = focusRow;
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) if (i != fr) order.add(i);
            order.sort(Comparator.<Integer>comparingInt(i -> Math.abs(i - fr)).thenComparingInt(i -> i));
            for (int i : order) for (El e : rows.get(i).els) if (allowed.contains(e) && seen.add(e)) out.add(e);
        } else {
            for (Row r : rows) for (El e : r.els) if (allowed.contains(e) && seen.add(e)) out.add(e);
        }
        for (El e : visible) if (seen.add(e)) out.add(e);
        return out;
    }

    /** The row's elements ordered by distance (in row order) from the focused one. */
    private static List<El> nearestFirst(List<El> row, El focus) {
        final int at = row.indexOf(focus);
        if (at < 0) return new ArrayList<>(row);
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < row.size(); i++) idx.add(i);
        idx.sort(Comparator.<Integer>comparingInt(i -> Math.abs(i - at)).thenComparingInt(i -> i));
        List<El> out = new ArrayList<>();
        for (int i : idx) out.add(row.get(i));
        return out;
    }

    // ------------------------------------------------------------------------------------- json

    private Map<String, Object> elementJson(El e) {
        UiNode n = e.node;
        List<Object> states = new ArrayList<>();
        if (e.focused) states.add("focused");
        if (n.selected) states.add("selected");
        if (n.checkable) states.add(n.checked ? "checked" : "unchecked");
        if (!n.enabled) states.add("disabled");
        if (n.editable) states.add("editable");
        if (n.scrollable) states.add("scrollable");
        if (n.editable && n.isSensitive()) states.add("sensitive");
        if (n.bounds[0] < 0 || n.bounds[1] < 0 || n.bounds[2] > screen.width || n.bounds[3] > screen.height) {
            states.add("offscreen");
        }
        List<Object> actions = new ArrayList<>();
        if (n.has(UiNode.ACT_FOCUS)) actions.add("focus");
        if (n.has(UiNode.ACT_CLICK)) actions.add("click");
        if (n.has(UiNode.ACT_LONG_CLICK)) actions.add("long_click");
        if (n.has(UiNode.ACT_SET_TEXT)) actions.add("set_text");
        if (n.has(UiNode.ACT_SCROLL_FORWARD)) actions.add("scroll_forward");
        if (n.has(UiNode.ACT_SCROLL_BACKWARD)) actions.add("scroll_backward");
        Map<String, Object> m = Json.obj("ref", e.ref, "role", e.role, "label", e.label, "detail", e.detail,
                "window", e.win.w.id, "row", e.finalRow >= 0 ? (Object) e.finalRow : null,
                "bounds", Json.arr(n.bounds[0], n.bounds[1], n.bounds[2], n.bounds[3]),
                "states", states, "actions", actions);
        if (e.labelHint != null) m.put("label_hint", e.labelHint);
        if ("text_field".equals(e.role)) m.put("field", field(n));
        m.put("class_name", clip(n.shortClass(), 80));
        m.put("resource_id", resourceId(n));
        return m;
    }

    /** Section 6.4: a sensitive value is exactly the mask when non-empty, whatever reached us. */
    private static Map<String, Object> field(UiNode n) {
        boolean sensitive = n.isSensitive();
        String value = n.showingHint || n.text == null ? "" : n.text;
        if (sensitive) value = UiNode.mask(value);
        String hint = norm(n.hint);
        return Json.obj("value", clip(value, 500), "hint", hint == null || hint.isEmpty() ? null : clip(hint, LABEL_MAX),
                "sensitive", sensitive, "input_type", inputType(n));
    }

    private static String inputType(UiNode n) {
        int it = n.inputType;
        int cls = it & UiNode.TYPE_MASK_CLASS;
        int variation = it & UiNode.TYPE_MASK_VARIATION;
        if (n.isSensitive()) return cls == UiNode.TYPE_CLASS_NUMBER ? "pin" : "password";
        if (cls == UiNode.TYPE_CLASS_NUMBER) return "number";
        if (cls == UiNode.TYPE_CLASS_PHONE) return "phone";
        if (cls == UiNode.TYPE_CLASS_TEXT) {
            if (variation == UiNode.TYPE_TEXT_VARIATION_URI) return "uri";
            if (variation == UiNode.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                    || variation == UiNode.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS) return "email";
            if ((it & UiNode.TYPE_TEXT_FLAG_MULTI_LINE) != 0) return "multiline";
        }
        String cname = n.shortClass().toLowerCase(Locale.ROOT);
        if (cname.contains("search") || idHas(n, "search")) return "search";
        return "text";
    }

    private static String resourceId(UiNode n) {
        if (n.viewId == null || n.viewId.isEmpty()) return null;
        int slash = n.viewId.indexOf(":id/");
        return clip(slash >= 0 ? n.viewId.substring(slash + 4) : n.viewId, 120);
    }

    private int texts(List<Object> out, Set<El> kept, Map<Row, Integer> rowIndex, El focus) {
        Set<String> labels = new HashSet<>();
        for (El e : els) if (!e.label.isEmpty()) labels.add(e.label.toLowerCase(Locale.ROOT));
        Set<UiNode> titles = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Row r : allRows()) if (r.titleNode != null) titles.add(r.titleNode);
        List<Txt> list = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Txt t : txts) {
            if ("ime".equals(t.win.type) && !"ime".equals(opt.region)) continue;
            if ("dialog".equals(opt.region) && !"system_dialog".equals(t.win.type)) continue;
            if ("focus".equals(opt.region) && (focus == null || t.row == null || t.row != focus.container)) continue;
            if (titles.contains(t.node)) continue; // already the row's title
            String key = t.text.toLowerCase(Locale.ROOT);
            if (labels.contains(key) || !seen.add(key)) continue; // e.g. the focused card's title repeated
            list.add(t);
        }
        list.sort(Comparator.<Txt>comparingInt(t -> t.bounds[1]).thenComparingInt(t -> t.bounds[0]));
        int total = 0;
        int omitted = 0;
        for (Txt t : list) {
            String text = clip(t.text, TEXT_MAX_CHARS);
            int len = text.codePointCount(0, text.length());
            if (out.size() >= TEXTS_MAX || total + len > TEXTS_TOTAL_CHARS) {
                omitted++;
                continue;
            }
            total += len;
            Integer row = t.row == null ? null : rowIndex.get(t.row);
            out.add(Json.obj("text", text, "window", t.win.w.id, "row", row, "near", null));
        }
        return omitted;
    }

    // ------------------------------------------------------------------------------------- perception

    private Map<String, Object> perception(El focus) {
        int labeled = 0;
        int unlabeled = 0;
        int hinted = 0;
        El only = null;
        for (El e : els) {
            if (e.ime) continue;
            // An unlabeled element with a view-id hint can be told apart and acted on by ref: it counts as labeled.
            if (e.labelHint != null) hinted++;
            if (e.label.isEmpty() && e.labelHint == null) unlabeled++;
            else labeled++;
            only = e;
        }
        int total = labeled + unlabeled;
        long screenArea = (long) Math.max(1, screen.width) * Math.max(1, screen.height);
        boolean blindSurface = total == 1 && labeled == 0
                && (long) only.node.width() * only.node.height() * 10 >= screenArea * 9;
        String tree;
        if (total == 0 || blindSurface) tree = "none";
        else if (labeled * 10 >= total * 8 && focus != null) tree = "good";
        else if (labeled * 10 >= total * 3) tree = "partial";
        else tree = "opaque";
        return Json.obj("tree", tree, "capture", registry.capture(), "labeled_focusables", labeled,
                "unlabeled_focusables", unlabeled, "hint", hint(tree, focus, hinted));
    }

    /** Server-authored advice; never contains screen text. Only suggests tools this build can run. */
    private String hint(String tree, El focus, int hinted) {
        String h = hint(tree, focus);
        if (hinted == 0 || "opaque".equals(tree) || "none".equals(tree)) return h;
        String ids = hinted + " element" + (hinted == 1 ? " has" : "s have") + " no label, only a view-id hint (label_hint, "
                + "the app's internal name): a guess at what it is, so check with a screenshot before pressing.";
        return h == null ? ids : h + " " + ids;
    }

    private String hint(String tree, El focus) {
        if (opt.ownScreen != null) return OwnScreen.MESSAGE;
        String capture = registry.capture();
        String sight = opt.keys && "blocked".equals(capture)
                ? "screenshots are blocked here (a secure app), so navigate blind with tv_key"
                : opt.keys && "black".equals(capture)
                ? "screenshots come out black here (video), so navigate with tv_key and check again after a key press"
                : opt.screenshots && opt.keys
                ? "request a screenshot and navigate with tv_key"
                : opt.keys ? "navigate with tv_key" : opt.screenshots ? "request a screenshot"
                : "screenshots and tv_key are not available in this server build yet, so use tv_open_link deep links, tv_back and tv_home";
        switch (tree) {
            case "none":
                return "This screen exposes no usable elements (a video surface or a blind app): " + sight
                        + ". Say so if the task needs sight.";
            case "opaque":
                return "Tree is opaque: most elements are unlabeled and refs here are not meaningful targets; "
                        + sight + ".";
            case "partial":
                return focus == null ? "Some elements are unlabeled and nothing has focus." : "Some elements are unlabeled.";
            default:
                return null;
        }
    }

    // ------------------------------------------------------------------------------------- helpers

    private String labelOf(String pkg) {
        if (pkg.isEmpty()) return null;
        String l = opt.appLabel.apply(pkg);
        return l == null ? null : clip(norm(l), LABEL_MAX);
    }

    static String shortActivity(String pkg, String activity) {
        return activity.startsWith(pkg + ".") ? activity.substring(pkg.length()) : activity;
    }

    /** Collapses whitespace (newlines included) and trims; null stays null. */
    static String norm(String s) {
        if (s == null) return null;
        StringBuilder sb = new StringBuilder(s.length());
        boolean space = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                space = sb.length() > 0;
            } else {
                if (space) sb.append(' ');
                space = false;
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Cuts to at most max code points. */
    static String clip(String s, int max) {
        return InfoTool.clip(s, max);
    }
}
