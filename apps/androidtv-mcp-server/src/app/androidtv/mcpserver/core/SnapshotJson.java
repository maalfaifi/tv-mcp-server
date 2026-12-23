package app.androidtv.mcpserver.core;

import app.androidtv.mcpserver.core.ScreenTree.Element;
import app.androidtv.mcpserver.core.ScreenTree.Row;
import app.androidtv.mcpserver.core.ScreenTree.TextBlock;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The lists a snapshot sends for what the {@link ElementSelection} kept (rows, elements, texts, windows), each within
 * its cap, and what was cut from them.
 */
final class SnapshotJson {
    static final int TEXTS_MAX = 40;
    static final int TEXTS_TOTAL_CHARS = 4000;
    private static final int TEXT_MAX_CHARS = 300;
    private static final int WINDOWS_MAX = 16;
    private static final int ROWS_MAX = 50;
    private static final int ROW_REFS_MAX = 200;

    final List<Object> rows = new ArrayList<>();
    final List<Object> elements = new ArrayList<>();
    final List<Object> texts = new ArrayList<>();
    final List<Object> windows = new ArrayList<>();
    /** Every window by id, whatever the cap. */
    final Map<Integer, Map<String, Object>> windowsById = new LinkedHashMap<>();
    private final ElementSelection selection;
    private final Map<Row, Integer> rowIndex = new IdentityHashMap<>();
    private final List<Object> rowsTruncated = new ArrayList<>();
    private int textsOmitted;
    private int textChars;

    SnapshotJson(UiScreen screen, ScreenWindows screenWindows, ScreenTree tree, ScreenRows screenRows,
            ElementSelection selection) {
        this.selection = selection;
        for (Row r : screenRows.rows) addRow(r);
        for (Element e : selection.listed) {
            elements.add(ElementJson.of(e, indexOf(e.row), e == selection.focus, screen));
        }
        for (TextBlock t : textsToList(tree, screenRows)) addText(t);
        for (ScreenWindows.Win win : screenWindows.all) addWindow(win);
    }

    /** The row's index in {@link #rows}; null when it is not listed (row cap) or there is no row. */
    Integer indexOf(Row r) {
        return r == null ? null : rowIndex.get(r);
    }

    /** $defs/FocusRef, or null when nothing has focus. */
    Map<String, Object> focus() {
        Element focus = selection.focus;
        if (focus == null) return null;
        boolean listed = selection.lists(focus);
        return Json.obj("ref", listed ? (Object) focus.ref : null, "role", focus.role, "label", focus.label,
                "row", listed ? indexOf(focus.row) : null);
    }

    /** maxElements: the cap the call asked for, named in the advice. */
    Map<String, Object> truncation(int maxElements) {
        String note = null;
        if (selection.omitted > 0) {
            note = selection.omitted + " elements were cut. Move focus into the row you need and call tv_snapshot with "
                    + "region=\"focus\", or raise max_elements (now " + maxElements + ", max "
                    + InfoTool.MAX_ELEMENTS_MAX + ").";
        }
        if (textsOmitted > 0) note = (note == null ? "" : note + " ") + textsOmitted + " text blocks were cut.";
        if ("focus".equals(selection.region) && selection.focus == null) {
            note = "Nothing has focus, so region=\"focus\" is empty. Call tv_snapshot with region=\"all\".";
        }
        return Json.obj("elements_omitted", selection.omitted, "texts_omitted", textsOmitted,
                "rows_truncated", rowsTruncated, "note", note == null ? null : Text.clip(note, 300));
    }

    private void addRow(Row r) {
        List<Object> refs = new ArrayList<>();
        boolean cut = false;
        for (Element e : r.elements) {
            if (selection.lists(e)) refs.add(e.ref);
            else if (selection.inScope(e)) cut = true;
        }
        if (refs.isEmpty() || rows.size() >= ROWS_MAX) return;
        if (refs.size() > ROW_REFS_MAX) {
            refs = new ArrayList<>(refs.subList(0, ROW_REFS_MAX));
            cut = true;
        }
        int index = rows.size();
        rowIndex.put(r, index);
        if (cut) rowsTruncated.add(index);
        rows.add(Json.obj("index", index, "title", r.title, "orientation", r.orientation.wire, "refs", refs,
                "more_before", r.canScroll(UiNode.ACT_SCROLL_BACKWARD),
                "more_after", r.canScroll(UiNode.ACT_SCROLL_FORWARD)));
    }

    /** The region's texts by position, without repeats and without what a label or a row title already says. */
    private List<TextBlock> textsToList(ScreenTree tree, ScreenRows screenRows) {
        Set<String> said = new HashSet<>();
        for (Element e : tree.elements) said.add(e.label.toLowerCase(Locale.ROOT));
        Set<UiNode> titles = new HashSet<>();
        for (Row r : screenRows.rows) if (r.titleNode != null) titles.add(r.titleNode);
        List<TextBlock> out = new ArrayList<>();
        for (TextBlock t : tree.texts) {
            if (!inRegion(t) || titles.contains(t.node)) continue;
            if (said.add(t.text.toLowerCase(Locale.ROOT))) out.add(t); // e.g. not the focused card's title repeated
        }
        out.sort(Comparator.<TextBlock>comparingInt(t -> t.node.bounds[1]).thenComparingInt(t -> t.node.bounds[0]));
        return out;
    }

    private boolean inRegion(TextBlock t) {
        switch (selection.region) {
            case "ime":
                return true;
            case "dialog":
                return t.win.isDialog();
            case "focus":
                return !t.win.isIme() && selection.focus != null && t.row != null && t.row == selection.focus.row;
            default:
                return !t.win.isIme();
        }
    }

    private void addText(TextBlock t) {
        String text = Text.clip(t.text, TEXT_MAX_CHARS);
        int length = text.codePointCount(0, text.length());
        if (texts.size() >= TEXTS_MAX || textChars + length > TEXTS_TOTAL_CHARS) {
            textsOmitted++;
            return;
        }
        textChars += length;
        texts.add(Json.obj("text", text, "window", t.win.window.id, "row", indexOf(t.row), "near", null));
    }

    private void addWindow(ScreenWindows.Win win) {
        UiScreen.Window w = win.window;
        Map<String, Object> json = Json.obj("id", w.id, "type", win.type,
                "package", w.packageName == null ? null : Text.clip(w.packageName, 200),
                "title", win.title, "focused", w.focused, "layer", w.layer);
        if (windows.size() < WINDOWS_MAX) windows.add(json);
        windowsById.put(w.id, json);
    }
}
