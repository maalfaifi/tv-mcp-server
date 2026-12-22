package app.androidtv.mcpserver.android.legacy;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.widget.Toast;

import app.androidtv.mcpserver.android.AndroidLog;
import app.androidtv.mcpserver.android.MainActivity;
import app.androidtv.mcpserver.android.McpServerService;
import app.androidtv.mcpserver.core.legacy.FullAccessSetup;
import app.androidtv.mcpserver.core.legacy.adb.LocalAdbLink;

/**
 * Runs {@link FullAccessSetup} ("Allow full access") on its own thread in the server's process and keeps its
 * progress and result for the server's screen. Only {@link MainActivity}'s button starts it, after the owner
 * confirms; nothing reachable from MCP or the relay calls it. While it runs a screen wake lock keeps the
 * screensaver away, since the "Allow USB debugging?" prompt would open under it.
 */
public final class FullAccessRunner {
    /** What the screen shows. */
    public static final class State {
        public final boolean running;
        /** The latest progress line, or the result's message. */
        public final String text;
        /** Null while running or before the first run. */
        public final FullAccessSetup.Result result;

        State(boolean running, String text, FullAccessSetup.Result result) {
            this.running = running;
            this.text = text;
            this.result = result;
        }
    }

    private static final long WAKE_MS = FullAccessSetup.OVERALL_MS + 15_000;
    private static FullAccessSetup current;
    private static volatile State state = new State(false, null, null);

    private FullAccessRunner() {}

    public static State state() {
        return state;
    }

    /** Starts a run unless one is running; false with a reason in {@link #state} when it cannot start. */
    public static synchronized boolean start(Context context) {
        if (current != null) return false;
        final Context app = context.getApplicationContext();
        final LocalAdbLink link = McpServerService.localAdb();
        if (link == null) {
            state = new State(false, "Start the server first.", null);
            return false;
        }
        final FullAccessSetup setup = new FullAccessSetup(new AndroidFullAccessDevice(app), link, link::fingerprint,
                (step, text) -> state = new State(true, text, null));
        current = setup;
        state = new State(true, "Starting…", null);
        Thread t = new Thread(() -> run(app, setup), "tvmcp-full-access");
        t.setDaemon(true);
        t.start();
        return true;
    }

    /** Stops a running setup at its next look or wait. */
    public static synchronized void cancel() {
        if (current != null) current.cancel();
    }

    public static synchronized boolean running() {
        return current != null;
    }

    private static void run(Context app, FullAccessSetup setup) {
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        @SuppressWarnings("deprecation")
        PowerManager.WakeLock wake = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP, "tvmcp:full-access");
        wake.acquire(WAKE_MS);
        FullAccessSetup.Result r;
        try {
            r = setup.run();
        } finally {
            if (wake.isHeld()) wake.release();
        }
        // Server-authored text only (labels, package names, fingerprints; never other screen text).
        android.util.Log.i(AndroidLog.TAG, "full access: " + r.outcome + " at " + r.step + ": " + r.message);
        final String message = r.message;
        if (r.outcome == FullAccessSetup.Outcome.PROMPT_LEFT_TO_USER) {
            // The prompt stays in front: say it there, the server's screen shows it again later.
            new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(app, "AskRemote: " + message,
                    Toast.LENGTH_LONG).show());
        }
        synchronized (FullAccessRunner.class) {
            state = new State(false, message, r);
            current = null;
        }
    }
}
