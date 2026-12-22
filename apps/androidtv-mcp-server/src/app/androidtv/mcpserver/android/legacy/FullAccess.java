package app.androidtv.mcpserver.android.legacy;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.Toast;

import app.androidtv.mcpserver.android.AndroidLog;
import app.androidtv.mcpserver.android.PlatformSetup;
import app.androidtv.mcpserver.android.TvAccessibilityService;
import app.androidtv.mcpserver.core.legacy.FullAccessSetup;
import app.androidtv.mcpserver.core.legacy.LocalAdb;
import app.androidtv.mcpserver.core.legacy.adb.LocalAdbLink;

/**
 * "Allow full access": runs {@link FullAccessSetup} on its own thread in the server's process and keeps its progress
 * and result for the server's screen. Only that screen's button starts it, after the owner confirms; nothing
 * reachable from MCP or the relay calls it. While it runs a screen wake lock keeps the screensaver away, since the
 * "Allow USB debugging?" prompt would open under it.
 */
public final class FullAccess implements PlatformSetup {
    private static final long WAKE_MS = FullAccessSetup.OVERALL_MS + 15_000;

    /** The running server's link, or null while it is stopped. */
    private volatile LocalAdbLink link;
    private FullAccessSetup current;
    /** The latest progress line, or the last result's message. */
    private volatile String progress;

    /** The link to set up; null when the server stops. */
    public void use(LocalAdbLink link) {
        this.link = link;
    }

    @Override
    public String status() {
        LocalAdbLink l = link;
        return l == null ? null : "Local ADB (keys, screenshots): " + l.status().state;
    }

    @Override
    public boolean needed() {
        LocalAdbLink l = link;
        if (l == null) return true;
        LocalAdb.Status s = l.status();
        return !s.connected() && !LocalAdb.CONNECTING.equals(s.state);
    }

    /**
     * Full access granted earlier: the link connects lazily, so connect it (else the button shows wrongly). Only when
     * USB debugging is on, so this never brings up a prompt the user did not start.
     */
    @Override
    public boolean resume(Context context) {
        LocalAdbLink l = link;
        if (l == null || Settings.Global.getInt(context.getContentResolver(), Settings.Global.ADB_ENABLED, 0) != 1) {
            return false;
        }
        l.connectInBackground();
        return true;
    }

    @Override
    public String action() {
        return "Allow full access";
    }

    @Override
    public String question() {
        return "Allow full access?";
    }

    @Override
    public String explanation() {
        return "Turns on Developer options and USB debugging so the server can use the TV's own ADB: all keys, "
                + "screenshots, playback. Turn off any time in Settings → Device Preferences → Developer options.";
    }

    @Override
    public String runningTitle() {
        return "Setting up full access";
    }

    @Override
    public String blocked() {
        return TvAccessibilityService.get() == null ? FullAccessSetup.BY_HAND_ACCESSIBILITY : null;
    }

    @Override
    public String progress() {
        return progress;
    }

    @Override
    public synchronized void start(Context context) {
        if (current != null) return;
        final Context app = context.getApplicationContext();
        final LocalAdbLink l = link;
        if (l == null) {
            progress = "Start the server first.";
            return;
        }
        final FullAccessSetup setup = new FullAccessSetup(new AndroidFullAccessDevice(app), l, l::fingerprint,
                (step, text) -> progress = text);
        current = setup;
        progress = "Starting…";
        Thread t = new Thread(() -> run(app, setup), "tvmcp-full-access");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public synchronized void cancel() {
        if (current != null) current.cancel();
    }

    @Override
    public synchronized boolean running() {
        return current != null;
    }

    private void run(Context app, FullAccessSetup setup) {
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
        synchronized (this) {
            progress = message;
            current = null;
        }
    }
}
