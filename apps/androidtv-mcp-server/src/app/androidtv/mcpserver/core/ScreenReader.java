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
    public boolean settle(Settle s) throws InterruptedException {
        return settle(s, device.uptimeMs(), null);
    }

    /** {@link #settle(Settle)} from startedAt on; awayFrom: the package in front before the action, for {@link Settle#acceptHandover()}. */
    boolean settle(Settle s, long startedAt, String awayFrom) throws InterruptedException {
        long deadline = startedAt + s.maxMs;
        String target = s.untilPackage;
        boolean arrived = target == null;
        long arrivedAt = startedAt;
        long lastTopCheck = startedAt; // first window check after TOP_CHECK_MS: give the action time to start
        while (true) {
            long now = device.uptimeMs();
            if (!arrived) {
                String fg = device.foregroundPackage();
                if (target.equals(fg)) {
                    arrived = true;
                } else if (s.handover && awayFrom != null && fg != null && !fg.equals(awayFrom)
                        && device.lastChangeMs() >= startedAt) {
                    target = fg; // a trampoline handed over to another package
                    arrived = true;
                } else if (now - lastTopCheck >= TOP_CHECK_MS) {
                    // Events name the new activity; the window check covers screens that send none (HOME on
                    // the home screen, or right after the service reconnected).
                    lastTopCheck = now;
                    arrived = onTop(target);
                }
                if (arrived) arrivedAt = now;
            }
            if (arrived) {
                long quietSince = Math.max(device.lastChangeMs(), arrivedAt);
                if (now - quietSince >= s.quietMs) {
                    // Events can announce the activity while another window (a screensaver, the previous app
                    // animating out) still covers the screen: only settle once the target is on top.
                    if (target == null || onTop(target)) return true;
                    arrivedAt = device.uptimeMs();
                }
            }
            if (now >= deadline) return false;
            device.sleep(Math.min(POLL_MS, Math.max(1, deadline - now)));
        }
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
