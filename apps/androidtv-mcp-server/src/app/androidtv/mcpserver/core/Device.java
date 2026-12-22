package app.androidtv.mcpserver.core;

import java.util.List;

/**
 * What the tools need from the TV. Android implements it with the AccessibilityService and PackageManager;
 * tests implement it with recorded node dumps. Every method may be called from any tool thread.
 */
public interface Device {
    /** One launcher app. */
    final class App {
        public final String packageName;
        /** UNTRUSTED. */
        public final String label;
        public final boolean system;

        public App(String packageName, String label, boolean system) {
            this.packageName = packageName;
            this.label = label;
            this.system = system;
        }
    }

    /** True while the server's AccessibilityService is connected. */
    boolean accessibility();

    /** Shows or hides the glow at the screen's edges ({@link ActivityGlow}). Returns at once; never takes input. */
    default void setGlow(boolean on) {}

    /** The current screen, or null when the accessibility service is not connected. */
    UiScreen capture();

    /** Monotonic clock (ms) shared with {@link #lastChangeMs()}. */
    long uptimeMs();

    /** The TV's SystemClock.elapsedRealtime() (ms, deep sleep included): PlaybackState's clock. */
    default long elapsedRealtimeMs() {
        return uptimeMs();
    }

    /** When accessibility events last reported a screen change, on the {@link #uptimeMs()} clock. */
    long lastChangeMs();

    /** Foreground package from accessibility events, or null if unknown. */
    String foregroundPackage();

    /** The server's own package, or null if unknown. */
    default String ownPackage() {
        return null;
    }

    /**
     * The server's own package while its own screen is in front, else null. Its windows and events are never
     * captured, so this is the only way to know ({@link OwnScreen}).
     */
    default String ownScreen() {
        return null;
    }

    /** The package's Linux uid (its players appear under it in dumpsys audio), or -1 if unknown. */
    default int uidOf(String pkg) {
        return -1;
    }

    void sleep(long ms) throws InterruptedException;

    /** Apps in the TV launcher (LEANBACK_LAUNCHER and LAUNCHER), preinstalled ones included, own app excluded. */
    List<App> launcherApps();

    /** Launcher label of a package (UNTRUSTED), or null. */
    String appLabel(String packageName);

    /** The home launcher package, or null. */
    String launcherPackage();

    /** Starts the app's launcher activity; false if it has none. */
    boolean launch(String packageName) throws Exception;

    /** The package that would open this VIEW link (restricted to pkg when non-null), or null if none. */
    String resolveLink(String uri, String pkg);

    /** Opens the link in handler. */
    void openLink(String uri, String handler) throws Exception;

    /** performGlobalAction: "back" or "home". False if the service refused or is not connected. */
    boolean globalAction(String which);

    /**
     * Performs an accessibility action ({@link UiNode#ACT_FOCUS}, {@link UiNode#ACT_CLICK} or, on a focused field that
     * advertises it, {@link UiNode#ACT_IME_ENTER}) on the node with this source id in this window. False if the node is
     * gone, the action is refused, or the service is off.
     */
    boolean nodeAction(int windowId, String nodeId, int action);

    /**
     * ACTION_SET_TEXT with this text on the node with this source id in this window. False if the node is gone,
     * refuses, or the service is off. The text is never logged.
     */
    default boolean setText(int windowId, String nodeId, String text) {
        return false;
    }
}
