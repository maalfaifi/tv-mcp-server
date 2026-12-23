package app.androidtv.mcpserver.core;

import app.androidtv.mcpserver.core.ScreenTree.Element;
import app.androidtv.mcpserver.core.ScreenTree.Row;
import app.androidtv.mcpserver.core.ScreenTree.TextBlock;
import app.androidtv.mcpserver.core.Snapshot.Orientation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Arranges a {@link ScreenTree}'s elements into rows (carousels, tab bars, menus): each container is one, and
 * elements in no container are grouped by y-band. Finds each row's direction and heading, and the reading order.
 */
final class ScreenRows {
    private static final Comparator<Element> TOP_FIRST = Comparator.<Element>comparingInt(e -> e.node.bounds[1])
            .thenComparingInt(e -> e.node.bounds[0]);
    private static final Comparator<Element> LEFT_FIRST = Comparator.<Element>comparingInt(e -> e.node.bounds[0])
            .thenComparingInt(e -> e.node.bounds[1]);

    /** Top to bottom, then left to right, by each row's first element. */
    final List<Row> rows;
    /** Every element: the rows' in row order, then those in no row by position. */
    final List<Element> reading = new ArrayList<>();
    private final ScreenTree tree;

    ScreenRows(ScreenTree tree) {
        this.tree = tree;
        rows = tree.containerRows();
        for (Row r : rows) arrange(r);
        rows.addAll(bands());
        rows.sort(Comparator.<Row>comparingInt(r -> minEdge(r, 1)).thenComparingInt(r -> minEdge(r, 0)));

        for (Row r : rows) reading.addAll(r.elements);
        List<Element> loose = new ArrayList<>();
        for (Element e : tree.elements) if (e.row == null) loose.add(e);
        loose.sort(TOP_FIRST);
        reading.addAll(loose);
    }

    /** Elements in no container are grouped by y-band; a band of two or more is a horizontal row. */
    private List<Row> bands() {
        Map<ScreenWindows.Win, List<Element>> byWin = new LinkedHashMap<>();
        for (Element e : tree.elements) {
            if (e.row == null) byWin.computeIfAbsent(e.win, k -> new ArrayList<>()).add(e);
        }
        List<Row> out = new ArrayList<>();
        for (Map.Entry<ScreenWindows.Win, List<Element>> entry : byWin.entrySet()) {
            int i = 0;
            for (List<Element> band : splitIntoBands(entry.getValue())) {
                if (band.size() < 2) continue;
                Row r = new Row(entry.getKey().window.id + "|band" + i++, null);
                r.orientation = Orientation.HORIZONTAL;
                r.elements.addAll(band);
                r.elements.sort(LEFT_FIRST);
                for (Element e : band) e.row = r;
                out.add(r);
            }
        }
        return out;
    }

    /** Each element joins the first band whose top-most element it shares a band with. */
    private static List<List<Element>> splitIntoBands(List<Element> elements) {
        elements.sort(TOP_FIRST);
        List<List<Element>> bands = new ArrayList<>();
        for (Element e : elements) {
            List<Element> home = null;
            for (List<Element> band : bands) {
                if (sameBand(band.get(0).node.bounds, e.node.bounds, 1)) {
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
        return bands;
    }

    /**
     * Two boxes share a band when each one's centre lies inside the other's extent: along y for axis 1 (side by
     * side), along x for axis 0 (stacked).
     */
    private static boolean sameBand(int[] a, int[] b, int axis) {
        int ca = (a[axis] + a[axis + 2]) / 2;
        int cb = (b[axis] + b[axis + 2]) / 2;
        return ca >= b[axis] && ca <= b[axis + 2] && cb >= a[axis] && cb <= a[axis + 2];
    }

    /** Direction, element order and heading of a container's row. */
    private void arrange(Row r) {
        r.orientation = orientation(r);
        r.elements.sort(r.orientation == Orientation.HORIZONTAL ? LEFT_FIRST : TOP_FIRST);
        String title = title(r);
        r.title = title == null ? null : Text.clip(title, Snapshot.LABEL_MAX);
    }

    private static Orientation orientation(Row r) {
        UiNode n = r.node;
        if (n.collectionRows == 1 && n.collectionCols > 1) return Orientation.HORIZONTAL;
        if (n.collectionCols == 1 && n.collectionRows > 1) return Orientation.VERTICAL;
        if (n.collectionRows > 1 && n.collectionCols > 1) return Orientation.GRID;
        if (r.elements.size() < 2) return n.width() >= n.height() ? Orientation.HORIZONTAL : Orientation.VERTICAL;
        boolean sameY = true;
        boolean sameX = true;
        int[] first = r.elements.get(0).node.bounds;
        for (Element e : r.elements) {
            if (!sameBand(first, e.node.bounds, 1)) sameY = false;
            if (!sameBand(first, e.node.bounds, 0)) sameX = false;
        }
        if (sameY) return Orientation.HORIZONTAL;
        if (sameX) return Orientation.VERTICAL;
        return Orientation.GRID;
    }

    /**
     * The row heading: the container's own description or pane title, else the closest text just above the
     * container among its parent's other descendants (Leanback's "channel_title" pattern).
     */
    private String title(Row r) {
        UiNode n = r.node;
        String own = n.paneTitle != null && !Text.norm(n.paneTitle).isEmpty() ? Text.norm(n.paneTitle)
                : n.contentDesc != null ? Text.norm(n.contentDesc) : "";
        if (!own.isEmpty()) return own;
        TextBlock heading = headingInside(r);
        if (heading == null) heading = textJustAbove(n);
        if (heading == null) return null;
        r.titleNode = heading.node;
        return heading.text;
    }

    /** A heading inside the list, above its first item (Settings' "General Settings"). */
    private TextBlock headingInside(Row r) {
        int firstTop = minEdge(r, 1);
        for (TextBlock t : tree.texts) {
            if (tree.isInside(t.node, r.node) && t.node.bounds[3] <= firstTop + 8
                    && isHeading(t.node, r.node)) return t;
        }
        return null;
    }

    private TextBlock textJustAbove(UiNode container) {
        UiNode parent = tree.parent(container);
        if (parent == null) return null;
        TextBlock best = null;
        int bestGap = Integer.MAX_VALUE;
        for (TextBlock t : tree.texts) {
            if (!tree.isInside(t.node, parent) || tree.isInside(t.node, container)) continue;
            int[] b = t.node.bounds;
            int gap = container.bounds[1] - b[3];
            boolean overlapsX = b[0] < container.bounds[2] && b[2] > container.bounds[0];
            if (gap < -40 || gap > 120 || !overlapsX) continue;
            if (Math.abs(gap) < bestGap) {
                bestGap = Math.abs(gap);
                best = t;
            }
        }
        return best;
    }

    /** The node or one of its ancestors below the container is marked as a heading. */
    private boolean isHeading(UiNode n, UiNode container) {
        for (UiNode p = n; p != null && p != container; p = tree.parent(p)) if (p.heading) return true;
        return false;
    }

    /** The smallest left (edge 0) or top (edge 1) of the row's elements. */
    private static int minEdge(Row r, int edge) {
        int m = Integer.MAX_VALUE;
        for (Element e : r.elements) m = Math.min(m, e.node.bounds[edge]);
        return m;
    }
}
