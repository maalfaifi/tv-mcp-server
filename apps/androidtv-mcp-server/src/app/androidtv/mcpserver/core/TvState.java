package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.Map;
import java.util.function.Supplier;

/**
 * State shared by the tools: the device, the ref registry, the one-action-at-a-time gate (section 10.4), and
 * the common action flow (before snapshot, act, settle, after snapshot, change summary).
 */
public final class TvState {
    /** A tool failure carried as an exception inside the shared flow. */
    public static final class Failure extends Exception {
        private static final long serialVersionUID = 1L;
        public final transient ToolResult result;
        /** Something was sent: the action flow observes the screen and attaches the change summary. */
        public final boolean observe;

        public Failure(ToolResult result) {
            this(result, false);
        }

        public Failure(ToolResult result, boolean observe) {
            super(result.text);
            this.result = result;
            this.observe = observe;
        }
    }

    /** Settle policy (section 8, informative). */
    public static final class Settle {
        final long quietMs;
        final long maxMs;
        /** Package that must be in front before the quiet period counts, or null. */
        final String untilPackage;
        /**
         * Also accept any other app replacing the one in front before the action: launcher entries can be
         * trampolines into another package (YouTube Music opens YouTube's activity).
         */
        boolean handover;
        /** Read playback afresh for the after-state (media actions). */
        boolean freshPlayback;
        /** On an opaque or tree-less screen, also wait for the pixels to stop changing ({@link ScreenStill}). */
        boolean watchScreen;

        public Settle(long quietMs, long maxMs, String untilPackage) {
            this.quietMs = quietMs;
            this.maxMs = maxMs;
            this.untilPackage = untilPackage;
        }

        public Settle acceptHandover() {
            handover = true;
            return this;
        }

        public Settle freshPlayback() {
            freshPlayback = true;
            return this;
        }

        public Settle watchScreen() {
            watchScreen = true;
            return this;
        }
    }

    static final long POLL_MS = 50;
    /**
     * Still-screen quiet window, and how long the screen is watched after the tree settled: by actions, and by
     * tv_wait_for while an unknown app plays audio, since a video would keep it busy to its timeout.
     */
    static final long STILL_QUIET_MS = 1000;
    static final long STILL_MAX_MS = 6000;
    static final long TOP_CHECK_MS = 300;
    static final String ACCESSIBILITY_OFF = "The AskRemote accessibility service is off, so the server cannot read "
            + "the screen or act. Tell the user to enable it on the TV: Settings > Device Preferences > "
            + "Accessibility > AskRemote. Then call tv_info to check.";

    public final Device device;
    /** Everything beyond reading the screen: keys, media, volume, screenshots, the server keyboard. */
    public final Platform platform;
    public final RefRegistry registry = new RefRegistry();
    /** The one-action gate: who holds it (null, {@link #ACTION} or {@link #HOUSEKEEPING}), guarded by gate. */
    private final Object gate = new Object();
    private Object holder;
    private static final Object ACTION = new Object();
    private static final Object HOUSEKEEPING = new Object();
    /** How long an action waits for housekeeping (the keyboard recovery) before device-busy. */
    static final long HOUSEKEEPING_WAIT_MS = 10_000;
    /** The safety floor's pending confirmations (tv_select, tv_key CENTER, tv_open_link). */
    public final Confirmations confirmations = new Confirmations();
    /** The last navigation's outcome (rung, presses, timing), for logs and tests. */
    public volatile Navigator.Result lastNavigation;

    /** How old a playback reading a snapshot may reuse (ms). */
    public static final long PLAYBACK_TTL_MS = 1000;

    /** Timing logs. */
    public Log log = Log.NONE;

    /** platform gets this object while it is being built: it may keep it, not use it yet, except for {@link #device}. */
    public TvState(Device device, Platform.Factory platform) {
        this.device = device;
        this.platform = platform.create(this);
    }

    /**
     * A screenshot now; unavailable (never an exception) when the platform has none or it failed; blocked, without
     * capturing, while the server's own screen is in front ({@link OwnScreen}).
     */
    public ScreenCapture.Shot shoot(int maxSide, boolean png) {
        if (device.ownScreen() != null) return ScreenCapture.Shot.blocked();
        try {
            return platform.screenshots().take(maxSide, png);
        } catch (IOException e) {
            return ScreenCapture.Shot.unavailable(platform.screenshots().available() ? "the capture failed; ask again"
                    : platform.why(Platform.Gap.ATTACHED_SCREENSHOT));
        }
    }

