package app.androidtv.mcpserver.core;

import java.util.Arrays;
import java.util.Map;

/**
 * tv_wait_for: settled (no accessibility events for a quiet window; on opaque or tree-less screens also a still
 * screen, see {@link ScreenStill}), app, text, text_gone, ime_shown, ime_hidden, playing, paused. Playback is read afresh on
 * every poll; a state the platform cannot tell is action-unsupported.
 * Read-only: it never takes the action gate. notifications/cancelled ends the wait with `cancelled` at the next poll.
 */
public final class WaitTool implements Tool {
    static final long POLL_MS = 200;
    static final long SETTLED_QUIET_MS = 500;

    private final TvState tv;

    public WaitTool(TvState tv) {
        this.tv = tv;
    }

    @Override
    public ToolResult call(Map<String, Object> arguments) throws Exception {
        String condition;
        String value;
        int timeoutS;
        try {
            Args a = new Args("wait_for", arguments, "condition", "value", "timeout_s");
            condition = a.oneOf("condition", null, Arrays.asList("settled", "app", "text", "text_gone", "playing",
                    "paused", "ime_shown", "ime_hidden"), true);
            value = a.string("value", false, 200);
            timeoutS = a.integer("timeout_s", 10, 1, InfoTool.WAIT_TIMEOUT_MAX_S);
            if (value == null && (condition.equals("app") || condition.startsWith("text"))) {
                throw a.bad("condition " + condition + " needs value");
            }
        } catch (TvState.Failure f) {
            return f.result;
        }
        boolean media = condition.equals("playing") || condition.equals("paused");
        if (media && !tv.platform.media().tells(condition)) {
            return ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, tv.platform.why(Platform.Gap.PLAYBACK_STATE)
                    + " Use tv_wait_for settled or app" + (tv.platform.screenshots().available() ? ", or a screenshot." : "."));
        }
        long maxAge = media ? 0 : TvState.PLAYBACK_TTL_MS;
        Snapshot before;
        try {
            before = tv.snapshot("all", InfoTool.MAX_ELEMENTS_DEFAULT, null, maxAge);
        } catch (TvState.Failure f) {
            return f.result;
        }
        long start = tv.device.uptimeMs();
        long deadline = start + timeoutS * 1000L;
        Snapshot now = before;
        while (true) {
            long t = tv.device.uptimeMs();
            boolean met;
            switch (condition) {
                case "settled":
                    met = t - Math.max(tv.device.lastChangeMs(), start) >= SETTLED_QUIET_MS;
                    // An opaque app can load for seconds without one accessibility event: watch the pixels.
                    if (met && tv.needsSight(now)) {
                        boolean still = tv.stillScreen(deadline);
                        if (Cancellation.requested()) return Cancellation.result();
                        if (still) break;
                        return ToolResult.error(ErrorCode.TIMEOUT, "The screen was still changing after "
                                + (tv.device.uptimeMs() - start) / 1000
                                + " s (an animation, a video or a slow load). Request a screenshot to see it, then "
                                + "decide whether to wait again.");
                    }
                    break;
                case "app":
                    met = value.equals(tv.device.foregroundPackage()) || value.equals(now.packageName);
                    break;
                case "text":
                    met = now.containsText(value);
                    break;
                case "text_gone":
                    met = !now.containsText(value);
                    break;
                case "ime_shown":
                    met = now.imeVisible;
                    break;
                case "playing":
                    met = now.playback != null && "playing".equals(now.playback.get("state"));
                    break;
                case "paused":
                    met = now.playback != null && "paused".equals(now.playback.get("state"));
                    break;
                default:
                    met = !now.imeVisible;
            }
            if (met) break;
            if (Cancellation.requested()) return Cancellation.result();
            if (t >= deadline) {
                return ToolResult.error(ErrorCode.TIMEOUT, "The condition " + condition + " was not met within "
                        + timeoutS + " s. Call tv_snapshot to see the screen, then decide whether to wait again.");
            }
            tv.device.sleep(Math.min(POLL_MS, Math.max(1, deadline - t)));
            try {
                now = tv.snapshot("all", InfoTool.MAX_ELEMENTS_DEFAULT, null, maxAge);
            } catch (TvState.Failure f) {
                return f.result;
            }
        }
        long waited = tv.device.uptimeMs() - start;
        Snapshot after;
        try {
            after = tv.snapshot("all", InfoTool.MAX_ELEMENTS_DEFAULT, null, maxAge);
        } catch (TvState.Failure f) {
            return f.result;
        }
        Map<String, Object> change = ChangeSummary.diff("Waited for " + condition, before, after, waited, true);
        Map<String, Object> sc = Json.obj("met", true, "waited_ms", waited, "change", change);
        if (after.epochId != before.epochId) sc.put("snapshot", after.json);
        return ToolResult.ok(Render.change(change, after, null), sc);
    }
}
