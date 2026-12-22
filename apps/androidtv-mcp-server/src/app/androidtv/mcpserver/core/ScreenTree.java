package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the windows' node trees hold: the elements an agent can act on, the containers (lists, scrolling groups)
 * around them and the texts outside them. {@link ScreenRows} arranges it, {@link ElementNamer} names it.
 */
final class ScreenTree {
    /** Something that can be focused, pressed, checked or typed in. */
    static final class Element {
        final UiNode node;
        final ScreenWindows.Win win;
        /** The nearest container above, or the y-band {@link ScreenRows} found; null when in no row. */
        Row row;

        // Set by ElementNamer.
        String role;
        String label;
        /** For unlabeled elements: the view id in words (UNTRUSTED), or null. */
        String labelHint;
        String detail;

        /** Set by {@link SnapshotBuilder}. */
        int ref;

        private Element(UiNode node, ScreenWindows.Win win, Row row) {
            this.node = node;
            this.win = win;
            this.row = row;
        }

        /** What keeps its ref between snapshots ({@link RefRegistry}). */
        String identity() {
            return win.window.id + "|" + node.id + "|" + label;
        }
    }

    /** Elements that belong together: a container's, or a y-band of elements in no container. */
    static final class Row {
        /** Unique within the snapshot. */
        final String key;
        /** The container, or null for a y-band. */
        final UiNode node;
        final List<Element> elements = new ArrayList<>();

        // Set by ScreenRows.
        String orientation;
        /** Clipped, or null (UNTRUSTED). */
        String title;
        /** The node whose text is the title, or null. */
        UiNode titleNode;

        Row(String key, UiNode node) {
            this.key = key;
            this.node = node;
        }

        boolean canScroll(int action) {
            return node != null && node.has(action);
        }
    }

    /** A text outside every element. */
    static final class TextBlock {
        final String text;
        final UiNode node;
        final ScreenWindows.Win win;
        /** The container around it, or null. */
        final Row row;

        private TextBlock(String text, UiNode node, ScreenWindows.Win win, Row row) {
            this.text = text;
            this.node = node;
            this.win = win;
            this.row = row;
        }
    }

    /** In tree order, top-most window first. */
    final List<Element> elements = new ArrayList<>();
    /** In tree order, top-most window first. */
    final List<TextBlock> texts = new ArrayList<>();
    private final UiScreen screen;
    /** By identity, so rows at the same position come in no fixed order (see {@link ScreenRows}). */
    private final Map<UiNode, Row> containers = new IdentityHashMap<>();
    private final Map<UiNode, Element> elementByNode = new IdentityHashMap<>();
    private final Map<UiNode, Boolean> hasCandidateBelow = new IdentityHashMap<>();
    private final Map<UiNode, UiNode> parentOf = new IdentityHashMap<>();

    ScreenTree(UiScreen screen, ScreenWindows windows) {
        this.screen = screen;
        for (ScreenWindows.Win win : windows.all) {
            if (win.window.root == null) continue;
            markCandidates(win.window.root, null);
            walk(win.window.root, win, null, false);
        }
    }

    /** The containers that hold elements. */
    List<Row> containerRows() {
        List<Row> out = new ArrayList<>();
        for (Row r : containers.values()) if (!r.elements.isEmpty()) out.add(r);
        return out;
    }

    boolean isElement(UiNode n) {
        return elementByNode.containsKey(n);
    }

    UiNode parent(UiNode n) {
        return parentOf.get(n);
    }

    /** True for the ancestor itself too. */
    boolean isInside(UiNode n, UiNode ancestor) {
        for (UiNode p = n; p != null; p = parentOf.get(p)) if (p == ancestor) return true;
        return false;
    }

    /** The innermost focused element, preferring the focused window; null when nothing has focus. */
    Element focused() {
        Element best = null;
        boolean bestInFocusedWindow = false;
        long bestArea = Long.MAX_VALUE;
        for (Element e : elements) {
            UiNode n = e.node;
            if (!n.focused || !(n.focusable || n.editable)) continue;
            boolean inFocused = e.win.window.focused;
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

    /** Normalized own text: text, else content description. Editable fields never use their value. */
    static String ownText(UiNode n) {
        String t = n.editable ? null : Text.norm(n.text);
        if (t != null && !t.isEmpty()) return t;
        String d = Text.norm(n.contentDesc);
        return d == null ? "" : d;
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

    private void walk(UiNode n, ScreenWindows.Win win, Row container, boolean insideElement) {
        if (!n.visible) return; // invisible subtrees are off screen or hidden
        Row containerBelow = container;
        boolean insideBelow = insideElement;
        if (usable(n)) {
            // A scrolling list or collection with items inside is a row container, not an element.
            if (containerish(n) && hasCandidateBelow.get(n)) {
                containerBelow = new Row(win.window.id + "|" + n.id, n);
                containers.put(n, containerBelow);
            } else if (interactive(n)) {
                addElement(new Element(n, win, container));
                insideBelow = true;
            }
            if (!insideBelow && !n.editable) {
                String text = ownText(n);
                if (!text.isEmpty()) texts.add(new TextBlock(text, n, win, container));
            }
        }
        for (UiNode c : n.children) walk(c, win, containerBelow, insideBelow);
    }

    private void addElement(Element e) {
        elements.add(e);
        elementByNode.put(e.node, e);
        if (e.row != null) e.row.elements.add(e);
    }

    /** Visible, and at least partly on the screen. */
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
}
