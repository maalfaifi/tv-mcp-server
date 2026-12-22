package app.androidtv.mcpserver.core.legacy;

import app.androidtv.mcpserver.core.TextInput;

/** The server's own input method. Connected to fields only while it is the TV's active one ({@link ImeSwitch}). */
public interface ServerIme extends TextInput {
    /** Its input-method id ("pkg/.Class"). */
    String id();

    /**
     * Whether tv_type is using it. Unarmed, it switches itself away to another input method as soon as a field starts
     * input: it has no keys, so a user left on it after a crash or a failed switch back gets their keyboard back
     * without anything else's help. Armed, only input started since then counts as {@link #attached}.
     */
    void arm(boolean on);
}