    /** Puts capture into structured content and the image (status ok) into the result. */
    static ToolResult attach(ToolResult r, ScreenCapture.Shot shot) {
        if (shot != null && "ok".equals(shot.status)) r.withImage(shot.mimeType, shot.data);
        return r;
    }

    public static ToolResult permissionMissing() {
        return permissionMissing(false);
    }

    /** committed: earlier steps of the call went through. */
    static ToolResult permissionMissing(boolean committed) {
        ToolResult r = ToolResult.error(ErrorCode.PERMISSION_MISSING, ACCESSIBILITY_OFF + (committed
                ? " Earlier steps of this call went through; look before retrying." : ""), false, committed);
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) r.structured.get("error");
        error.put("details", Json.obj("permission", "accessibility"));
        return r;
    }

    public SnapshotBuilder.Options options(String region, int maxElements) {
        SnapshotBuilder.Options o = new SnapshotBuilder.Options();
        o.region = region;
        o.maxElements = maxElements;
        o.appLabel = device::appLabel;
        o.sight = Sight.of(platform);
        o.ownScreen = device.ownScreen();
        o.ownPackage = device.ownPackage();
        return o;
    }

    /** A full snapshot now; permission-missing when the service is off. */
    public Snapshot snapshot(String region, int maxElements, String captureStatus) throws Failure {
        return snapshot(region, maxElements, captureStatus, PLAYBACK_TTL_MS);
    }

    /**
     * A snapshot whose playback reading is at most playbackMaxAgeMs old (0: read now; negative: leave playback
     * null, for the navigator's many intermediate looks).
     */
    public Snapshot snapshot(String region, int maxElements, String captureStatus, long playbackMaxAgeMs)
            throws Failure {
        UiScreen screen = device.capture();
        if (screen == null) throw new Failure(permissionMissing());
        SnapshotBuilder.Options o = options(region, maxElements);
        o.captureStatus = captureStatus;
        Snapshot s = SnapshotBuilder.build(screen, registry, o);
        if (playbackMaxAgeMs >= 0) s.setPlayback(platform.media().playback(playbackMaxAgeMs));
        return s;
    }

    /** A snapshot with a playback reading taken now. */
    public Snapshot snapshotFresh() throws Failure {
        return snapshot("all", InfoTool.MAX_ELEMENTS_DEFAULT, null, 0);
    }

    /** A snapshot without playback: intermediate looks that never reach a result. */
    public Snapshot look() throws Failure {
        return snapshot("all", InfoTool.MAX_ELEMENTS_DEFAULT, null, -1);
    }

    /** {@link #look()} in the middle of an action; committed: earlier steps of the call went through. */
    Snapshot look(boolean committed) throws Failure {
        try {
            return look();
        } catch (Failure f) {
            throw new Failure(permissionMissing(committed), committed);
        }
    }

    public Snapshot snapshot() throws Failure {
        return snapshot("all", InfoTool.MAX_ELEMENTS_DEFAULT, null);
    }

    /**
     * Runs r inside the one-action gate if no action is running (housekeeping that must not interleave with an
     * action, such as the IME recovery); false, without running it, when the gate is taken. An action that
     * arrives meanwhile waits for it ({@link #HOUSEKEEPING_WAIT_MS}) instead of failing with device-busy:
     * housekeeping is not "another action" (section 10.4).
     */
    public boolean whenIdle(Runnable r) {
        synchronized (gate) {
            if (holder != null) return false;
            holder = HOUSEKEEPING;
        }
        try {
            r.run();
            return true;
        } finally {
            release();
        }
    }

    /** Takes the gate for an action; waits out housekeeping, never another action. False when an action holds it. */
    private boolean acquire() throws InterruptedException {
        synchronized (gate) {
            long deadline = System.nanoTime() + HOUSEKEEPING_WAIT_MS * 1_000_000L;
            while (holder == HOUSEKEEPING) {
                long left = (deadline - System.nanoTime()) / 1_000_000L;
                if (left <= 0) break;
                gate.wait(left);
            }
            if (holder != null) return false;
            holder = ACTION;
            return true;
        }
    }

    private void release() {
        synchronized (gate) {
            holder = null;
            gate.notifyAll();
        }
    }

    /** Waits for the policy; true if it settled before its deadline. */
    public boolean settle(Settle s, long startedAt) throws InterruptedException {
        return settle(s, startedAt, null);
    }

    /** awayFrom: the package in front before the action, for {@link Settle#acceptHandover()}. */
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
     * True when settling must watch the pixels: the tree cannot show change (opaque or none), screenshots are
     * possible now, and the app is not known to play a video (which never stops moving).
     */
    public boolean needsSight(Snapshot s) {
        if (!"opaque".equals(s.tree) && !"none".equals(s.tree)) return false;
        if (!platform.screenshots().available()) return false;
        Map<String, Object> p = s.playback != null ? s.playback : platform.media().playback(PLAYBACK_TTL_MS);
        return p == null || !videoPlaying(p);
    }

    /**
     * Playing, with transport actions (or the foreground app's started audio player). YouTube on the MiTV leaves a
     * session "playing" with no actions (and a position of hours) after playback ended, over a still results page: that
     * one does not count. Nor does audio of an unknown app: it may be music behind a page that is still loading.
     */
    static boolean videoPlaying(Map<String, Object> p) {
        if (!"playing".equals(p.get("state"))) return false;
        if ("audio".equals(p.get("source"))) return !unknownAudio(p);
        Object actions = p.get("actions");
        return actions instanceof java.util.List && !((java.util.List<?>) actions).isEmpty();
    }

    /** Something plays audio, and Android does not tell which app. */
    private static boolean unknownAudio(Map<String, Object> p) {
        return p != null && "audio".equals(p.get("source")) && p.get("package") == null;
    }

    /**
     * Waits until the screen looks still: {@link ScreenStill#STILL}, MOVING (at deadline, or after
     * {@link #STILL_MAX_MS} while an unknown app plays audio) or BLIND.
     */
    public String stillScreen(long deadline) throws InterruptedException {
        long t0 = device.uptimeMs();
        if (unknownAudio(platform.media().playback(PLAYBACK_TTL_MS))) {
            deadline = Math.min(deadline, t0 + STILL_MAX_MS);
        }
        int[] grabs = {0};
        Screenshots screen = platform.screenshots();
        String r = ScreenStill.await(() -> {
            grabs[0]++;
            try {
                return screen.signature();
            } catch (IOException e) {
                return null;
            }
        }, device, STILL_QUIET_MS, deadline);
        log.info("still screen: " + r + " after " + (device.uptimeMs() - t0) + " ms, " + grabs[0] + " grabs");
        return r;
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
        long screenArea = (long) Math.max(1, s.width) * Math.max(1, s.height);
        UiScreen.Window top = null;
        for (UiScreen.Window w : s.windows) {
            long area = (long) Math.max(0, w.bounds[2] - w.bounds[0]) * Math.max(0, w.bounds[3] - w.bounds[1]);
            if (!"app".equals(w.type) || w.packageName == null || area * 2 < screenArea) continue;
            if (top == null || w.layer > top.layer) top = w;
        }
        return top == null ? null : top.packageName;
    }

    /** True if the top-most window covering at least half the screen belongs to pkg. */
    boolean onTop(String pkg) {
        UiScreen s = device.capture();
        if (s == null) return true; // cannot tell; the after-snapshot will report permission-missing
        long screenArea = (long) Math.max(1, s.width) * Math.max(1, s.height);
        UiScreen.Window top = null;
        for (UiScreen.Window w : s.windows) {
            long area = (long) Math.max(0, w.bounds[2] - w.bounds[0]) * Math.max(0, w.bounds[3] - w.bounds[1]);
            if (area * 2 < screenArea || "ime".equals(w.type)) continue;
            if (top == null || w.layer > top.layer) top = w;
        }
        return top == null || pkg.equals(top.packageName);
    }

    /** The side effect of an action. Returns false when it could not be performed (nothing happened). */
    public interface Act {
        boolean run() throws Exception;
    }

    /** Builds the extra success fields of an action result (e.g. package, handled_by). */
    public interface Extra {
        void add(Map<String, Object> structured);
    }

    /** One action in progress: the state before it, and its server-authored description (may be updated). */
    public static final class Run {
        public Snapshot before;
        public String action;
        /** May run while the server's own screen is in front ({@link OwnScreen}); refused there by default. */
        boolean ownScreenOk;

        public Run(String action) {
            this.action = action;
        }

        /** For actions that leave the server's own screen or press nothing on it. */
        public Run allowOnOwnScreen() {
            ownScreenOk = true;
            return this;
        }
    }

    /** Checks before any side effect (target resolution, the safety floor): an error result, or null to go on. */
    public interface Check {
        ToolResult check(Run run) throws Exception;
    }

    /** The side effect, with the state before it. Returns false when it could not be performed. */
    public interface Step {
        boolean run(Run run) throws Exception;
    }

    /**
     * The common action flow. notDone is the error when act returns false (not committed). The result carries
     * change, the snapshot if and only if the epoch changed, and capture if a screenshot was requested.
     */
    public ToolResult action(String action, Act act, Settle settle, boolean screenshot, Supplier<ToolResult> notDone,
            Extra extra) throws Exception {
        return action(new Run(action), act, settle, screenshot, notDone, extra);
    }

    public ToolResult action(Run run, Act act, Settle settle, boolean screenshot, Supplier<ToolResult> notDone,
            Extra extra) throws Exception {
        return action(run, null, r -> act.run(), settle, screenshot, notDone, extra);
    }

    /**
     * The action flow with a check that runs inside the one-action gate on the fresh before-state, so what was
     * checked is what is acted on. A {@link Failure} thrown by act with {@code observe} set (keys were sent)
     * comes back with the change summary of what happened. While the server's own screen is in front, a run not
     * marked {@link Run#allowOnOwnScreen()} is refused before anything else ({@link OwnScreen}).
     */
    public ToolResult action(Run run, Check pre, Step act, Settle settle, boolean screenshot,
            Supplier<ToolResult> notDone, Extra extra) throws Exception {
        if (!device.accessibility()) return permissionMissing();
        if (!acquire()) {
            return ToolResult.error(ErrorCode.DEVICE_BUSY, "Another action is running. Wait for it, then retry.");
        }
        try {
            if (!run.ownScreenOk && device.ownScreen() != null) return OwnScreen.refused();
            try {
                run.before = snapshot();
            } catch (Failure f) {
                return f.result;
            }
            Snapshot before = run.before;
            if (pre != null) {
                ToolResult refused = pre.check(run);
                if (refused != null) return refused;
            }
            // Last point where notifications/cancelled can stop the call: from here a side effect may happen.
            if (Cancellation.requested()) return Cancellation.result();
            Cancellation.commit();
            long started = device.uptimeMs();
            boolean done;
            try {
                done = act.run(run);
            } catch (Failure f) {
                if (!f.observe) return f.result;
                return observed(f.result, run, started);
            }
            if (!done) return notDone.get();
            boolean settled = settle(settle, started, before.packageName);
            if (settled && settle.watchScreen) settled = settledOnScreen();
            long elapsed = device.uptimeMs() - started;
            // The screenshot is taken first, so the after-snapshot records its status for the right epoch.
            ScreenCapture.Shot shot = screenshot ? shoot(ScreenshotTool.MAX_SIDE_DEFAULT, false) : null;
            Snapshot after;
            try {
                after = snapshot("all", InfoTool.MAX_ELEMENTS_DEFAULT, shot == null ? null : shot.status,
                        settle.freshPlayback ? 0 : PLAYBACK_TTL_MS);
            } catch (Failure f) {
                return ToolResult.error(ErrorCode.PERMISSION_MISSING, ACCESSIBILITY_OFF + " The action was sent; "
                        + "look before retrying.", false, true);
            }
            Map<String, Object> change = ChangeSummary.diff(run.action, before, after, elapsed, settled);
            Map<String, Object> sc = Json.obj("change", change);
            if (after.epochId != before.epochId) sc.put("snapshot", after.json);
            if (shot != null) sc.put("capture", shot.json());
            if (extra != null) extra.add(sc);
            return attach(ToolResult.ok(Render.change(change, after, shot), sc), shot);
        } finally {
            release();
        }
    }

    /** After the tree settled: on a screen the tree cannot describe, false while the pixels keep changing. */
    private boolean settledOnScreen() throws InterruptedException {
        UiScreen screen = device.capture();
        if (screen == null) return true; // the after-snapshot reports it
        // A throwaway registry: this look must not take the new epoch from the after-snapshot.
        Snapshot s = SnapshotBuilder.build(screen, new RefRegistry(), options("all", InfoTool.MAX_ELEMENTS_DEFAULT));
        if (!needsSight(s)) return true;
        return !ScreenStill.MOVING.equals(stillScreen(device.uptimeMs() + STILL_MAX_MS));
    }

    /** A committed error with the change summary of what the action did (ErrorResult.change). */
    @SuppressWarnings("unchecked")
    private ToolResult observed(ToolResult error, Run run, long started) {
        Snapshot after;
        try {
            after = snapshot();
        } catch (Failure f) {
            return error;
        }
        Map<String, Object> change = ChangeSummary.diff(run.action, run.before, after, device.uptimeMs() - started, true);
        Map<String, Object> e = (Map<String, Object>) error.structured.get("error");
        error.structured.put("change", change);
        ToolResult r = error.withText(error.text + "\n" + Render.change(change, after, null));
        return r;
    }
}
