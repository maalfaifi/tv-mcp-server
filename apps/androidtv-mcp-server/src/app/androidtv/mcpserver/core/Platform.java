package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.List;

/**
 * What the server can do on this TV beyond reading the screen. Tools depend only on this, never on how it is done:
 * they take a capability once per call (so a call never mixes two ways) and turn what it throws into their error with
 * {@link #failure}. The safety floor runs in the tools before any send, so it is the same on every platform.
 */
public interface Platform {
    /** Builds the platform for a server; called once, by {@link TvState}'s constructor. */
    interface Factory {
        Platform create(ScreenReader screen, ActionGate gate, Log log);
    }

    /** What a platform may lack; {@link #why} words the reason. */
    enum Gap {
        /** tv_screenshot. */
        SCREENSHOT,
        /** The screenshot asked for along with a snapshot or an action (not an error). */
        ATTACHED_SCREENSHOT,
        PLAYBACK_STATE,
        SEEKING,
        KEYBOARD
    }

    /** What works at this moment, for tv_info. */
    final class Status {
        /** The wire capability local_adb. */
        public final boolean localAdb;
        public final boolean screenshots;
        public final boolean playbackState;
        public final boolean keyboard;
        /** Server-authored: how it works now, and the setup steps left to the user. */
        public final List<String> lines;

        public Status(boolean localAdb, boolean screenshots, boolean playbackState, boolean keyboard,
                List<String> lines) {
            this.localAdb = localAdb;
            this.screenshots = screenshots;
            this.playbackState = playbackState;
            this.keyboard = keyboard;
            this.lines = lines;
        }
    }

    Keys keys();

    Media media();

    Volume volume();

    Screenshots screenshots();

    Keyboard keyboard();

    /** Whether this build has key presses at all, whatever works now. */
    boolean hasKeys();

    /** Whether this build has screenshots at all, whatever works now. */
    boolean hasScreenshots();

    /** Once, when the server starts: finishes in the background what a crash interrupted. Never blocks. */
    void start();

    /** What works now. Asking also starts, in the background, whatever would make more work. Never blocks. */
    Status status();

    /** Server-authored: why gap cannot be filled now. */
    String why(Gap gap);

    /**
     * The one error for what this platform cannot do: what, why (or null), whether earlier steps of the call went
     * through, and what the user can do about it.
     */
    ToolResult unsupported(String what, String why, boolean committed);

    /**
     * Maps what a capability threw while doing what (e.g. "the key") to the tool failure; committedBefore: earlier
     * sends of this call went through.
     */
    ToolFailure failure(IOException e, String what, boolean committedBefore);

    /** Like {@link #failure} for a read with no side effect (what: e.g. "the screen capture"). */
    ToolResult readFailure(IOException e, String what);
}
