package app.tvpilot.daemon.core;

import java.util.function.Supplier;

/** Wires the tools this build implements. Android and the tests both build the server through here. */
public final class Daemon {
    private Daemon() {}

    public static ToolRegistry tools(Bundle bundle, Supplier<DeviceInfo> device) {
        ToolRegistry registry = new ToolRegistry(bundle.tools);
        registry.implement("tv_guide", new GuideTool(bundle));
        registry.implement("tv_info", new InfoTool(bundle, registry, device));
        return registry;
    }

    public static McpServer mcpServer(Bundle bundle, String daemonVersion, Supplier<DeviceInfo> device, Log log) {
        return new McpServer(bundle, daemonVersion, tools(bundle, device), log);
    }
}
