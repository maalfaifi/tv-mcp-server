package app.tvpilot.daemon.core;

import java.util.Map;
import java.util.function.Supplier;

/**
 * tv_info: device, contract version, capabilities and limits. Capabilities report honestly what this build
 * can do; with no accessibility service there is no foreground-app tracking yet, so {@code app.package} is
 * {@code ""} and {@code epoch} is the initial epoch 1.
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

    public InfoTool(Bundle bundle, ToolRegistry registry, Supplier<DeviceInfo> device) {
        this.bundle = bundle;
        this.registry = registry;
        this.device = device;
    }

    @Override
    public ToolResult call(Map<String, Object> arguments) {
        if (!arguments.isEmpty()) return ToolResult.error(ErrorCode.BAD_ARGS, "tv_info takes no arguments; call it with {}.");
        DeviceInfo d = device.get();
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
                        "daemon_package", clip(d.daemonPackage, 200),
                        "daemon_version", clip(d.daemonVersion, 32)),
                "capabilities", Json.obj(
                        "accessibility", d.accessibility,
                        "local_adb", d.localAdb,
                        "ime", d.ime,
                        "media_session", d.mediaSession,
                        "screenshot", d.screenshot,
                        "events", false),
                "limits", Json.obj(
                        "max_elements_default", MAX_ELEMENTS_DEFAULT,
                        "max_elements_max", MAX_ELEMENTS_MAX,
                        "key_times_max", KEY_TIMES_MAX,
                        "wait_timeout_max_s", WAIT_TIMEOUT_MAX_S,
                        "type_text_max_chars", TYPE_TEXT_MAX_CHARS,
                        "screenshot_max_side", SCREENSHOT_MAX_SIDE),
                "epoch", INITIAL_EPOCH,
                "app", Json.obj("package", "", "activity", null, "label", null));
        return ToolResult.ok(text(d), structured);
    }

    /** Daemon-authored only: the user-set device name (untrusted) is deliberately left out. */
    private String text(DeviceInfo d) {
        StringBuilder sb = new StringBuilder();
        sb.append("TVPilot daemon ").append(d.daemonVersion).append(", contract ").append(bundle.contractVersion)
                .append(". ").append(d.manufacturer).append(' ').append(d.model).append(", Android ")
                .append(d.androidRelease).append(" (SDK ").append(d.sdk).append("), ")
                .append(d.screenWidth).append('x').append(d.screenHeight).append(".\n");
        sb.append("Capabilities: accessibility ").append(yes(d.accessibility))
                .append(", local_adb ").append(yes(d.localAdb))
                .append(", ime ").append(yes(d.ime))
                .append(", media_session ").append(yes(d.mediaSession))
                .append(", screenshot ").append(yes(d.screenshot))
                .append(", events no.\n");
        sb.append("Tools that work in this daemon build: ")
                .append(String.join(", ", registry.implementedNames()))
                .append(". Every other tool returns action-unsupported until the daemon on the TV is updated.\n");
        sb.append("Foreground app: unknown (needs the accessibility service, not implemented yet).");
        return sb.toString();
    }

    private static String yes(boolean b) {
        return b ? "yes" : "NO";
    }

    /** Cuts to at most max Unicode code points (the contract counts code points). */
    static String clip(String s, int max) {
        if (s == null) return "";
        if (s.codePointCount(0, s.length()) <= max) return s;
        return s.substring(0, s.offsetByCodePoints(0, max));
    }
}
