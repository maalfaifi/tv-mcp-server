package app.androidtv.mcpserver.core;

import java.util.function.Supplier;

/** Wires the tools this build implements. Android and the tests both build the server through here. */
public final class ServerFactory {
    private ServerFactory() {}

    public static ToolRegistry tools(Bundle bundle, Supplier<DeviceInfo> info, Device device, Platform.Factory platform,
            Log log) {
        TvState tv = new TvState(device, platform);
        tv.log = log;
        ToolRegistry registry = new ToolRegistry(bundle.tools);
        TaskTools tasks = new TaskTools(device);
        registry.onClose(tasks::close);
        registry.implement("task_start", tasks::start);
        registry.implement("task_end", args -> tasks.update(args, true));
        registry.implement("task_heartbeat", args -> tasks.update(args, false));
        registry.implement("guide", new GuideTool(bundle));
        registry.implement("info", new InfoTool(bundle, registry, info, tv));
        registry.implement("snapshot", new SnapshotTool(tv));
        registry.implement("list_apps", new AppTools.ListApps(tv));
        registry.implement("launch", new AppTools.Launch(tv));
        registry.implement("open_link", new LinkTool(tv));
        registry.implement("back", new NavTools.Back(tv));
        registry.implement("home", new NavTools.Home(tv));
        registry.implement("wait_for", new WaitTool(tv));
        registry.implement("focus", new FocusTools.Focus(tv));
        registry.implement("select", new FocusTools.Select(tv));
        if (tv.platform.hasKeys()) {
            registry.implement("key", new KeyTool(tv));
            registry.implement("media", new MediaTool(tv));
            registry.implement("volume", new VolumeTool(tv));
        }
        if (tv.platform.hasScreenshots()) registry.implement("screenshot", new ScreenshotTool(tv));
        registry.implement("type", new TypeTool(tv));
        tv.platform.start();
        return registry;
    }

    public static McpServer mcpServer(Bundle bundle, String serverVersion, Supplier<DeviceInfo> info, Device device,
            Platform.Factory platform, Log log) {
        return new McpServer(bundle, serverVersion, tools(bundle, info, device, platform, log), log);
    }
}
