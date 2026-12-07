package app.androidtv.mcpserver.core;

import java.util.Arrays;
import java.util.Map;

/** tv_snapshot: the full screen, with an optional screenshot (capture "unavailable" without a capture path). */
public final class SnapshotTool implements Tool {
    private final TvState tv;

    public SnapshotTool(TvState tv) {
        this.tv = tv;
    }

    @Override
    public ToolResult call(Map<String, Object> arguments) {
        try {
            Args a = new Args("snapshot", arguments, "region", "screenshot", "max_side", "max_elements");
            String region = a.oneOf("region", "all", Arrays.asList("all", "focus", "dialog", "ime"), false);
            boolean screenshot = a.bool("screenshot", false);
            int maxSide = a.integer("max_side", ScreenshotTool.MAX_SIDE_DEFAULT, 320, InfoTool.SCREENSHOT_MAX_SIDE);
            int max = a.integer("max_elements", InfoTool.MAX_ELEMENTS_DEFAULT, 10, InfoTool.MAX_ELEMENTS_MAX);
            if (!tv.device.accessibility()) return TvState.permissionMissing();
            ScreenCapture.Shot shot = screenshot ? tv.shoot(maxSide, false) : null;
            Snapshot s = tv.snapshot(region, max, shot == null ? null : shot.status);
            Map<String, Object> sc = Json.obj("snapshot", s.json);
            Map<String, Object> capture = shot == null ? null : shot.json();
            if (capture != null) sc.put("capture", capture);
            return TvState.attach(ToolResult.ok(Render.snapshot(s.json, capture), sc), shot);
        } catch (TvState.Failure f) {
            return f.result;
        }
    }
}
