package app.androidtv.mcpserver.core;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.androidtv.mcpserver.core.legacy.FakeLocalAdb;

/**
 * A fake TV backed by the real node dumps in tests/fixtures (path in -Dtvmcp.fixtures): launching an app or
 * opening a link shows that app's recorded screen, BACK pops, HOME shows the launcher. Time is simulated, so
 * settling and waiting run instantly.
 */
public final class FakeTv implements Device {
    static final String LAUNCHER = "com.google.android.tvlauncher";
    static final List<App> APPS = Arrays.asList(
            new App("com.google.android.youtube.tv", "YouTube", true),
            new App("com.netflix.ninja", "Netflix", true),
            new App("com.amazon.amazonvideo.livingroom", "Prime Video", false),
            new App("com.mitv.tvhome.mitvplus", "Xiaomi TV+", true),
            new App("com.google.android.youtube.tvmusic", "YouTube Music", true),
            new App("com.shadeed.hktvplus", "HK Tv+", false));
    private static final Map<String, String> SCREEN_OF = new HashMap<>();

    static {
        SCREEN_OF.put("com.google.android.youtube.tv", "youtube");
        SCREEN_OF.put("com.netflix.ninja", "netflix");
        SCREEN_OF.put("com.amazon.amazonvideo.livingroom", "prime");
        SCREEN_OF.put("com.mitv.tvhome.mitvplus", "tvplus_menu");
        SCREEN_OF.put("com.google.android.youtube.tvmusic", "youtubemusic");
        SCREEN_OF.put("com.android.tv.settings", "settings");
    }

    boolean accessibility = true;
    /** The server's local ADB link on this fake TV. */
    public final FakeLocalAdb adb = new FakeLocalAdb();
    public final FakeCodec codec = new FakeCodec();

    {
        // Screen captures: Netflix is a secure window (no data), Xiaomi TV+ plays live video (black).
        adb.output = service -> {
            if (service.equals("exec:dumpsys media_session")) return FakeLocalAdb.utf8(this.mediaDump);
            if (service.equals("exec:dumpsys audio")) return FakeLocalAdb.utf8(this.audioDump);
            if (!service.startsWith("exec:screencap")) return new byte[0];
            if ("netflix".equals(this.current)) return new byte[0];
            return FakeCodec.raw(192, 108, this.current.startsWith("tvplus"));
        };
    }
    /** What dumpsys media_session / audio print on this TV (tests set real dumps). */
    String mediaDump = "";
    String audioDump = "";
    boolean glow;
    @Override public void setGlow(boolean on) { glow = on; }

    long now = 1_000_000;
    long lastChange = now;
    final Deque<String> stack = new ArrayDeque<>();
    String current = "launcher";
    final Map<String, UiScreen> cache = new HashMap<>();

    static UiScreen load(String name) {
        return Dumps.load(name);
    }

    public void show(String name) {
        if (!name.equals(current)) stack.push(current);
        current = name;
        lastChange = now;
    }

    @Override public boolean accessibility() { return accessibility; }

    @Override
    public UiScreen capture() {
        if (!accessibility) return null;
        return cache.computeIfAbsent(current, FakeTv::load);
    }

    @Override public long uptimeMs() { return now; }
    @Override public long lastChangeMs() { return lastChange; }

    @Override
    public String foregroundPackage() {
        return accessibility ? capture().eventPackage : null;
    }

    /** The server's package while its own screen is in front (tests set it), else null. */
    String ownScreen;

    @Override
    public String ownScreen() {
        return ownScreen;
    }

    /** Runs on every sleep (tests that act while a tool waits, e.g. cancel it). */
    Runnable onSleep;

    @Override
    public void sleep(long ms) {
        now += ms;
        if (onSleep != null) onSleep.run();
    }
    @Override public List<App> launcherApps() { return APPS; }

    @Override
    public String appLabel(String pkg) {
        if (LAUNCHER.equals(pkg)) return "Android TV Home";
        for (App a : APPS) if (a.packageName.equals(pkg)) return a.label;
        return null;
    }

    @Override public String launcherPackage() { return LAUNCHER; }

    /** Package uids (dumpsys audio lists players by uid); -1 for others. */
    final Map<String, Integer> uids = new HashMap<>();

    @Override
    public int uidOf(String pkg) {
        return uids.getOrDefault(pkg, -1);
    }

    @Override
    public boolean launch(String pkg) {
        String s = SCREEN_OF.get(pkg);
        if (s == null) return false;
        show(s);
        return true;
    }

    /** The app that opens youtube.com links (another one installed since a confirmation, in a test). */
    String youtubeHandler = "com.google.android.youtube.tv";

    @Override
    public String resolveLink(String uri, String pkg) {
        String handler = uri.contains("youtube.com") ? youtubeHandler
                : uri.contains("netflix.com") ? "com.netflix.ninja"
                : uri.startsWith("settings:") ? "com.android.tv.settings" : null;
        return pkg != null && !pkg.equals(handler) ? null : handler;
    }

    @Override
    public void openLink(String uri, String handler) {
        opened.add(uri);
        show(SCREEN_OF.get(handler));
    }

    /** What nodeAction answers (the screen never changes either way). */
    boolean acceptNodeActions;
    /** Runs after every node action (what the app does with it). */
    java.util.function.Consumer<String> onNodeAction = action -> {};
    /** Node actions performed: "focus|click windowId nodeId". The recorded screens never change on them. */
    final java.util.List<String> nodeActions = new java.util.ArrayList<>();

    @Override
    public boolean nodeAction(int windowId, String nodeId, int action) {
        String done = (action == UiNode.ACT_CLICK ? "click " : "focus ") + windowId + " " + nodeId;
        nodeActions.add(done);
        onNodeAction.accept(done);
        return acceptNodeActions; // false: like Google TV, which ignores ACTION_FOCUS on its cards
    }

    /** The recorded fields keep their text. */
    @Override
    public boolean setText(int windowId, String nodeId, String text) {
        return acceptNodeActions;
    }

    /** Runs inside the next global action (while that action holds the one-action gate), then clears. */
    Runnable duringGlobalAction;
    /** Links opened. */
    final java.util.List<String> opened = new java.util.ArrayList<>();

    @Override
    public boolean globalAction(String which) {
        Runnable during = duringGlobalAction;
        duringGlobalAction = null;
        if (during != null) during.run();
        if ("home".equals(which)) {
            show("launcher");
        } else if (!stack.isEmpty()) {
            current = stack.pop();
            lastChange = now;
        }
        return true;
    }
}
