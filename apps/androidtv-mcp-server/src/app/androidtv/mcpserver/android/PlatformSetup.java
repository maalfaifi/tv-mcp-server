package app.androidtv.mcpserver.android;

import android.content.Context;

/**
 * An optional setup the owner can do by hand so that the platform does more. It owns its text and its state;
 * {@link MainActivity} only shows them. Never reachable from MCP or the relay.
 */
public interface PlatformSetup {
    /** For the server's status line, or null while the server is stopped. */
    String status();

    /** The server's screen comes to the front. */
    void visit();

    /** Once a second while it is in front: picks up what the owner did, or an earlier setup. */
    void refresh(Context context);

    /** Whether this TV has it at all. */
    boolean offered();

    /** Its name: the button that opens its page, and the page's title. */
    String title();

    /** What it is for and what is left to do by hand, or that it is done. */
    String explanation(Context context);

    /** The button that opens the Settings page for the next step. */
    String openAction(Context context);

    /** Opens that page. Returns what to tell the owner when it could not, else null. */
    String open(Context context);
}
