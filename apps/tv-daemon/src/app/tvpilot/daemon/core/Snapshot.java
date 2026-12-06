package app.tvpilot.daemon.core;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One built snapshot: the contract's {@code $defs/Snapshot} as JSON ({@link #json}) plus the untruncated
 * facts that change summaries and tv_wait_for need.
 */
public final class Snapshot {
    /** $defs/Snapshot. */
    public final Map<String, Object> json;
    public final long id;
    public final long epochId;
    public final String packageName;
    public final String activity;
    /** $defs/FocusRef or null. */
    public final Map<String, Object> focus;
    /** Ref of every element on screen (IME keys excluded), before truncation, in reading order. */
    public final Set<Integer> refs;
    /** Label per ref, for diff renderings (UNTRUSTED). */
    public final Map<Integer, String> labels;
    /** Role per ref. */
    public final Map<Integer, String> roles;
    /** $defs/Window objects by id. */
    public final Map<Integer, Map<String, Object>> windows;
    public final boolean imeVisible;
    /** Every label and text on screen, lower-cased (UNTRUSTED), for tv_wait_for text conditions. */
    public final List<String> searchable;
    public final String tree;

    Snapshot(Map<String, Object> json, long id, long epochId, String packageName, String activity,
            Map<String, Object> focus, Set<Integer> refs, Map<Integer, String> labels, Map<Integer, String> roles,
            Map<Integer, Map<String, Object>> windows, boolean imeVisible, List<String> searchable, String tree) {
        this.json = json;
        this.id = id;
        this.epochId = epochId;
        this.packageName = packageName;
        this.activity = activity;
        this.focus = focus;
        this.refs = refs;
        this.labels = labels;
        this.roles = roles;
        this.windows = windows;
        this.imeVisible = imeVisible;
        this.searchable = searchable;
        this.tree = tree;
    }

    /** True if any label or text contains needle, case-insensitively. */
    public boolean containsText(String needle) {
        String n = needle.toLowerCase(java.util.Locale.ROOT);
        for (String s : searchable) if (s.contains(n)) return true;
        return false;
    }
}
