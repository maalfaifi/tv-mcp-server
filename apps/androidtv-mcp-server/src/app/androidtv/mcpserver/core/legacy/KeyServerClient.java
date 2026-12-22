package app.androidtv.mcpserver.core.legacy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import app.androidtv.mcpserver.core.Keys;
import app.androidtv.mcpserver.core.legacy.adb.AdbException;

/**
 * Sends keys through the server's long-lived injector ({@code app.androidtv.mcpserver.shell.legacy.KeyServer}, started in
 * the shell user's context over the local ADB link), falling back to one {@code input keyevent} command per
 * call when the injector cannot start. Starting costs one app_process launch (about 0.7 s on the MiTV), once;
 * after that a key takes milliseconds. Calls are serialized (tv_key runs one action at a time anyway).
 */
public final class KeyServerClient implements Keys {
    static final long START_TIMEOUT_MS = 8000;
    static final long KEY_TIMEOUT_MS = 10_000;
    /** After a failed start, use the fallback for this long before trying again. */
    static final long RETRY_START_MS = 60_000;

    private final LocalAdb adb;
    private final String apkPath;
    private final Keys fallback;
    private LocalAdb.Pipe pipe;
    private long noServerUntilMs;
    private final StringBuilder pending = new StringBuilder();
    /** How the last key went: "server" or "input" (for tests and logs). */
    volatile String lastPath;

    public KeyServerClient(LocalAdb adb, String apkPath, Keys fallback) {
        this.adb = adb;
        this.apkPath = apkPath;
        this.fallback = fallback;
    }

    /** android.view.InputDevice sources. */
    static final int SOURCE_KEYBOARD = 0x101;
    static final int SOURCE_DPAD = 0x201;

    /**
     * The input source a key is injected with: the D-pad's keys (arrows 19-22, CENTER 23) come from a D-pad, as a
     * remote's do; every other key from a keyboard. On the MiTV (Android 10) a keyboard-source DOWN in a focused
     * text field (MovieBoxPro's search) is swallowed, while the same key from a D-pad, or from {@code input
     * keyevent} (source 0 there), moves focus out of the field.
     */
    static int source(int keycode) {
        return keycode >= 19 && keycode <= 23 ? SOURCE_DPAD : SOURCE_KEYBOARD;
    }

    static String service(String apkPath) {
        return "exec:CLASSPATH=" + apkPath + " app_process / app.androidtv.mcpserver.shell.legacy.KeyServer";
    }

    @Override
    public synchronized void send(int keycode, int times, boolean longPress) throws IOException {
        LocalAdb.Pipe p = server();
        if (p == null) {
            lastPath = "input";
            fallback.send(keycode, times, longPress);
            return;
        }
        lastPath = "server";
        try {
            p.write(("key " + keycode + " " + times + " " + (longPress ? 1 : 0) + " " + source(keycode) + "\n")
                    .getBytes(StandardCharsets.UTF_8), KEY_TIMEOUT_MS);
        } catch (IOException e) {
            // One WRTE message carries the whole line and the helper acts only on a complete line, so a failed
            // write means nothing was pressed.
            stop();
            throw new AdbException("the key injector went away", false, false);
        }
        String reply;
        try {
            reply = line(p, KEY_TIMEOUT_MS + (longPress ? 2000 : 0));
        } catch (IOException e) {
            stop();
            throw new AdbException("no answer from the key injector", true, e instanceof AdbException && ((AdbException) e).timedOut);
        }
        if (reply == null) {
            stop();
            throw new AdbException("the key injector exited", true, false);
        }
        if (!"ok".equals(reply)) throw new AdbException("the key injector refused the key", true, false);
    }

    @Override
    public boolean dpad() {
        return true;
    }

    /**
     * Sends a transport control to pkg's media session through the helper (cmd as tv_media names it, arg in ms).
     * Returns the helper's answer ("ok", "error no-session", "error no-seek", ...), or null when the helper is not
     * running (nothing was sent). Throws like {@link #send} when the helper fails midway.
     */
    public synchronized String media(String pkg, String cmd, long argMs) throws IOException {
        if (!pkg.matches("[A-Za-z0-9._]+") || !cmd.matches("[a-z_]+")) throw new IllegalArgumentException("bad media command");
        LocalAdb.Pipe p = server();
        if (p == null) return null;
        lastPath = "server";
        try {
            p.write(("media " + pkg + " " + cmd + " " + argMs + "\n").getBytes(StandardCharsets.UTF_8), KEY_TIMEOUT_MS);
        } catch (IOException e) {
            stop();
            throw new AdbException("the helper went away", false, false);
        }
        String reply;
        try {
            reply = line(p, KEY_TIMEOUT_MS);
        } catch (IOException e) {
            stop();
            throw new AdbException("no answer from the helper", true, e instanceof AdbException && ((AdbException) e).timedOut);
        }
        if (reply == null) {
            stop();
            throw new AdbException("the helper exited", true, false);
        }
        return reply;
    }

    /** The running injector, starting it if needed; null means use the fallback now. */
    private LocalAdb.Pipe server() throws IOException {
        if (pipe != null && !pipe.isClosed()) return pipe;
        pipe = null;
        if (apkPath == null || nowMs() < noServerUntilMs) return null;
        LocalAdb.Pipe p;
        try {
            p = adb.open(service(apkPath), START_TIMEOUT_MS); // NotConnected propagates
        } catch (AdbException e) {
            noServerUntilMs = nowMs() + RETRY_START_MS;
            return null;
        }
        try {
            // Vendor builds print debug lines first (this TV: "Init wrapper sys mutex ..."): skip to "ready".
            long deadline = nowMs() + START_TIMEOUT_MS;
            while (true) {
                long left = deadline - nowMs();
                String l = left > 0 ? line(p, left) : null;
                if (l == null || l.startsWith("error")) break;
                if ("ready".equals(l)) {
                    pipe = p;
                    return p;
                }
            }
        } catch (IOException e) {
            // fall through to the fallback
        }
        p.close();
        pending.setLength(0);
        noServerUntilMs = nowMs() + RETRY_START_MS;
        return null;
    }

    private void stop() {
        if (pipe != null) pipe.close();
        pipe = null;
        pending.setLength(0);
    }

    /** Monotonic milliseconds for deadlines and back-offs (wall-clock changes must not stretch or skip them). */
    private static long nowMs() {
        return System.nanoTime() / 1_000_000;
    }

    /** Next line without its newline, or null at the end of the stream. */
    private String line(LocalAdb.Pipe p, long timeoutMs) throws IOException {
        long deadline = nowMs() + timeoutMs;
        byte[] buf = new byte[256];
        while (true) {
            int nl = pending.indexOf("\n");
            if (nl >= 0) {
                String l = pending.substring(0, nl).trim();
                pending.delete(0, nl + 1);
                return l;
            }
            long left = deadline - nowMs();
            if (left <= 0) throw new AdbException("timed out", true, true);
            int n = p.read(buf, 0, buf.length, left);
            if (n < 0) return null;
            pending.append(new String(buf, 0, n, StandardCharsets.US_ASCII));
        }
    }

    /** Stops the injector (the helper exits at end of input). */
    public synchronized void close() {
        stop();
    }
}
