package app.androidtv.mcpserver.core;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Epochs and element refs (protocol/README.md section 6.1), shared by every client of this TV.
 *
 * <ul>
 * <li>Epoch = foreground package + activity (or, without a known activity, the app window's title). Epoch ids
 *     are monotonic for the server's lifetime and never reused, so an old id never names the current screen.</li>
 * <li>Refs start at 1 in each epoch and are never reused within it. The same element identity keeps its ref.
 *     Identity = window id + source node id + label; never bounds (fixed-focus carousels rebind one slot).</li>
 * </ul>
 *
 * Not thread-safe by itself: callers hold the registry's monitor around a whole snapshot build.
 */
public final class RefRegistry {
    /** Refs above this are never issued (Ref schema maximum); a busy epoch is forced to restart instead. */
    static final int MAX_REF = 99999;

    private long lastEpochId;
    private long epochId;
    private String epochPackage;
    private String epochKey;
    private boolean epochHasActivity;
    private boolean delivered;
    private String capture = "unknown";
    private int nextRef = 1;
    private final Map<String, Integer> refs = new HashMap<>();
    private final Map<Integer, String> identities = new HashMap<>();
    private Set<String> lastIdentities = Collections.emptySet();
    private long snapshotId;

    /** Result of {@link #enter}. */
    public static final class Entered {
        public final long id;
        public final boolean isNew;

        Entered(long id, boolean isNew) {
            this.id = id;
            this.isNew = isNew;
        }
    }

    /**
     * Moves to the epoch of this screen. activity is null when unknown, in which case title stands in. A screen
     * whose activity becomes known while the package stays the same keeps its epoch (the server just learned
     * the activity), so refs do not churn when the first window-state event arrives late.
     */
    public Entered enter(String pkg, String activity, String title) {
        String key = activity != null ? pkg + "/" + activity : pkg + "#" + (title == null ? "" : title);
        boolean same = epochId != 0 && key.equals(epochKey);
        if (!same && epochId != 0 && activity != null && !epochHasActivity && pkg.equals(epochPackage)) {
            same = true; // upgrade the key in place
        }
        if (!same || nextRef > MAX_REF) {
            epochId = ++lastEpochId;
            epochPackage = pkg;
            refs.clear();
            identities.clear();
            lastIdentities = Collections.emptySet();
            nextRef = 1;
            delivered = false;
            capture = "unknown";
        }
        epochKey = key;
        epochHasActivity = activity != null;
        return new Entered(epochId, !delivered);
    }

    /** The ref for this identity in the current epoch, issuing the next one if it is new. */
    public int ref(String identity) {
        Integer r = refs.get(identity);
        if (r != null) return r;
        int ref = nextRef++;
        refs.put(identity, ref);
        identities.put(ref, identity);
        return ref;
    }

    /** True if this ref was issued in the current epoch (target-stale vs target-not-found). */
    public boolean issued(int ref) {
        return identities.containsKey(ref);
    }

    /** Records the identities on screen now; returns true if more than half of the previous ones are gone. */
    public boolean present(Set<String> now) {
        Set<String> before = lastIdentities;
        lastIdentities = new HashSet<>(now);
        if (before.isEmpty()) return false;
        int gone = 0;
        for (String id : before) if (!now.contains(id)) gone++;
        return gone * 2 > before.size();
    }

    public void markDelivered() {
        delivered = true;
    }

    public long nextSnapshotId() {
        return ++snapshotId;
    }

    /** Current epoch id, or 0 before the first snapshot. */
    public long epochId() {
        return epochId;
    }

    /** Last screenshot result in this epoch: ok, blocked, black, unavailable or unknown. */
    public String capture() {
        return capture;
    }

    public void capture(String status) {
        capture = status;
    }
}
