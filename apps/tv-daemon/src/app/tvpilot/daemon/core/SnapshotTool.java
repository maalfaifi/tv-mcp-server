package app.tvpilot.daemon.core;

import java.util.Arrays;
import java.util.Map;

/** tv_snapshot: the full screen. screenshot: true answers capture "unavailable" until screenshots exist. */
public final class SnapshotTool implements Tool {
    private final TvState tv;

    public SnapshotTool(TvState tv) {
        this.tv = tv;
    }

    @Override
    public ToolResult call(Map<String, Object> arguments) {
        try {
            Args a = new Args("tv_snapshot", arguments, "region", "screenshot", "max_side", "max_elements");
            String region = a.oneOf("region", "all", Arrays.asList("all", "focus", "dialog", "ime"), false);
            boolean screenshot = a.bool("screenshot", false);
            a.integer("max_side", 960, 320, 1920);
            int max = a.integer("max_elements", InfoTool.MAX_ELEMENTS_DEFAULT, 10, InfoTool.MAX_ELEMENTS_MAX);
            Snapshot s = tv.snapshot(region, max, screenshot);
            Map<String, Object> sc = Json.obj("snapshot", s.json);
            Map<String, Object> capture = screenshot ? TvState.unavailableCapture() : null;
            if (capture != null) sc.put("capture", capture);
            return ToolResult.ok(Render.snapshot(s.json, capture), sc);
        } catch (TvState.Failure f) {
            return f.result;
        }
    }
}
