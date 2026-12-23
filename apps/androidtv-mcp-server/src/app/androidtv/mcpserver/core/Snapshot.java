package app.androidtv.mcpserver.core;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One built snapshot: the contract's {@code $defs/Snapshot} as JSON ({@link #json}) plus the untruncated
 * facts that change summaries and tv_wait_for need.
 */
public final class Snapshot {
    /** How well the accessibility tree describes the screen ({@link Perception}). */
    public enum Tree {
        GOOD("good"), PARTIAL("partial"), OPAQUE("opaque"), NONE("none");

        /** In the contract. */
        public final String wire;

        Tree(String wire) {
            this.wire = wire;
        }

        /** Its elements can be told apart; else refs are not meaningful targets and the screen has to be seen. */
        boolean readable() {
            return this != OPAQUE && this != NONE;
        }
    }

    /** How a row's elements are laid out. */
    public enum Orientation {
        HORIZONTAL("horizontal"), VERTICAL("vertical"), GRID("grid");

        /** In the contract. */
        public final String wire;

        Orientation(String wire) {
            this.wire = wire;
        }
    }

    /** Longest label, title or field hint, in code points. */
    static final int LABEL_MAX = 120;

    /** $defs/Snapshot. */
    public final Map<String, Object> json;
    public final long id;
    public final long epochId;
    public final String packageName;
    public final String activity;
    /** $defs/FocusRef or null. */
    public final Map<String, Object> focus;
    /** Ref of every element on screen (IME keys excluded), before truncation, in reading order. */
    public final Set<Integer> refs = new java.util.LinkedHashSet<>();
    /** Label per ref, for diff renderings (UNTRUSTED). */
    public final Map<Integer, String> labels = new java.util.HashMap<>();
    /** Role per ref. */
    public final Map<Integer, String> roles = new java.util.HashMap<>();
    /** $defs/Window objects by id. */
    public final Map<Integer, Map<String, Object>> windows;
    public final boolean imeVisible;
    /** Every label and text on screen, lower-cased (UNTRUSTED), for tv_wait_for text conditions. */
    public final List<String> searchable = new java.util.ArrayList<>();
    public final Tree tree;
    /** Every element on screen (IME keys excluded) by ref, untruncated: what navigation and the floor need. */
    public final Map<Integer, Item> items = new java.util.LinkedHashMap<>();
    /** Rows in reading order, untruncated, IME keys excluded. */
    public final List<RowInfo> rows = new java.util.ArrayList<>();
    /** Ref of the focused element (even if truncated from the JSON), or 0 when nothing has focus. */
    public int focusRef;
    /** Texts of system dialog windows (UNTRUSTED). */
    public final List<String> dialogTexts = new java.util.ArrayList<>();
    /** Every non-element text on screen, not lower-cased (UNTRUSTED). */
    public final List<String> texts = new java.util.ArrayList<>();
    /** Title of the foreground app window, or null (UNTRUSTED). */
    public String windowTitle;
    /** What plays, or null. */
    public Playback playback;

    /** Sets playback here and in the JSON. */
    void setPlayback(Playback p) {
        playback = p;
        json.put("playback", Playback.json(p));
    }

    /** One element's facts, before truncation. Screen-derived strings are UNTRUSTED. */
    public static final class Item {
        public int ref;
        public String role;
        public String label;
        /** For unlabeled elements: the view id in words, or null (UNTRUSTED). */
        public String labelHint;
        public String detail;
        public int[] bounds;
        /** Row key (unique within the snapshot), or null when the element is in no row. */
        public String rowKey;
        public String rowTitle;
        public Orientation rowOrientation;
        public int windowId;
        /** Contract window type: app, ime, system_dialog, system, overlay. */
        public String windowType;
        public String windowPackage;
        public String windowTitle;
        /** The element's window has input focus (keys go to it). */
        public boolean windowFocused;
        /** Device-side source node id, for accessibility actions. */
        public String nodeId;
        public String className;
        public boolean focusable;
        public boolean clickable;
        public boolean checkable;
        /**
         * The element is, or contains, a switch, checkbox or slider (Settings rows: pressing the row flips the
         * Switch drawn inside it, which is a separate non-focusable element).
         */
        public boolean control;
        public boolean enabled;
        public boolean editable;
        public boolean sensitive;
        /** Text field value (UNTRUSTED; the mask for sensitive fields), or null for other elements. */
        public String value;
        /** Text field has input focus. */
        public boolean focused;
        public String hint;
        /** UiNode.ACT_* bits. */
        public int actions;

        public boolean has(int action) {
            return (actions & action) != 0;
        }

        public int centerX() {
            return (bounds[0] + bounds[2]) / 2;
        }

        public int centerY() {
            return (bounds[1] + bounds[3]) / 2;
        }

        /** $defs/FocusRef for this element; row is the given JSON row index or null. */
        public Map<String, Object> focusRef(Integer row) {
            return Json.obj("ref", ref, "role", role, "label", label, "row", row);
        }
    }

    /** One row: its key, orientation, title and element refs in row order. */
    public static final class RowInfo {
        public String key;
        public Orientation orientation;
        public String title;
        public final List<Integer> refs = new java.util.ArrayList<>();
        /** JSON index in Snapshot.rows, or -1 when the row was cut. */
        public int index = -1;
    }

    /** The row's JSON index of an element, or null. */
    public Integer rowIndexOf(Item it) {
        if (it == null || it.rowKey == null) return null;
        for (RowInfo r : rows) if (r.key.equals(it.rowKey)) return r.index >= 0 ? r.index : null;
        return null;
    }

    public Item focused() {
        return focusRef == 0 ? null : items.get(focusRef);
    }

    /** The rest is filled in by {@link SnapshotFacts}. */
    Snapshot(Map<String, Object> json, long id, long epochId, String packageName, String activity,
            Map<String, Object> focus, Map<Integer, Map<String, Object>> windows, boolean imeVisible, Tree tree) {
        this.json = json;
        this.id = id;
        this.epochId = epochId;
        this.packageName = packageName;
        this.activity = activity;
        this.focus = focus;
        this.windows = windows;
        this.imeVisible = imeVisible;
        this.tree = tree;
    }

    /** True if any label or text contains needle, case-insensitively. */
    public boolean containsText(String needle) {
        String n = needle.toLowerCase(java.util.Locale.ROOT);
        for (String s : searchable) if (s.contains(n)) return true;
        return false;
    }
}
