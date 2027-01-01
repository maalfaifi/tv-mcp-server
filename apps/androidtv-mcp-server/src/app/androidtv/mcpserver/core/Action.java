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
        After after = new After(started);
        while (settled && settle.betweenPages(before, after.snapshot)) {
            settled = tv.screen.settle(settle.remaining(tv.device.uptimeMs() - started));
            after = new After(started);
        }
        Map<String, Object> change = ChangeSummary.diff(description, before, after.snapshot, after.elapsedMs, settled);
        Map<String, Object> sc = Json.obj("change", change);
        if (after.snapshot.epochId != before.epochId) sc.put("snapshot", after.snapshot.json);
        if (after.shot != null) sc.put("capture", after.shot.json());
        addTo(sc);
        return TvState.attach(ToolResult.ok(Render.change(sc, after.snapshot, after.shot), sc), after.shot);
    }

    /** The screen after the action, as it is now. */
    private final class After {
        final long elapsedMs;
        /** Null if not asked for. */
        final ScreenCapture.Shot shot;
        final Snapshot snapshot;

        After(long started) throws ToolFailure {
            elapsedMs = tv.device.uptimeMs() - started;
            // The screenshot is taken first, so the snapshot records its status for the right epoch.
            shot = screenshot ? tv.shoot(ScreenshotTool.MAX_SIDE_DEFAULT, false) : null;
            try {
                snapshot = tv.snapshot("all", InfoTool.MAX_ELEMENTS_DEFAULT, shot == null ? null : shot.status,
                        settle.expects == Settle.Expects.PLAYBACK ? 0 : TvState.PLAYBACK_TTL_MS);
            } catch (ToolFailure f) {
                throw new ToolFailure(ToolResult.error(ErrorCode.PERMISSION_MISSING, TvState.ACCESSIBILITY_OFF
                        + " The action was sent; look before retrying.", false, true));
            }
        }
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
