package app.androidtv.mcpserver.core;

import app.androidtv.mcpserver.core.ScreenTree.Element;
import app.androidtv.mcpserver.core.ScreenTree.Row;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Which elements a snapshot lists, most useful first: the call's region, the priority order and the element cap. */
final class ElementSelection {
    final String region;
    /** The focused element, listed or not; null when nothing has focus. */
    final Element focus;
    /** What is listed, in priority order. */
    final List<Element> listed;
    /** How many elements of the region the cap cut. */
    final int omitted;
    private final Set<Element> listedSet;

    ElementSelection(String region, int maxElements, ScreenWindows windows, ScreenRows rows, Element focus) {
        this.region = region;
        this.focus = focus;
        List<Element> chosen;
        int cap = maxElements;
        switch (region) {
            case "focus":
                chosen = focusedRow();
                cap = InfoTool.MAX_ELEMENTS_MAX;
                break;
            case "dialog":
                chosen = byPriority(windows, rows);
                chosen.removeIf(e -> !e.win.isDialog());
                break;
            default:
                chosen = byPriority(windows, rows);
        }
        listed = chosen.subList(0, Math.min(chosen.size(), cap));
        omitted = chosen.size() - listed.size();
        listedSet = new HashSet<>(listed);
    }

    boolean lists(Element e) {
        return listedSet.contains(e);
    }

    /** Keyboard keys count only when the call asks for them. */
    boolean inScope(Element e) {
        return !e.win.isIme() || "ime".equals(region);
    }

    private List<Element> focusedRow() {
        List<Element> out = new ArrayList<>();
        if (focus == null) return out;
        if (focus.row != null) return nearestFirst(focus.row.elements, focus);
        out.add(focus);
        return out;
    }

    /**
     * Section 6.7: dialog elements (top-most window first), the focused element, text fields, the rest of the
     * focused row nearest first, other rows nearest to the focused row first, then elements in no row.
     */
    private List<Element> byPriority(ScreenWindows windows, ScreenRows rows) {
        List<Element> candidates = new ArrayList<>();
        for (Element e : rows.reading) if (inScope(e)) candidates.add(e);

        Set<Element> out = new LinkedHashSet<>(); // an element keeps its first place
        for (ScreenWindows.Win win : windows.all) {
            if (win.isDialog()) for (Element e : candidates) if (e.win == win) out.add(e);
        }
        if (focus != null && inScope(focus)) out.add(focus);
        for (Element e : candidates) if ("text_field".equals(e.role)) out.add(e);
        for (Element e : candidates) if (e.win.isIme()) out.add(e);
        Row focusedRow = focus == null ? null : focus.row;
        for (Row r : nearestFirst(rows.rows, focusedRow)) {
            for (Element e : r == focusedRow ? nearestFirst(r.elements, focus) : r.elements) if (inScope(e)) out.add(e);
        }
        out.addAll(candidates);
        return new ArrayList<>(out);
    }

    /** The list ordered by distance (in list order) from one of its items; as it is when from is not in it. */
    private static <T> List<T> nearestFirst(List<T> list, T from) {
        int at = list.indexOf(from);
        if (at < 0) return new ArrayList<>(list);
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) order.add(i);
        order.sort(Comparator.<Integer>comparingInt(i -> Math.abs(i - at)).thenComparingInt(i -> i));
        List<T> out = new ArrayList<>();
        for (int i : order) out.add(list.get(i));
        return out;
    }
}
