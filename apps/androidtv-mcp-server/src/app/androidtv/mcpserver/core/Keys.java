package app.androidtv.mcpserver.core;

import java.io.IOException;

/** Remote key presses. */
public interface Keys {
    /**
     * Sends times presses of keycode (or one long press). Throws {@link Refusal} for what the platform
     * cannot do, else link failures; map with {@link Platform#failure}.
     */
    void send(int keycode, int times, boolean longPress) throws IOException;

    /** Whether real D-pad presses (arrows, CENTER) exist; without them tv_select clicks and focus moves by node. */
    boolean dpad();
}
