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
     * Performs an accessibility action ({@link UiNode#ACT_FOCUS}, {@link UiNode#ACT_CLICK} or
     * {@link UiNode#ACT_SCROLL_FORWARD}, the last only for "Allow full access") on the node with this
     * source id in this window. False if the node is gone, the action is refused, or the service is off.
     */
    boolean nodeAction(int windowId, String nodeId, int action);

    /**
     * ACTION_SET_TEXT with this text on the node with this source id in this window. False if the node is gone,
     * refuses, or the service is off. The text is never logged.
     */
    default boolean setText(int windowId, String nodeId, String text) {
        return false;
    }

    /** The server IME's input-method id ("pkg/.Class"), or null when this build has none. */
    default String imeId() {
        return null;
    }

    /**
     * Tells the server IME whether tv_type is using it. Unarmed, the IME switches itself away to another input
     * method as soon as a field starts input (it has no keys: a user left on it after a crash or a failed switch
     * back gets their keyboard back without anything else's help).
     */
    default void imeArm(boolean armed) {}

    /** True when the server IME is attached to an input field, with input started at or after sinceMs (uptime). */
    default boolean imeAttached(long sinceMs) {
        return false;
    }

    /** The editor the server IME is attached to, as its EditorInfo describes it. */
    final class ImeEditor {
        /** android.text.InputType bits. */
        public final int inputType;
        /** The editor's app package, or null if it did not say. */
        public final String packageName;

        public ImeEditor(int inputType, String packageName) {
            this.inputType = inputType;
            this.packageName = packageName;
        }

        /** Why the IME must not type here (a password or PIN editor, another app's editor), or null. */
        public String refusal(String expectedPackage) {
            if (UiNode.isPasswordInputType(inputType)) return "password";
            if (packageName == null || !packageName.equals(expectedPackage)) return "package";
            return null;
        }
    }

    /** The editor the server IME is attached to, or null when none. */
    default ImeEditor imeEditor() {
        return null;
    }

    /**
     * Commits text through the server IME into the attached field: append = at the end, else replacing all of
     * it. False when no field is attached, or when the attached editor is a password/PIN editor or belongs to
     * another package than expectedPackage (the IME checks that itself too). The text is never logged.
     */
    default boolean imeCommit(String text, boolean append, String expectedPackage) {
        return false;
    }

    /**
     * The attached field's editor action (search, go, done...), or ENTER when it has none. False if none is
     * attached, or the attached editor is refused as for {@link #imeCommit}.
     */
    default boolean imeSubmit(String expectedPackage) {
        return false;
    }
}
