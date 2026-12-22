package app.androidtv.mcpserver.core;

import java.io.IOException;

/** The server keyboard (IME) for tv_type. */
public interface Keyboard {
    /** Whether the server keyboard can be switched to now. */
    boolean available();

    /** Makes the server keyboard the active input method; throws {@link Refusal} when the platform has none. */
    void activate() throws IOException;

    /** Switches the user's keyboard back; false if that failed. */
    boolean restore();

    /** Restores the user's keyboard if a crash left the server's active; false if that failed. */
    boolean recover();
}
