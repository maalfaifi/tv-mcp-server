package app.tvpilot.daemon.core;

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

    /** True while the TVPilot AccessibilityService is connected. */
    boolean accessibility();

    /** The current screen, or null when the accessibility service is not connected. */
    UiScreen capture();

    /** Monotonic clock (ms) shared with {@link #lastChangeMs()}. */
    long uptimeMs();

    /** When accessibility events last reported a screen change, on the {@link #uptimeMs()} clock. */
    long lastChangeMs();

    /** Foreground package from accessibility events, or null if unknown. */
    String foregroundPackage();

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
     * Performs an accessibility action ({@link UiNode#ACT_FOCUS} or {@link UiNode#ACT_CLICK}) on the node with this
     * source id in this window. False if the node is gone, the action is refused, or the service is off.
     */
    boolean nodeAction(int windowId, String nodeId, int action);
}
