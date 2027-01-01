package app.androidtv.mcpserver.core;

import java.util.Map;

/**
 * One action on the TV, start to finish: check, act, settle, and the change summary of what happened. A subclass is
 * one call's action: it holds what the steps pass on to each other.
 */
abstract class Action {
    final TvState tv;
    /** The screen before it, from {@link #check()} on. */
    Snapshot before;
    /** Server-authored, for change.action; may be updated as it goes. */
    String description;
    private final Settle settle;
    private boolean screenshot;
    private boolean ownScreenOk;

    Action(TvState tv, String description, Settle settle) {
        this.tv = tv;
        this.description = description;
        this.settle = settle;
    }

    /** Takes a screenshot afterwards, if asked. */
    final Action screenshot(boolean asked) {
        screenshot = asked;
        return this;
    }

    /** For actions that leave the server's own screen or press nothing on it ({@link OwnScreen}); refused by default. */
    final Action allowOnOwnScreen() {
        ownScreenOk = true;
        return this;
    }

    /**
     * Before any side effect: finds the target, asks the safety floor; throws to stop here. Runs inside the gate on the
     * fresh {@link #before}, so what is checked is what is acted on.
     */
    void check() throws Exception {}

    /**
     * The side effect. A failure with {@link ToolFailure#observe} set (something was sent) comes back with the change
     * summary of what happened.
     */
    abstract void act() throws Exception;

    /** Adds this tool's own fields to a success (e.g. package, handled_by). */
    void addTo(Map<String, Object> structured) {}

    /**
     * Runs it, unless another action runs. The result carries change, the snapshot if and only if the epoch changed, and
     * capture if a screenshot was asked for.
     */
    final ToolResult run() throws Exception {
        if (!tv.device.accessibility()) return TvState.permissionMissing();
        if (!tv.gate.enter()) {
            return ToolResult.error(ErrorCode.DEVICE_BUSY, "Another action is running. Wait for it, then retry.");
        }
        try {
            if (!ownScreenOk && tv.device.ownScreen() != null) return OwnScreen.refused();
            before = tv.snapshot();
            check();
            // Last point where notifications/cancelled can stop the call: from here a side effect may happen.
            if (Cancellation.requested()) return Cancellation.result();
            Cancellation.commit();
            long started = tv.device.uptimeMs();
            try {
                act();
            } catch (ToolFailure f) {
                if (!f.observe) throw f;
                return observed(f.result, started);
            }
            return done(started);
        } finally {
            tv.gate.leave();
        }
    }

    private ToolResult done(long started) throws Exception {
        boolean settled = tv.screen.settle(settle, started, before.packageName);
        if (settled && settle.expects == Settle.Expects.APP) settled = tv.settledOnScreen();
        long elapsed = tv.device.uptimeMs() - started;
        Snapshot after = look(null);
        while (settled && nextPageToCome(after)) {
            settled = tv.screen.settle(settle.remaining(tv.device.uptimeMs() - started));
            elapsed = tv.device.uptimeMs() - started;
            after = look(null);
        }
        ScreenCapture.Shot shot = null;
        if (screenshot) {
            shot = tv.shoot(ScreenshotTool.MAX_SIDE_DEFAULT, false);
            after = look(shot);
        }
        Map<String, Object> change = ChangeSummary.diff(description, before, after, elapsed, settled);
        Map<String, Object> sc = Json.obj("change", change);
        if (after.epochId != before.epochId) sc.put("snapshot", after.json);
        if (shot != null) sc.put("capture", shot.json());
        addTo(sc);
        return TvState.attach(ToolResult.ok(Render.change(sc, after, shot), sc), shot);
    }

    /**
     * The screen after the action. With a screenshot asked for, the snapshot that counts is the one after it, which
     * records its status: a look before that (shot null) only peeks.
     */
    private Snapshot look(ScreenCapture.Shot shot) throws ToolFailure {
        try {
            if (screenshot && shot == null) return tv.peek();
            return tv.snapshot("all", InfoTool.MAX_ELEMENTS_DEFAULT, shot == null ? null : shot.status,
                    settle.expects == Settle.Expects.PLAYBACK ? 0 : TvState.PLAYBACK_TTL_MS);
        } catch (ToolFailure f) {
            throw new ToolFailure(ToolResult.error(ErrorCode.PERMISSION_MISSING, TvState.ACCESSIBILITY_OFF
                    + " The action was sent; look before retrying.", false, true));
        }
    }

    /**
     * Between two pages, unless something plays: a player that hid its controls looks the same. Playback is read now, as
     * a reading from before the action may be of the video it left.
     */
    private boolean nextPageToCome(Snapshot after) {
        return settle.betweenPages(before, after) && !Playback.isPlaying(tv.platform.media().playback(0));
    }

    /** A committed error with the change summary of what the action did (ErrorResult.change). */
    private ToolResult observed(ToolResult error, long started) {
        Snapshot after;
        try {
            after = tv.snapshot();
        } catch (ToolFailure f) {
            return error;
        }
        Map<String, Object> change = ChangeSummary.diff(description, before, after, tv.device.uptimeMs() - started, true);
        return error.withChange(change, Render.change(Json.obj("change", change), after, null));
    }
}
