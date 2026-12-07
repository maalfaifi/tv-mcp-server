package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Diffs the snapshot taken just before an action with the settled one after it (protocol/README.md section 8,
 * {@code $defs/ChangeSummary}). Element counts are 0 when the epoch changed: refs were reset, so the client
 * gets the whole new snapshot instead.
 */
public final class ChangeSummary {
    static final int REFS_MAX = 20;
    static final int WINDOWS_MAX = 8;

    private ChangeSummary() {}

    /** action is server-authored and must never contain screen text or typed text. */
    public static Map<String, Object> diff(String action, Snapshot before, Snapshot after, long elapsedMs, boolean settled) {
        boolean epochChanged = before.epochId != after.epochId;
        List<Object> addedRefs = new ArrayList<>();
        List<Object> removedRefs = new ArrayList<>();
        int added = 0;
        int removed = 0;
        if (!epochChanged) {
            for (int r : after.refs) {
                if (before.refs.contains(r)) continue;
                added++;
                if (addedRefs.size() < REFS_MAX) addedRefs.add(r);
            }
            for (int r : before.refs) {
                if (after.refs.contains(r)) continue;
                removed++;
                if (removedRefs.size() < REFS_MAX) removedRefs.add(r);
            }
        }
        List<Object> opened = new ArrayList<>();
        for (Map.Entry<Integer, Map<String, Object>> w : after.windows.entrySet()) {
            if (!before.windows.containsKey(w.getKey()) && opened.size() < WINDOWS_MAX) opened.add(w.getValue());
        }
        List<Object> closed = new ArrayList<>();
        for (Integer id : before.windows.keySet()) {
            if (!after.windows.containsKey(id) && closed.size() < WINDOWS_MAX) closed.add(id);
        }
        String ime = before.imeVisible == after.imeVisible ? "unchanged" : after.imeVisible ? "shown" : "hidden";
        Map<String, Object> fb = before.focus;
        Map<String, Object> fa = after.focus;
        // Different node, or the same slot showing a different item (fixed-focus carousels): a new label is a
        // new element with a new ref, so comparing ref and label covers both.
        boolean focusChanged = epochChanged ? !(fb == null && fa == null)
                : !(fb == null ? fa == null : fa != null && Objects.equals(fb.get("ref"), fa.get("ref"))
                        && Objects.equals(fb.get("label"), fa.get("label")));
        return Json.obj(
                "action", InfoTool.clip(action, 200),
                "elapsed_ms", Math.max(0, elapsedMs),
                "settled", settled,
                "snapshot_id", after.id,
                "epoch_before", before.epochId,
                "epoch_after", after.epochId,
                "epoch_changed", epochChanged,
                "app_changed", !before.packageName.equals(after.packageName),
                "package_after", InfoTool.clip(after.packageName, 200),
                "focus_before", fb,
                "focus_after", fa,
                "focus_changed", focusChanged,
                "added", added,
                "removed", removed,
                "added_refs", addedRefs,
                "removed_refs", removedRefs,
                "windows_opened", opened,
                "windows_closed", closed,
                "ime", ime,
                "playback_changed", playbackChanged(before.playback, after.playback),
                "playback", after.playback);
    }

    /** A different session, state or item; the position moving on is not a change. */
    static boolean playbackChanged(Map<String, Object> a, Map<String, Object> b) {
        if (a == null || b == null) return a != b;
        for (String k : new String[] {"state", "package", "title", "subtitle"}) {
            if (!Objects.equals(a.get(k), b.get(k))) return true;
        }
        return false;
    }
}
