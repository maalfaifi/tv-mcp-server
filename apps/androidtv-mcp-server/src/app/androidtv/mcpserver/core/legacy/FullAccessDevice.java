package app.androidtv.mcpserver.core.legacy;

import app.androidtv.mcpserver.core.UiScreen;

/**
 * What {@link FullAccessSetup} needs from the TV: read the screen, click and scroll nodes, open Settings pages,
 * read two global settings. Implemented in the Android layer with the server's AccessibilityService; tests use a
 * scripted fake. Text it returns is UNTRUSTED screen data, only ever compared with known labels.
 */
public interface FullAccessDevice {
    /** A Settings page to open with its intent. */
    enum Page {
        /** Settings.ACTION_DEVICE_INFO_SETTINGS (About). */
        DEVICE_INFO,
        /** Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS (Developer options). */
        DEVELOPMENT,
        /** Settings.ACTION_SETTINGS (the main list). */
        SETTINGS
    }

    /** True while the server's AccessibilityService is connected. */
    boolean accessibility();

    /** The interactive windows (the server's own excluded), or null when accessibility is off. */
    UiScreen capture();

    /** ACTION_CLICK on the node with this source id in this window; false if gone or refused. */
    boolean click(int windowId, String nodeId);

    /** ACTION_SCROLL_FORWARD on the node; false if gone or refused (the end of the list). */
    boolean scrollForward(int windowId, String nodeId);

    /**
     * Starts the page in a new task. Returns the package that handles it (the Settings app to expect on
     * screen), or null when nothing handles the intent.
     */
    String open(Page page);

    /** Settings.Global.DEVELOPMENT_SETTINGS_ENABLED == 1. */
    boolean developerOptionsEnabled();

    /** Settings.Global.ADB_ENABLED == 1. */
    boolean adbEnabled();

    /** Build.DISPLAY, the text the About page shows under Build; null if unknown. */
    String buildDisplay();

    /** Brings the server's own screen back to the front. */
    void returnToApp();

    /** Monotonic clock (ms). */
    long uptimeMs();

    void sleep(long ms) throws InterruptedException;
}
