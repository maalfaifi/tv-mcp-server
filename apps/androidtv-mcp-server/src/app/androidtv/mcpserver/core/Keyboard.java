package app.androidtv.mcpserver.core;

import java.io.IOException;

/** Typing as a keyboard does, for fields that refuse accessibility set-text, and submitting them (tv_type). */
public interface Keyboard extends TextInput {
    /** Whether {@link #activate} can work now. */
    boolean available();

    /**
     * Gets ready to connect to the field with input focus; throws {@link Refusal} when the platform has no keyboard.
     * {@link #restore} always follows, also after a failure.
     */
    void activate() throws IOException;

    /** Gives the user's own keyboard back; false if that failed. */
    boolean restore();

    /** Gives it back if a crash kept that from happening; false if there was nothing to do or it failed. */
    boolean recover();
}
