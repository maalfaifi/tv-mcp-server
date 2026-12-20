package app.androidtv.mcpserver.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

import app.androidtv.mcpserver.core.Backends;
import app.androidtv.mcpserver.core.Json;
import app.androidtv.mcpserver.core.UiJson;
import app.androidtv.mcpserver.core.UiScreen;
import app.androidtv.mcpserver.core.relay.RelayLink;

/**
 * Debug only: writes the plain node model of the current screen as JSON to files/dumps/&lt;name&gt;.json, for
 * test fixtures. Guarded by android.permission.DUMP in the manifest, which adb's shell holds and ordinary apps
 * cannot get. Sensitive field text is already masked by {@link NodeCapture}.
 *
 * <pre>
 * adb shell am broadcast -n app.androidtv.mcpserver/.android.DumpReceiver --es name launcher
 * adb shell run-as app.androidtv.mcpserver cat files/dumps/launcher.json   # debug build only
 * </pre>
 *
 * Also a navigation knob for measurements: {@code --es nav_skip accessibility[,predicted]} makes tv_focus and
 * tv_select skip those rungs of the navigator until set back with {@code --es nav_skip none}. Nothing is dumped.
 * Likewise {@code --es type_skip set_text} makes tv_type go straight to the server IME, and {@code ime_submit}
 * makes a set_text submit press ENTER instead of the IME's editor action (both: comma-separated; {@code none}
 * resets). {@code --es input_backend accessibility} makes every call take the accessibility path (as on a TV
 * without USB debugging), {@code adb} always the ADB path, {@code auto} (default) ADB when connected
 * ({@link Backends}).
 *
 * <p>Relay knobs (debuggable builds only): {@code --es relay_url https://…} sets the relay URL override ({@code none}
 * removes it) and restarts the server; {@code --ez relay_pair true}, {@code relay_on}, {@code relay_off},
 * {@code relay_unpair} act like the screen's buttons. The result is the relay status line.
 */
public final class DumpReceiver extends BroadcastReceiver {
    private static final String[] RELAY_KNOBS = {"relay_url", "relay_pair", "relay_on", "relay_off", "relay_unpair"};
    /** Between stopping and starting the server again, as the screen's New token does. */
    private static final long RESTART_DELAY_MS = 500;

    @Override
    public void onReceive(Context context, Intent intent) {
        String skip = intent.getStringExtra("nav_skip");
        if (skip != null) {
            app.androidtv.mcpserver.core.Navigator.debugSkip = "none".equals(skip) ? "" : skip;
            setResultData("navigator skips: " + (skip.isEmpty() || "none".equals(skip) ? "nothing" : skip));
            return;
        }
        String backend = intent.getStringExtra("input_backend");
        if (backend != null) {
            setResultData(Backends.override(backend) ? "input backend: " + backend
                    : "input_backend must be auto, adb or accessibility");
            return;
        }
        String typeSkip = intent.getStringExtra("type_skip");
        if (typeSkip != null) {
            app.androidtv.mcpserver.core.TypeTool.debugSkip = "none".equals(typeSkip) ? "" : typeSkip;
            setResultData("tv_type skips: " + (typeSkip.isEmpty() || "none".equals(typeSkip) ? "nothing" : typeSkip));
            return;
        }
        for (String knob : RELAY_KNOBS) {
            if (intent.hasExtra(knob)) {
                relay(context, intent);
                return;
            }
        }
        String raw = intent.getStringExtra("name");
        final String name = raw == null ? "dump" : raw.replaceAll("[^A-Za-z0-9_-]", "_");
        final File dir = new File(context.getFilesDir(), "dumps");
        final PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                TvAccessibilityService service = TvAccessibilityService.get();
                if (service == null) {
                    pending.setResultData("accessibility service not connected");
                    return;
                }
                long t0 = android.os.SystemClock.uptimeMillis();
                UiScreen screen = NodeCapture.capture(service);
                long ms = android.os.SystemClock.uptimeMillis() - t0;
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("cannot create " + dir);
                File out = new File(dir, name + ".json");
                try (FileOutputStream f = new FileOutputStream(out)) {
                    f.write(Json.write(UiJson.write(screen)).getBytes(StandardCharsets.UTF_8));
                }
                pending.setResultData("wrote files/dumps/" + name + ".json in " + ms + " ms");
            } catch (Exception e) {
                android.util.Log.w(AndroidLog.TAG, "dump failed", e);
                pending.setResultData("dump failed: " + e.getClass().getSimpleName());
            } finally {
                pending.finish();
            }
        }, "tvmcp-dump").start();
    }

    private void relay(Context context, Intent intent) {
        if ((context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0) {
            setResultData("relay knobs need a debuggable build");
            return;
        }
        final PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                String url = intent.getStringExtra("relay_url");
                if (url != null) {
                    McpServerService.relayStore(context).setUrlOverride("none".equals(url) ? null : url);
                    McpServerService.stop(context);
                    Thread.sleep(RESTART_DELAY_MS);
                    McpServerService.start(context);
                    pending.setResultData("relay URL: " + McpServerService.relayUrl(context) + "; server restarting");
                    return;
                }
                RelayLink link = McpServerService.relay();
                if (link == null) {
                    pending.setResultData("no relay link: server stopped or no relay URL");
                    return;
                }
                if (intent.hasExtra("relay_pair")) link.pair();
                else if (intent.hasExtra("relay_on")) link.enable();
                else if (intent.hasExtra("relay_off")) link.disable();
                else link.unpair();
                pending.setResultData("relay: " + link.status().text());
            } catch (Exception e) {
                android.util.Log.w(AndroidLog.TAG, "relay knob failed", e);
                pending.setResultData("relay knob failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            } finally {
                pending.finish();
            }
        }, "tvmcp-relay-knob").start();
    }
}
