package app.androidtv.mcpserver.android;

import android.content.Context;

/**
 * An optional setup the owner can run from the server's own screen so that the platform does more. It owns its text
 * and its state; {@link MainActivity} only shows them. Never reachable from MCP or the relay.
 */
public interface PlatformSetup {
    /** For the server's status line, or null while the server is stopped. */
    String status();

    /** Whether there is something left to set up. */
    boolean needed();

    /**
     * Makes an earlier setup work again, once per visit to the screen. Never brings up a prompt. False when it could
     * not be tried yet.
     */
    boolean resume(Context context);

    /** The button that offers the setup. */
    String action();

    String question();

    /** What it changes and how to undo it, shown before it starts. */
    String explanation();

    String runningTitle();

    /** Why it cannot run now and what to do first, or null. */
    String blocked();

    /** Runs it in the background, after the owner confirmed. */
    void start(Context context);

    /** Stops a run at its next step. */
    void cancel();

    boolean running();

    /** The latest progress while running, then how the run ended; null before the first run. */
    String progress();
}
