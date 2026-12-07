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
    /** Still-screen quiet window, and how long an action's settle may watch the screen after the tree settled. */
    static final long STILL_QUIET_MS = 600;
    static final long STILL_MAX_MS = 6000;
    static final long TOP_CHECK_MS = 300;
    static final String ACCESSIBILITY_OFF = "The TV MCP Server accessibility service is off, so the server cannot read "
            + "the screen or act. Tell the user to enable it on the TV: Settings > Device Preferences > "
            + "Accessibility > TV MCP Server. Then call tv_info to check.";

    public final Device device;
    /** The server's own ADB link (keys, screenshots), or null in builds without one. */
    public final LocalAdb adb;
    /** Screenshots over that link, or null in builds without one. */
    public final ScreenCapture capture;
    public final RefRegistry registry = new RefRegistry();
    /** The one-action gate: who holds it (null, {@link #ACTION} or {@link #HOUSEKEEPING}), guarded by gate. */
    private final Object gate = new Object();
    private Object holder;
    private static final Object ACTION = new Object();
    private static final Object HOUSEKEEPING = new Object();
    /** How long an action waits for housekeeping (the IME recovery: a few ADB calls) before device-busy. */
    static final long HOUSEKEEPING_WAIT_MS = 10_000;
    /** The safety floor's pending confirmations (tv_select, tv_key CENTER, tv_open_link). */
    public final Confirmations confirmations = new Confirmations();
    /** Key injection over the local ADB link (KeyServer helper, else input), or null without one. */
    public KeyTool.Sender keySender;
    /** The shell-side helper itself (media transport controls), or null in builds without it. */
    public KeyServerClient helper;
    /** The last navigation's outcome (rung, presses, timing), for logs and tests. */
    public volatile Navigator.Result lastNavigation;

    /** Switches to the server IME and back over the local ADB link, or null in builds without IME or link. */
    public ImeSwitch ime;
    /** Playback state over the local ADB link, or null in builds without one. */
    public PlaybackSource playback;
    /** How old a playback reading a snapshot may reuse (ms). */
    public static final long PLAYBACK_TTL_MS = 1000;

    /** Timing logs. */
    public Log log = Log.NONE;

    /** Whether this build has screenshots / key injection (hints only suggest what exists). */
    public boolean screenshots;
    public boolean keys;

    public TvState(Device device) {
        this(device, null);
    }

    public TvState(Device device, LocalAdb adb) {
        this(device, adb, null);
    }

    public TvState(Device device, LocalAdb adb, ScreenCapture capture) {
        this.device = device;
        this.adb = adb;
        this.capture = capture;
        this.screenshots = capture != null;
    }

    /** A screenshot now; unavailable (never an exception) when there is no capture path or it failed. */
    public ScreenCapture.Shot shoot(int maxSide, boolean png) {
        if (capture == null) return ScreenCapture.Shot.unavailable();
        try {
            return capture.take(maxSide, png);
        } catch (IOException e) {
            return ScreenCapture.Shot.unavailable();
        }
    }

    /** Puts capture into structured content and the image (status ok) into the result. */
    static ToolResult attach(ToolResult r, ScreenCapture.Shot shot) {
        if (shot != null && "ok".equals(shot.status)) r.withImage(shot.mimeType, shot.data);
        return r;
    }

    /** The local ADB status, or unavailable when this build has no link. Never blocks. */
    public LocalAdb.Status adbStatus() {
        return adb == null ? new LocalAdb.Status(LocalAdb.UNAVAILABLE, "this server build has no local ADB link")
                : adb.status();
    }

    /** permission-missing for the local ADB link, telling the model what the user has to do. Nothing was sent. */
    public static ToolResult localAdbMissing(LocalAdb.Status st) {
        String msg;
        boolean retryable = false;
        switch (st.state) {
            case LocalAdb.WAITING_FOR_USER:
                msg = "The TV is showing an \"Allow USB debugging?\" prompt for the MCP server. Ask the user to "
                        + "accept it on the TV with the remote, ticking \"Always allow from this computer\". Then call "
                        + "tv_info until local_adb is true and retry. Nothing was sent.";
                break;
            case LocalAdb.CONNECTING:
                msg = "The server is still connecting to the TV's own ADB. Wait a few seconds and retry. Nothing was sent.";
                retryable = true;
                break;
            case LocalAdb.UNAUTHORIZED:
                msg = "The TV did not allow the MCP server's debugging key (the prompt was denied or dismissed). "
                        + "Ask the user whether to try again: a minute later, tv_info shows the prompt once more, and "
                        + "they must accept it on the TV with the remote. Nothing was sent.";
                break;
            default:
                msg = "The server cannot use the TV's own ADB (" + InfoTool.clip(st.reason, 120) + "). Ask the user to "
                        + "check that network debugging is on in the TV's Developer options, then call tv_info. "
                        + "Nothing was sent.";
        }
        ToolResult r = ToolResult.error(ErrorCode.PERMISSION_MISSING, msg, retryable, false);
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) r.structured.get("error");
        error.put("details", Json.obj("permission", "local_adb"));
        return r;
    }

    public static ToolResult permissionMissing() {
        ToolResult r = ToolResult.error(ErrorCode.PERMISSION_MISSING, ACCESSIBILITY_OFF);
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
        o.screenshots = screenshots;
        o.keys = keys;
        String imeId = device.imeId();
        o.ownImePackage = imeId == null ? null : imeId.substring(0, Math.max(0, imeId.indexOf('/')));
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
        if (playback != null && playbackMaxAgeMs >= 0) s.setPlayback(playback.get(playbackMaxAgeMs));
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
     * possible now, and no media is playing (video never stops moving).
     */
    public boolean needsSight(Snapshot s) {
        if (capture == null || adb == null || !adb.status().connected()) return false;
        if (!"opaque".equals(s.tree) && !"none".equals(s.tree)) return false;
        Map<String, Object> p = s.playback != null ? s.playback
                : playback == null ? null : playback.get(PLAYBACK_TTL_MS);
        return p == null || !videoPlaying(p);
    }

    /**
     * Playing, with transport actions (or the foreground app's started audio player). YouTube on the MiTV leaves a session "playing" with no actions (and a
     * position of hours) after playback ended, over a still results page: that one does not count.
     */
    static boolean videoPlaying(Map<String, Object> p) {
        if (!"playing".equals(p.get("state"))) return false;
        if ("audio".equals(p.get("source"))) return true; // a started player of the foreground app
        Object actions = p.get("actions");
        return actions instanceof java.util.List && !((java.util.List<?>) actions).isEmpty();
    }

    /** Waits until the screen looks still: {@link ScreenStill#STILL}, MOVING (at deadline) or BLIND. */
    public String stillScreen(long deadline) throws InterruptedException {
        long t0 = device.uptimeMs();
        int[] grabs = {0};
        String r = ScreenStill.await(() -> {
            grabs[0]++;
            try {
                return capture.signature();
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

        public Run(String action) {
            this.action = action;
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
        return action(new Run(action), null, r -> act.run(), settle, screenshot, notDone, extra);
    }

    /**
     * The action flow with a check that runs inside the one-action gate on the fresh before-state, so what was
     * checked is what is acted on. A {@link Failure} thrown by act with {@code observe} set (keys were sent)
     * comes back with the change summary of what happened.
     */
    public ToolResult action(Run run, Check pre, Step act, Settle settle, boolean screenshot,
            Supplier<ToolResult> notDone, Extra extra) throws Exception {
        if (!device.accessibility()) return permissionMissing();
        if (!acquire()) {
            return ToolResult.error(ErrorCode.DEVICE_BUSY, "Another action is running. Wait for it, then retry.");
        }
        try {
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
            Map<String, Object> capture = shot == null ? null : shot.json();
            if (capture != null) sc.put("capture", capture);
            if (extra != null) extra.add(sc);
            return attach(ToolResult.ok(Render.change(change, after, capture), sc), shot);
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

    /** Capture metadata when no screenshot could be taken (no link, or it failed): not an error. */
    public static Map<String, Object> unavailableCapture() {
        return ScreenCapture.Shot.unavailable().json();
    }
}
