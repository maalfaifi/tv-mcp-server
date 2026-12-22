package app.androidtv.mcpserver.core;

import app.androidtv.mcpserver.core.ScreenTree.Element;
import app.androidtv.mcpserver.core.ScreenTree.Row;
import app.androidtv.mcpserver.core.ScreenTree.TextBlock;

import java.util.Locale;

/**
 * Fills in what tools need beyond the JSON (navigation, the safety floor, change summaries, tv_wait_for): everything
 * on screen, untruncated, keyboard keys excluded.
 */
final class SnapshotFacts {
    private SnapshotFacts() {}

    static void fill(Snapshot snap, ScreenWindows windows, ScreenTree tree, ScreenRows rows, Element focus,
            SnapshotJson json) {
        for (Element e : rows.reading) if (!e.win.isIme()) addElement(snap, e);
        for (Row r : rows.rows) addRow(snap, r, json.indexOf(r));
        for (TextBlock t : tree.texts) addText(snap, t);
        snap.focusRef = focus == null || focus.win.isIme() ? 0 : focus.ref;
        snap.windowTitle = windows.foreground == null ? null : windows.foreground.title;
    }

    private static void addElement(Snapshot snap, Element e) {
        snap.refs.add(e.ref);
        snap.labels.put(e.ref, e.label);
        snap.roles.put(e.ref, e.role);
        snap.items.put(e.ref, item(e));
        if (!e.label.isEmpty()) snap.searchable.add(e.label.toLowerCase(Locale.ROOT));
        if (e.detail != null) snap.searchable.add(e.detail.toLowerCase(Locale.ROOT));
    }

    private static Snapshot.Item item(Element e) {
        UiNode n = e.node;
        UiScreen.Window w = e.win.window;
        Snapshot.Item it = new Snapshot.Item();
        it.ref = e.ref;
        it.role = e.role;
        it.label = e.label;
        it.labelHint = e.labelHint;
        it.detail = e.detail;
        it.bounds = n.bounds.clone();
        if (e.row != null) {
            it.rowKey = e.row.key;
            it.rowTitle = e.row.title;
            it.rowOrientation = e.row.orientation;
        }
        it.windowId = w.id;
        it.windowType = e.win.type;
        it.windowPackage = w.packageName;
        it.windowFocused = w.focused;
        it.windowTitle = e.win.title;
        it.nodeId = n.id;
        it.className = n.shortClass();
        it.focusable = n.focusable;
        it.clickable = n.clickable;
        it.checkable = n.checkable;
        it.control = isControl(n);
        it.enabled = n.enabled;
        it.editable = n.editable;
        if (n.editable) {
            it.sensitive = n.isSensitive();
            it.value = ElementJson.value(n);
            it.focused = n.focused;
        }
        it.hint = ElementJson.hint(n);
        it.actions = n.actions;
        return it;
    }

    /** The node or a visible descendant is a switch, checkbox or slider. */
    private static boolean isControl(UiNode n) {
        String cls = n.shortClass().toLowerCase(Locale.ROOT);
        if (n.checkable || n.range || cls.contains("switch") || cls.contains("checkbox") || cls.contains("seekbar")
                || cls.contains("slider") || cls.contains("toggle")) {
            return true;
        }
        for (UiNode c : n.children) if (c.visible && isControl(c)) return true;
        return false;
    }

    private static void addRow(Snapshot snap, Row r, Integer index) {
        Snapshot.RowInfo info = new Snapshot.RowInfo();
        info.key = r.key;
        info.orientation = r.orientation;
        info.title = r.title;
        info.index = index == null ? -1 : index;
        for (Element e : r.elements) if (!e.win.isIme()) info.refs.add(e.ref);
        if (!info.refs.isEmpty()) snap.rows.add(info);
    }

    private static void addText(Snapshot snap, TextBlock t) {
        snap.searchable.add(t.text.toLowerCase(Locale.ROOT)); // the keyboard's too
        if (t.win.isIme()) return;
        snap.texts.add(t.text);
        if (t.win.isDialog()) snap.dialogTexts.add(t.text);
    }
}
