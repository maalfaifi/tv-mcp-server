package app.androidtv.mcpserver.core;

import java.util.function.Supplier;

/** Reads the TV's screen: snapshots, what is in front, and when it has settled. Needs only the {@link Device}. */
public final class ScreenReader {
    private static final long POLL_MS = 50;
    private static final long TOP_CHECK_MS = 300;

    public final Device device;
    private final RefRegistry registry;

    ScreenReader(Device device, RefRegistry registry) {
        this.device = device;
        this.registry = registry;
    }

    /**
     * The screen now, without playback; permission-missing when the service is off. captureStatus: of a screenshot
     * taken with it, or null; sight: what its hints may suggest.
     */
    Snapshot read(String region, int maxElements, String captureStatus, Supplier<Sight> sight) throws ToolFailure {
        UiScreen screen = device.capture();
        if (screen == null) throw new ToolFailure(TvState.permissionMissing());
        SnapshotBuilder.Options o = new SnapshotBuilder.Options();
        o.region = region;
        o.maxElements = maxElements;
        o.appLabel = device::appLabel;
        o.sight = sight.get();
        o.ownScreen = device.ownScreen();
        o.ownPackage = device.ownPackage();
        o.captureStatus = captureStatus;
        return SnapshotBuilder.build(screen, registry, o);
    }

    /** The elements now, for a platform that acts on them: nobody reads the hints. */
    Snapshot elements() throws ToolFailure {
        return read("all", InfoTool.MAX_ELEMENTS_DEFAULT, null, () -> Sight.NONE);
    }

    /** Waits for the policy; true if it settled before its deadline. */
    boolean settle(Settle s) throws InterruptedException {
        return settle(s, device.uptimeMs(), null);
    }

    /** {@link #settle(Settle)} from startedAt on; awayFrom: the package in front before the action, or null. */
    boolean settle(Settle s, long startedAt, String awayFrom) throws InterruptedException {
        long deadline = startedAt + s.maxMs;
        if (s.untilPackage == null) return quiet(s, startedAt, deadline, null);
        String arrived = arrival(s, startedAt, deadline, awayFrom);
        return arrived != null && quiet(s, device.uptimeMs(), deadline, arrived);
    }

    /** Waits for the policy's package, or the one it handed over to; the one that came, null if none did. */
    private String arrival(Settle s, long startedAt, long deadline, String awayFrom) throws InterruptedException {
        long lastTopCheck = startedAt; // first window check after TOP_CHECK_MS: give the action time to start
        do {
            String fg = device.foregroundPackage();
            if (s.untilPackage.equals(fg)) return fg;
            boolean handedOver = s.expects == Settle.Expects.APP && awayFrom != null && fg != null
                    && !fg.equals(awayFrom) && device.lastChangeMs() >= startedAt;
            if (handedOver) return fg;
            // Events name the new activity; the window check covers screens that send none (HOME on the home screen, or
            // right after the service reconnected).
            long now = device.uptimeMs();
            if (now - lastTopCheck >= TOP_CHECK_MS) {
                lastTopCheck = now;
                if (onTop(s.untilPackage)) return s.untilPackage;
            }
        } while (pollAgain(deadline));
        return null;
    }

    /** Waits for the quiet period, from since at the earliest, with pkg (unless null) on top; false at the deadline. */
    private boolean quiet(Settle s, long since, long deadline, String pkg) throws InterruptedException {
        do {
            if (device.uptimeMs() - Math.max(device.lastChangeMs(), since) >= s.quietMs) {
                // Events can announce the activity while another window (a screensaver, the previous app animating out)
                // still covers the screen.
                if (pkg == null || onTop(pkg)) return true;
                since = device.uptimeMs();
            }
        } while (pollAgain(deadline));
        return false;
    }

    /** Sleeps until the next poll; false at the deadline. */
    private boolean pollAgain(long deadline) throws InterruptedException {
        long left = deadline - device.uptimeMs();
        if (left <= 0) return false;
        device.sleep(Math.min(POLL_MS, left));
        return true;
    }

    /**
     * Foreground package: what activity events said, else (no event seen since the service connected) the
     * top-most app window covering at least half the screen; null if unknown.
     */
    public String foregroundPackage() {
        String fg = device.foregroundPackage();
        if (fg != null) return fg;
        UiScreen s = device.capture();
        if (s == null) return null;
        UiScreen.Window top = s.topMost(w -> "app".equals(w.type) && w.packageName != null);
        return top == null ? null : top.packageName;
    }

    /** True if the top-most window covering at least half the screen belongs to pkg. */
    boolean onTop(String pkg) {
        UiScreen s = device.capture();
        if (s == null) return true; // cannot tell; the after-snapshot will report permission-missing
        UiScreen.Window top = s.topMost(w -> !"ime".equals(w.type));
        return top == null || pkg.equals(top.packageName);
    }
}
