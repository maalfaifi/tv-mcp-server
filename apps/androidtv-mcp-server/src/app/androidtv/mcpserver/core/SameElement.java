package app.androidtv.mcpserver.core;

import java.util.Arrays;
import java.util.List;

/**
 * Finds an element again after focus was asked for on it, only if it certainly is the same one: what is pressed
 * must be what the safety floor checked. Moving focus can change an element's label (a card shows more text) or
 * scroll its row, which gives its node to another element, so neither node nor label is enough alone.
 */
final class SameElement {
    private SameElement() {}

    /** t of the screen before, on the screen now; null when that is not certain. */
    static Snapshot.Item find(Snapshot before, Snapshot now, Snapshot.Item t) {
        if (now.epochId != before.epochId) return null;
        Snapshot.Item focused = now.focused();
        Snapshot.Item unchanged = now.items.get(t.ref); // same window, node and label
        if (unchanged != null && t.label.isEmpty()) {
            // Without a label this is only the same node, which scrolling may have given to another element.
            return unchanged == focused || focusStayed(before, now, t) ? unchanged : null;
        }
        if (unchanged != null) {
            // Focus on its look-alike: the row may have scrolled t there and another twin into its place.
            return focused != null && focused.ref != t.ref && twins(focused, t) ? null : unchanged;
        }
        if (focused == null || focused.windowId != t.windowId) return null;
        if (focused.nodeId.equals(t.nodeId)) return sameText(t.label, focused.label) ? focused : null;
        boolean scrolled = twins(focused, t) && count(before, t) == 1 && count(now, t) == 1;
        return scrolled ? focused : null;
    }

    /**
     * Focus is where it was, so nothing scrolled. An unlabeled focus in t's row does not tell: a row that scrolls
     * under a fixed focus keeps focusing the same node.
     */
    private static boolean focusStayed(Snapshot before, Snapshot now, Snapshot.Item t) {
        Snapshot.Item focused = now.focused();
        return before.focusRef == now.focusRef
                && (focused == null || !focused.label.isEmpty() || !sameRow(focused, t));
    }

    /**
     * The focused node's label after is the one before plus or minus some of its texts ({@link ElementNamer} joins
     * them). An icon may show its name with focus; a label that went blank could be anything.
     */
    private static boolean sameText(String before, String after) {
        if (before.isEmpty()) return true;
        List<String> old = Arrays.asList(before.split(ElementNamer.JOIN));
        List<String> now = Arrays.asList(after.split(ElementNamer.JOIN));
        return old.containsAll(now) || now.containsAll(old);
    }

    /** Same label, window and row. Unlabeled elements have no twins: nothing says they are alike. */
    private static boolean twins(Snapshot.Item a, Snapshot.Item b) {
        return !a.label.isEmpty() && a.label.equals(b.label) && sameRow(a, b);
    }

    private static boolean sameRow(Snapshot.Item a, Snapshot.Item b) {
        return a.windowId == b.windowId && (a.rowKey == null ? b.rowKey == null : a.rowKey.equals(b.rowKey));
    }

    private static int count(Snapshot s, Snapshot.Item t) {
        int n = 0;
        for (Snapshot.Item it : s.items.values()) if (twins(it, t)) n++;
        return n;
    }
}
