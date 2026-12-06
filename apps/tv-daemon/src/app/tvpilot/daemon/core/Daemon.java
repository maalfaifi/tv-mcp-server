package app.tvpilot.daemon.core;

import java.util.function.Supplier;

/** Wires the tools this build implements. Android and the tests both build the server through here. */
public final class Daemon {
    private Daemon() {}

    public static ToolRegistry tools(Bundle bundle, Supplier<DeviceInfo> info, Device device) {
        return tools(bundle, info, device, null, null);
    }

    /**
     * adb: the daemon's local ADB link, or null for a build without key injection and screenshots. codec:
     * the platform image encoder for screenshots (needs adb), or null.
     */
    public static ToolRegistry tools(Bundle bundle, Supplier<DeviceInfo> info, Device device, LocalAdb adb,
            ScreenCapture.Codec codec) {
        TvState tv = new TvState(device, adb, adb != null && codec != null ? new ScreenCapture(adb, codec) : null);
        ToolRegistry registry = new ToolRegistry(bundle.tools);
        registry.implement("tv_guide", new GuideTool(bundle));
        registry.implement("tv_info", new InfoTool(bundle, registry, info, tv));
        registry.implement("tv_snapshot", new SnapshotTool(tv));
        registry.implement("tv_list_apps", new AppTools.ListApps(tv));
        registry.implement("tv_launch", new AppTools.Launch(tv));
        registry.implement("tv_open_link", new LinkTool(tv));
        registry.implement("tv_back", new NavTools.Back(tv));
        registry.implement("tv_home", new NavTools.Home(tv));
        registry.implement("tv_wait_for", new WaitTool(tv));
        if (adb != null) {
            tv.keys = true;
            registry.implement("tv_key", new KeyTool(tv, new KeyTool.InputCommand(adb)));
        }
        if (tv.capture != null) registry.implement("tv_screenshot", new ScreenshotTool(tv));
        return registry;
    }

    public static McpServer mcpServer(Bundle bundle, String daemonVersion, Supplier<DeviceInfo> info, Device device, Log log) {
        return mcpServer(bundle, daemonVersion, info, device, null, null, log);
    }

    public static McpServer mcpServer(Bundle bundle, String daemonVersion, Supplier<DeviceInfo> info, Device device,
            LocalAdb adb, ScreenCapture.Codec codec, Log log) {
        return new McpServer(bundle, daemonVersion, tools(bundle, info, device, adb, codec), log);
    }
}
