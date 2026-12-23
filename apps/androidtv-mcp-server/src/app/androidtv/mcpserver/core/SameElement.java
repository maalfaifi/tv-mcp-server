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
        if (unchanged != null) {
            // Focus on its look-alike: the row may have scrolled t there and another twin into its place.
            return focused != null && focused.ref != t.ref && twins(focused, t) ? null : unchanged;
        }
        if (focused == null || focused.windowId != t.windowId) return null;
        if (focused.nodeId.equals(t.nodeId)) return sameText(focused.label, t.label) ? focused : null;
        boolean scrolled = twins(focused, t) && count(before, t) == 1 && count(now, t) == 1;
        return scrolled ? focused : null;
    }

    /** One label is the other plus or minus some of its texts ({@link ElementNamer} joins them); unlabeled fits all. */
    private static boolean sameText(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return true;
        List<String> as = Arrays.asList(a.split(ElementNamer.JOIN));
        List<String> bs = Arrays.asList(b.split(ElementNamer.JOIN));
        return as.containsAll(bs) || bs.containsAll(as);
    }

    /** Same label, window and row. Unlabeled elements have no twins: nothing says they are alike. */
    private static boolean twins(Snapshot.Item a, Snapshot.Item b) {
        return !a.label.isEmpty() && a.label.equals(b.label) && a.windowId == b.windowId
                && (a.rowKey == null ? b.rowKey == null : a.rowKey.equals(b.rowKey));
    }

    private static int count(Snapshot s, Snapshot.Item t) {
        int n = 0;
        for (Snapshot.Item it : s.items.values()) if (twins(it, t)) n++;
        return n;
    }
}
