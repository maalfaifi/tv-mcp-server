package app.androidtv.mcpserver.core;

import java.util.Map;
import java.util.function.Supplier;

/**
 * tv_info: device, contract version, capabilities and limits. Capabilities report honestly what works right
 * now; without the accessibility service the epoch and app are only what events last said (or 1 and "").
 */
public final class InfoTool implements Tool {
    // Limits fixed by the contract (protocol/README.md sections 6.7 and 12).
    static final int MAX_ELEMENTS_DEFAULT = 60;
    static final int MAX_ELEMENTS_MAX = 200;
    static final int KEY_TIMES_MAX = 10;
    static final int WAIT_TIMEOUT_MAX_S = 30;
    static final int TYPE_TEXT_MAX_CHARS = 500;
    static final int SCREENSHOT_MAX_SIDE = 1920;
    static final long INITIAL_EPOCH = 1;

    private final Bundle bundle;
    private final ToolRegistry registry;
    private final Supplier<DeviceInfo> device;
    private final TvState tv;

    public InfoTool(Bundle bundle, ToolRegistry registry, Supplier<DeviceInfo> device, TvState tv) {
        this.bundle = bundle;
        this.registry = registry;
        this.device = device;
        this.tv = tv;
    }

    @Override
    @SuppressWarnings("unchecked")
    public ToolResult call(Map<String, Object> arguments) {
        if (!arguments.isEmpty()) return ToolResult.error(ErrorCode.BAD_ARGS, "info takes no arguments; call it with {}.");
        DeviceInfo d = device.get();
        boolean accessibility = tv.device.accessibility();
        // What calls can use now; asking also starts connecting whatever would make more work.
        Platform.Status works = tv.platform.status();
        // A crash mid-typing must not leave the user on the server keyboard; while tv_type runs it is ours on
        // purpose, so recover only when no action holds the gate.
        if (works.keyboard) tv.whenIdle(tv.platform.keyboard()::recover);
        // The current epoch and app come from a fresh (cheap) snapshot when the tree is readable.
        long epoch = INITIAL_EPOCH;
        Map<String, Object> app = Json.obj("package", "", "activity", null, "label", null);
        Snapshot now = null;
        if (accessibility) {
            try {
                now = tv.snapshot();
                epoch = now.epochId;
                app = (Map<String, Object>) now.json.get("app");
            } catch (TvState.Failure f) {
                accessibility = false;
            }
        }
        if (now == null) {
            String fg = tv.device.foregroundPackage();
            if (fg != null) app.put("package", clip(fg, 200));
            synchronized (tv.registry) {
                epoch = Math.max(INITIAL_EPOCH, tv.registry.epochId());
            }
        }
        Map<String, Object> structured = Json.obj(
                "contract_version", bundle.contractVersion,
                "mcp_protocol_versions", McpServer.PROTOCOL_VERSIONS,
                "device", Json.obj(
                        "id", clip(d.id, 64),
                        "name", clip(d.name, 120),
                        "manufacturer", clip(d.manufacturer, 80),
                        "model", clip(d.model, 80),
                        "android_release", clip(d.androidRelease, 16),
                        "sdk", Math.max(1, d.sdk),
                        "screen", Json.obj("width", Math.max(1, d.screenWidth), "height", Math.max(1, d.screenHeight)),
                        "launcher", d.launcher == null ? null : clip(d.launcher, 200),
                        "server_package", clip(d.serverPackage, 200),
                        "server_version", clip(d.serverVersion, 32)),
                "capabilities", Json.obj(
                        "accessibility", accessibility,
                        "local_adb", works.localAdb,
                        "ime", works.keyboard,
                        "media_session", works.playbackState,
                        "screenshot", works.screenshots,
                        "events", false),
                "limits", Json.obj(
                        "max_elements_default", MAX_ELEMENTS_DEFAULT,
                        "max_elements_max", MAX_ELEMENTS_MAX,
                        "key_times_max", KEY_TIMES_MAX,
                        "wait_timeout_max_s", WAIT_TIMEOUT_MAX_S,
                        "type_text_max_chars", TYPE_TEXT_MAX_CHARS,
                        "screenshot_max_side", SCREENSHOT_MAX_SIDE),
                "epoch", epoch,
                "app", app);
        return ToolResult.ok(text(d, now, accessibility, works), structured);
    }

    /** Server-authored only: the user-set device name (untrusted) is deliberately left out. */
    @SuppressWarnings("unchecked")
    private String text(DeviceInfo d, Snapshot now, boolean accessibility, Platform.Status works) {
        StringBuilder sb = new StringBuilder();
        sb.append("Android TV MCP server ").append(d.serverVersion).append(", contract ").append(bundle.contractVersion)
                .append(". ").append(d.manufacturer).append(' ').append(d.model).append(", Android ")
                .append(d.androidRelease).append(" (SDK ").append(d.sdk).append("), ")
                .append(d.screenWidth).append('x').append(d.screenHeight).append(".\n");
        sb.append("Capabilities: accessibility ").append(yes(accessibility))
                .append(", local_adb ").append(yes(works.localAdb))
                .append(", ime ").append(yes(works.keyboard))
                .append(", media_session ").append(yes(works.playbackState))
                .append(", screenshot ").append(yes(works.screenshots))
                .append(", events no.\n");
        for (String line : works.lines) sb.append(line).append('\n');
        sb.append("Tools that work in this server build: ")
                .append(String.join(", ", registry.implementedNames()))
                .append(". Every other tool returns action-unsupported until the server on the TV is updated.\n");
        if (now != null) {
            sb.append("Foreground app: ").append(Render.appLine((Map<String, Object>) now.json.get("app")))
                    .append(" (epoch ").append(now.epochId).append(", tree ").append(now.tree).append(").");
        } else {
            sb.append("Foreground app: unknown. The AskRemote accessibility service is off: tell the user to enable it "
                    + "on the TV (Settings > Device Preferences > Accessibility > AskRemote).");
        }
        return sb.toString();
    }

    private static String yes(boolean b) {
        return b ? "yes" : "NO";
    }

    /** Cuts to at most max Unicode code points (the contract counts code points). */
    public static String clip(String s, int max) {
        if (s == null) return "";
        if (s.codePointCount(0, s.length()) <= max) return s;
        return s.substring(0, s.offsetByCodePoints(0, max));
    }
}
