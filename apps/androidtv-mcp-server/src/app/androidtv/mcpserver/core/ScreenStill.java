package app.androidtv.mcpserver.core;

import java.util.function.BooleanSupplier;

/**
 * Visual settling for screens whose accessibility tree cannot show change: opaque apps (YouTube draws its
 * results with static placeholder views, so a loading spinner sends no events) and tree-less surfaces. Compares
 * consecutive low-resolution luma signatures of the screen (see {@link ScreenCapture#signature()}) against the
 * first one of the current run. The screen counts as settled when either
 * <ul>
 * <li>it is still: {@link #MATCHES} match(es) in a row spanning at least the quiet window, which is longer the less
 * there is to see ({@link #quietFor}), or</li>
 * <li>the screen has content and only a small region keeps moving (at most {@link #MAX_ANIMATED_PERCENT}% of
 * the cells, all through the run) for {@link #STEADY_MS}: a looping animation on a loaded page, such as the
 * preview of a live stream on the focused YouTube card.</li>
 * </ul>
 * Anything larger (a page being drawn, a fade, a video) starts a new run. Measured on the MiTV (YouTube): a
 * spinner or splash page has at most 4% content cells, a results page 22-84%, the launcher 37%.
 */
public final class ScreenStill {
    /** One signature of the screen now, or null when the screen cannot be seen (no screenshots, secure window). */
    public interface Source {
        int[] grab();
    }

    public static final String STILL = "still";
    /** Settled with a small looping animation left. */
    public static final String ANIMATED = "animated";
    /** Still changing at the deadline (a video, a slow load). */
    public static final String MOVING = "moving";
    /** The screen cannot be seen: settle on the tree alone. */
    public static final String BLIND = "blind";

    /** A cell whose mean luma (0-255) moves by more than this has changed. Static UI moves by 0. */
    static final int CELL_DELTA = 3;
    /**
     * Equal signatures after the first one of a still run. One is enough: it also has to span the quiet window, and
     * the sparse screens a spinner turns on need {@link #SPARSE_QUIET_MS}.
     */
    static final int MATCHES = 1;
    /** Frames of a run before it can count as a settled loop. */
    static final int MIN_LOOP_FRAMES = 3;
    /** Largest share of the screen a looping animation may cover and still count as settled. */
    static final int MAX_ANIMATED_PERCENT = 20;
    /** How long a small region must keep looping, with the rest still, to count as settled. */
    static final long STEADY_MS = 3000;
    /** A screen with at least this share of content cells (see {@link #contentPercent}) is not a loading screen. */
    static final int RICH_PERCENT = 15;
    /** A cell is content when its luma is this far from the screen's median (its background). */
    static final int CONTENT_DELTA = 12;
    /** Quiet window on a sparse screen: YouTube shows a blank page for about 1.3 s between splash and spinner. */
    static final long SPARSE_QUIET_MS = 2500;
    /**
     * Quiet window on a blank screen while nothing plays: YouTube on the TCL stayed black for 4.2 s before its
     * profile picker. While something plays, black is what captures show of a video in a hardware overlay.
     */
    static final long BLANK_QUIET_MS = 5000;
    /** Pause between grabs (a grab itself takes up to about 1 s: docs/reference/device-notes.md). */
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

    /** Share of cells (percent) whose luma is more than {@link #CONTENT_DELTA} from the median. */
    static int contentPercent(int[] sig) {
        int[] sorted = sig.clone();
        java.util.Arrays.sort(sorted);
        int median = sorted[sorted.length / 2];
        int n = 0;
        for (int v : sig) if (Math.abs(v - median) > CONTENT_DELTA) n++;
        return n * 100 / Math.max(1, sig.length);
    }

    /** Marks in moved the cells where b differs from a; returns how many cells are marked in total. */
    static int mark(int[] a, int[] b, boolean[] moved) {
        int n = 0;
        for (int i = 0; i < a.length; i++) {
            if (Math.abs(a[i] - b[i]) > CELL_DELTA) moved[i] = true;
            if (moved[i]) n++;
        }
        return n;
    }

    /** How long the screen must stay as in sig to count as still. */
    private static long quietFor(int[] sig, long quietMs, BooleanSupplier playing) {
        int content = contentPercent(sig);
        if (content >= RICH_PERCENT) return quietMs;
        return Math.max(quietMs, content > 0 || playing.getAsBoolean() ? SPARSE_QUIET_MS : BLANK_QUIET_MS);
    }

    /**
     * At the deadline: a screen that went blank too late for {@link #BLANK_QUIET_MS} and stayed so is most likely an
     * app captures cannot show (a secure window is black in them). Not after a watch too short to tell it from a slow
     * start.
     */
    private static boolean staysBlank(int[] sig, long stillMs, long watchedMs) {
        return contentPercent(sig) == 0 && stillMs >= SPARSE_QUIET_MS && watchedMs >= BLANK_QUIET_MS;
    }

    /** Why a grab brought nothing: a cancelled call says nothing about the screen. */
    private static String unseen() {
        return Cancellation.requested() ? MOVING : BLIND;
    }

    /**
     * Grabs until the screen settles (see the class comment), or until deadline on the device's uptime clock.
     * playing: whether anything plays now. Returns {@link #STILL}, {@link #ANIMATED}, {@link #MOVING} or
     * {@link #BLIND}.
     */
    public static String await(Source source, Device clock, BooleanSupplier playing, long quietMs, long deadline)
            throws InterruptedException {
        int[] first = source.grab();
        if (first == null) return unseen();
        // Frames are timed when they arrive: a grab may first wait for its turn (StandardScreenshots).
        long t0 = clock.uptimeMs();
        // Two runs: the still run restarts on any change; the animation run only when the change grows past
        // MAX_ANIMATED_PERCENT of the screen. Both compare against their first frame, so slow drift (a fade)
        // cannot pass as still.
        int[] still = first;
        long stillAt = t0;
        int matches = 0;
        int[] anim = first;
        long animAt = t0;
        boolean[] moved = new boolean[first.length];
        int frames = 1;
        while (true) {
            long now = clock.uptimeMs();
            // A cancelled call (only possible before its commit point, e.g. tv_wait_for) stops watching.
            if (Cancellation.requested()) return MOVING;
            if (now >= deadline) return staysBlank(still, now - stillAt, now - t0) ? STILL : MOVING;
            clock.sleep(Math.min(GAP_MS, Math.max(1, deadline - now)));
            int[] cur = source.grab();
            if (cur == null) return unseen();
            long at = clock.uptimeMs();
            if (same(still, cur)) {
                matches++;
                if (matches >= MATCHES && at - stillAt >= quietFor(cur, quietMs, playing)) return STILL;
            } else {
                still = cur;
                stillAt = at;
                matches = 0;
            }
            if (cur.length != anim.length || mark(anim, cur, moved) > anim.length * MAX_ANIMATED_PERCENT / 100) {
                anim = cur;
                animAt = at;
                moved = new boolean[cur.length];
                frames = 1;
            } else if (++frames >= MIN_LOOP_FRAMES && at - animAt >= STEADY_MS
                    && contentPercent(cur) >= RICH_PERCENT) {
                return ANIMATED;
            }
        }
    }
}
