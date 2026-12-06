package app.tvpilot.daemon.core;

import java.util.function.Supplier;

/** Wires the tools this build implements. Android and the tests both build the server through here. */
public final class Daemon {
    private Daemon() {}

    /** What the platform adds beyond the accessibility-backed {@link Device}; every field may be null. */
    public static final class Local {
        /** The daemon's local ADB link: tv_key, screenshots. */
        public LocalAdb adb;
        /** Image encoder for screenshots (needs adb). */
        public ScreenCapture.Codec codec;
        /** The daemon's own APK, which holds the key injector run in the shell user's context (needs adb). */
        public String keyServerApk;
        /** The TV's SystemClock.elapsedRealtime() (PlaybackState's clock); null: the device's uptime clock. */
        public java.util.function.LongSupplier elapsedRealtime;
    }

    public static ToolRegistry tools(Bundle bundle, Supplier<DeviceInfo> info, Device device) {
        return tools(bundle, info, device, new Local());
    }

    public static ToolRegistry tools(Bundle bundle, Supplier<DeviceInfo> info, Device device, Local local) {
        LocalAdb adb = local.adb;
        TvState tv = new TvState(device, adb,
                adb != null && local.codec != null ? new ScreenCapture(adb, local.codec) : null);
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
        registry.implement("tv_focus", new FocusTools.Focus(tv));
        registry.implement("tv_select", new FocusTools.Select(tv));
        if (adb != null) {
            tv.playback = new PlaybackSource(adb, local.elapsedRealtime != null ? local.elapsedRealtime
                    : device::uptimeMs, device::uptimeMs);
            tv.keys = true;
            KeyTool.Sender input = new KeyTool.InputCommand(adb);
            KeyServerClient helper = local.keyServerApk == null ? null
                    : new KeyServerClient(adb, local.keyServerApk, input);
            KeyTool.Sender keys = helper == null ? input : helper;
            tv.keySender = keys;
            tv.helper = helper;
            registry.implement("tv_key", new KeyTool(tv, keys));
            registry.implement("tv_media", new MediaTool(tv));
            registry.implement("tv_volume", new VolumeTool(tv));
        }
        if (tv.capture != null) registry.implement("tv_screenshot", new ScreenshotTool(tv));
        String imeId = device.imeId();
        tv.ime = adb != null && imeId != null ? new ImeSwitch(adb, imeId) : null;
        registry.implement("tv_type", new TypeTool(tv, tv.ime));
        return registry;
    }

    public static McpServer mcpServer(Bundle bundle, String daemonVersion, Supplier<DeviceInfo> info, Device device, Log log) {
        return mcpServer(bundle, daemonVersion, info, device, new Local(), log);
    }

    public static McpServer mcpServer(Bundle bundle, String daemonVersion, Supplier<DeviceInfo> info, Device device,
            Local local, Log log) {
        return new McpServer(bundle, daemonVersion, tools(bundle, info, device, local), log);
    }
}
