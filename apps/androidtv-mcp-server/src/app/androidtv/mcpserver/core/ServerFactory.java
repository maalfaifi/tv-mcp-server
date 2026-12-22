package app.androidtv.mcpserver.core;

import java.util.function.Supplier;

import app.androidtv.mcpserver.core.legacy.ImeSwitch;
import app.androidtv.mcpserver.core.legacy.LocalAdb;

/** Wires the tools this build implements. Android and the tests both build the server through here. */
public final class ServerFactory {
    private ServerFactory() {}

    /** What the platform adds beyond the accessibility-backed {@link Device}; every field may be null. */
    public static final class Local {
        /** The server's local ADB link: the ADB path ({@link Backends}). */
        public LocalAdb adb;
        /** Image encoder for screenshots (needs adb). */
        public ScreenCapture.Codec codec;
        /** The server's own APK, which holds the key injector run in the shell user's context (needs adb). */
        public String keyServerApk;
        /** The TV's SystemClock.elapsedRealtime() (PlaybackState's clock); null: the device's uptime clock. */
        public java.util.function.LongSupplier elapsedRealtime;
        /** Private-storage file for the user's input method while the server IME is active (needs adb). */
        public java.io.File imeState;
        /** The accessibility path's keys, media keys and volume (accessibility, AudioManager). */
        public InputBackend input;
        /** Timing logs (still-screen settles); never screen content. */
        public Log log = Log.NONE;
    }

    /** How long the start-up keyboard recovery waits for the local ADB link. */
    static final long IME_RECOVERY_WAIT_MS = 120_000;

    /**
     * At start: if a crash left the server keyboard active (its state file is still there), connect the local
     * ADB link (silently: its key was authorized, typing used it) and switch the user's keyboard back as soon as
     * it is up and no action runs. Never waits on the user: stops if the TV asks to allow the key.
     */
    static void recoverImeAtStart(TvState tv, ImeSwitch ime, long maxWaitMs) throws InterruptedException {
        if (ime == null || tv.adb == null || !ime.interrupted()) return;
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(maxWaitMs);
        while (System.nanoTime() - deadline < 0) {
            tv.adb.connectInBackground();
            LocalAdb.Status st = tv.adb.status();
            if (st.connected() && tv.whenIdle(ime::recover)) return;
            if (LocalAdb.WAITING_FOR_USER.equals(st.state) || LocalAdb.UNAUTHORIZED.equals(st.state)) return;
            Thread.sleep(1000);
        }
    }

    public static ToolRegistry tools(Bundle bundle, Supplier<DeviceInfo> info, Device device) {
        return tools(bundle, info, device, new Local());
    }

    public static ToolRegistry tools(Bundle bundle, Supplier<DeviceInfo> info, Device device, Local local) {
        String imeId = device.imeId();
        ImeSwitch ime = local.adb != null && imeId != null ? new ImeSwitch(local.adb, imeId, local.imeState) : null;
        TvState tv = new TvState(device, local, ime);
        tv.log = local.log;
        ToolRegistry registry = new ToolRegistry(bundle.tools);
        TaskTools tasks = new TaskTools(device, local.elapsedRealtime != null ? local.elapsedRealtime : device::uptimeMs);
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
        if (local.adb != null || local.input != null) {
            tv.keys = true;
            registry.implement("key", new KeyTool(tv));
            registry.implement("media", new MediaTool(tv));
            registry.implement("volume", new VolumeTool(tv));
        }
        if (tv.paths.hasScreenshots()) registry.implement("screenshot", new ScreenshotTool(tv));
        if (ime != null && ime.interrupted()) {
            Thread t = new Thread(() -> {
                try {
                    recoverImeAtStart(tv, ime, IME_RECOVERY_WAIT_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, "tvmcp-ime-recover");
            t.setDaemon(true);
            t.start();
        }
        registry.implement("type", new TypeTool(tv));
        return registry;
    }

    public static McpServer mcpServer(Bundle bundle, String serverVersion, Supplier<DeviceInfo> info, Device device, Log log) {
        return mcpServer(bundle, serverVersion, info, device, new Local(), log);
    }

    public static McpServer mcpServer(Bundle bundle, String serverVersion, Supplier<DeviceInfo> info, Device device,
            Local local, Log log) {
        if (local.log == Log.NONE) local.log = log;
        return new McpServer(bundle, serverVersion, tools(bundle, info, device, local), log);
    }
}
