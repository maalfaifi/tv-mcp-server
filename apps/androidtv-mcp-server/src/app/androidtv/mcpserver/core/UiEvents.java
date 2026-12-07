package app.androidtv.mcpserver.core;

/**
 * What accessibility events tell the server between snapshots: when the screen last changed (for settling)
 * and which activity came to the front (for epochs, without any key injection or shell). Fed by the Android
 * service on its event thread, read by tool threads.
 */
public final class UiEvents {
    private volatile long lastChangeAtMs;
    private volatile long changes;
    private volatile String foregroundPackage;
    private volatile String foregroundActivity;

    /** A UI change event (content, windows, focus, scroll) at monotonic time nowMs. */
    public void changed(long nowMs) {
        lastChangeAtMs = nowMs;
        changes++;
    }

    /** A window-state event whose class is an Activity of pkg. */
    public synchronized void activity(String pkg, String activityClass, long nowMs) {
        foregroundPackage = pkg;
        foregroundActivity = activityClass;
        changed(nowMs);
    }

    public long lastChangeAtMs() {
        return lastChangeAtMs;
    }

    public long changes() {
        return changes;
    }

    /** {package, activity class}, or null if no activity event has been seen yet. */
    public synchronized String[] foreground() {
        return foregroundPackage == null ? null : new String[] {foregroundPackage, foregroundActivity};
    }
}
