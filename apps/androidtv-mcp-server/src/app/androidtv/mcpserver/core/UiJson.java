package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JSON form of {@link UiScreen}: the debug node dump written on the TV and the test fixtures read on the Mac.
 * Defaults (false, null, -1) are omitted to keep dumps small. Not part of the wire contract.
 */
public final class UiJson {
    public static final int FORMAT = 1;

    private UiJson() {}

    public static Map<String, Object> write(UiScreen s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("format", FORMAT);
        m.put("width", s.width);
        m.put("height", s.height);
        m.put("taken_at_ms", s.takenAtMs);
        m.put("event_package", s.eventPackage);
        m.put("event_activity", s.eventActivity);
        m.put("ime_package", s.imePackage);
        List<Object> windows = new ArrayList<>();
        for (UiScreen.Window w : s.windows) {
            Map<String, Object> wm = new LinkedHashMap<>();
            wm.put("id", w.id);
            wm.put("type", w.type);
            wm.put("layer", w.layer);
            wm.put("title", w.title);
            wm.put("focused", w.focused);
            wm.put("active", w.active);
            wm.put("bounds", bounds(w.bounds));
            wm.put("package", w.packageName);
            UiNode.markSplitPins(w.root); // dumps never carry a split PIN's digits either
            wm.put("root", w.root == null ? null : node(w.root));
            windows.add(wm);
        }
        m.put("windows", windows);
        return m;
    }

    private static List<Object> bounds(int[] b) {
        return Json.arr(b[0], b[1], b[2], b[3]);
    }

    private static Map<String, Object> node(UiNode n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", n.id);
        m.put("class", n.className);
        if (n.packageName != null) m.put("package", n.packageName);
        if (n.viewId != null) m.put("view_id", n.viewId);
        if (n.text != null) m.put("text", n.text);
        if (n.contentDesc != null) m.put("desc", n.contentDesc);
        if (n.hint != null) m.put("hint", n.hint);
        if (n.paneTitle != null) m.put("pane_title", n.paneTitle);
        m.put("bounds", bounds(n.bounds));
        List<Object> flags = new ArrayList<>();
        if (n.focusable) flags.add("focusable");
        if (n.focused) flags.add("focused");
        if (n.accessibilityFocused) flags.add("a11y_focused");
        if (n.clickable) flags.add("clickable");
        if (n.longClickable) flags.add("long_clickable");
        if (n.checkable) flags.add("checkable");
        if (n.checked) flags.add("checked");
        if (n.selected) flags.add("selected");
        if (!n.enabled) flags.add("disabled");
        if (n.editable) flags.add("editable");
        if (n.password) flags.add("password");
        if (n.scrollable) flags.add("scrollable");
        if (!n.visible) flags.add("invisible");
        if (n.heading) flags.add("heading");
        if (n.showingHint) flags.add("showing_hint");
        if (n.collectionItem) flags.add("collection_item");
        if (n.range) flags.add("range");
        if (!flags.isEmpty()) m.put("flags", flags);
        if (n.inputType != 0) m.put("input_type", n.inputType);
        if (n.maxLength >= 0) m.put("max_length", n.maxLength);
        if (n.actions != 0) m.put("actions", n.actions);
        if (n.isCollection()) m.put("collection", Json.arr(n.collectionRows, n.collectionCols));
        if (!n.children.isEmpty()) {
            List<Object> kids = new ArrayList<>();
            for (UiNode c : n.children) kids.add(node(c));
            m.put("children", kids);
        }
        return m;
    }

    // ------------------------------------------------------------------------------------------ reading

    @SuppressWarnings("unchecked")
    public static UiScreen read(Object json) {
        Map<String, Object> m = (Map<String, Object>) json;
        UiScreen s = new UiScreen();
        s.width = num(m.get("width"), 1920);
        s.height = num(m.get("height"), 1080);
        s.takenAtMs = ((Number) or(m.get("taken_at_ms"), 0)).longValue();
        s.eventPackage = (String) m.get("event_package");
        s.eventActivity = (String) m.get("event_activity");
        s.imePackage = (String) m.get("ime_package");
        for (Object o : (List<Object>) m.get("windows")) {
            Map<String, Object> wm = (Map<String, Object>) o;
            UiScreen.Window w = new UiScreen.Window();
            w.id = num(wm.get("id"), 0);
            w.type = (String) or(wm.get("type"), "app");
            w.layer = num(wm.get("layer"), 0);
            w.title = (String) wm.get("title");
            w.focused = Boolean.TRUE.equals(wm.get("focused"));
            w.active = Boolean.TRUE.equals(wm.get("active"));
            w.bounds = readBounds(wm.get("bounds"));
            w.packageName = (String) wm.get("package");
            w.root = wm.get("root") == null ? null : readNode((Map<String, Object>) wm.get("root"));
            UiNode.markSplitPins(w.root);
            s.windows.add(w);
        }
        return s;
    }

    @SuppressWarnings("unchecked")
    private static UiNode readNode(Map<String, Object> m) {
        UiNode n = new UiNode();
        n.id = String.valueOf(or(m.get("id"), ""));
        n.className = (String) or(m.get("class"), "");
        n.packageName = (String) m.get("package");
        n.viewId = (String) m.get("view_id");
        n.text = (String) m.get("text");
        n.contentDesc = (String) m.get("desc");
        n.hint = (String) m.get("hint");
        n.paneTitle = (String) m.get("pane_title");
        n.bounds = readBounds(m.get("bounds"));
        List<Object> flags = (List<Object>) or(m.get("flags"), new ArrayList<>());
        n.focusable = flags.contains("focusable");
        n.focused = flags.contains("focused");
        n.accessibilityFocused = flags.contains("a11y_focused");
        n.clickable = flags.contains("clickable");
        n.longClickable = flags.contains("long_clickable");
        n.checkable = flags.contains("checkable");
        n.checked = flags.contains("checked");
        n.selected = flags.contains("selected");
        n.enabled = !flags.contains("disabled");
        n.editable = flags.contains("editable");
        n.password = flags.contains("password");
        n.scrollable = flags.contains("scrollable");
        n.visible = !flags.contains("invisible");
        n.heading = flags.contains("heading");
        n.showingHint = flags.contains("showing_hint");
        n.collectionItem = flags.contains("collection_item");
        n.range = flags.contains("range");
        n.inputType = num(m.get("input_type"), 0);
        n.maxLength = num(m.get("max_length"), -1);
        n.actions = num(m.get("actions"), 0);
        if (m.get("collection") != null) {
            List<Object> c = (List<Object>) m.get("collection");
            n.collectionRows = num(c.get(0), -1);
            n.collectionCols = num(c.get(1), -1);
        }
        if (m.get("children") != null) {
            for (Object c : (List<Object>) m.get("children")) n.children.add(readNode((Map<String, Object>) c));
        }
        if (n.isSensitive()) n.text = UiNode.mask(n.text); // fixtures and dumps can never carry a secret
        return n;
    }

    @SuppressWarnings("unchecked")
    private static int[] readBounds(Object o) {
        int[] b = new int[4];
        if (o instanceof List) {
            List<Object> l = (List<Object>) o;
            for (int i = 0; i < 4 && i < l.size(); i++) b[i] = num(l.get(i), 0);
        }
        return b;
    }

    private static int num(Object o, int dflt) {
        return o instanceof Number ? ((Number) o).intValue() : dflt;
    }

    private static Object or(Object o, Object dflt) {
        return o == null ? dflt : o;
    }
}
