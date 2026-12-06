package app.tvpilot.daemon.core;

/**
 * Visual settling for screens whose accessibility tree cannot show change: opaque apps (YouTube draws its
 * results with static placeholder views, so a loading spinner sends no events) and tree-less surfaces. Waits
 * until consecutive low-resolution luma signatures of the screen (see {@link ScreenCapture#signature()}) stop
 * changing: at least {@link #MATCHES} matches in a row, spanning at least the quiet window.
 */
public final class ScreenStill {
    /** One signature of the screen now, or null when the screen cannot be seen (no link, blocked, black). */
    public interface Source {
        int[] grab();
    }

    public static final String STILL = "still";
    /** Still changing at the deadline (an animation, live video, a slow load). */
    public static final String MOVING = "moving";
    /** The screen cannot be seen: settle on the tree alone. */
    public static final String BLIND = "blind";

    /** A cell whose mean luma (0-255) moves by more than this has changed. Static UI moves by 0. */
    static final int CELL_DELTA = 3;
    /** Consecutive equal signatures after the first one of a still run. */
    static final int MATCHES = 2;
    /** Pause between grabs (a grab itself takes about 0.3-0.7 s on the MiTV). */
    static final long GAP_MS = 50;

    private ScreenStill() {}

    /** True when no cell of the two signatures differs by more than {@link #CELL_DELTA}. */
    static boolean same(int[] a, int[] b) {
        if (a == null || b == null || a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) {
            if (Math.abs(a[i] - b[i]) > CELL_DELTA) return false;
        }
        return true;
    }

    /**
     * Grabs until the screen has been still for quietMs (and {@link #MATCHES} matches), or until deadline on
     * the device's uptime clock. Returns {@link #STILL}, {@link #MOVING} or {@link #BLIND}.
     */
    public static String await(Source source, Device clock, long quietMs, long deadline) throws InterruptedException {
        long anchorAt = clock.uptimeMs();
        int[] anchor = source.grab();
        if (anchor == null) return BLIND;
        int matches = 0;
        while (true) {
            long now = clock.uptimeMs();
            if (now >= deadline) return MOVING;
            clock.sleep(Math.min(GAP_MS, Math.max(1, deadline - now)));
            long at = clock.uptimeMs();
            int[] cur = source.grab();
            if (cur == null) return BLIND;
            if (same(anchor, cur)) {
                matches++;
                if (matches >= MATCHES && clock.uptimeMs() - anchorAt >= quietMs) return STILL;
            } else {
                // Compare against the first frame of the run, so slow drift (a fade) cannot pass as still.
                anchor = cur;
                anchorAt = at;
                matches = 0;
            }
        }
    }
}
