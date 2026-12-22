package app.androidtv.mcpserver.core.legacy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import app.androidtv.mcpserver.core.Keys;
import app.androidtv.mcpserver.core.legacy.adb.AdbException;

/** One {@code input keyevent} process per call: every press of a batch in one command. */
final class InputCommand implements Keys {
    static final long TIMEOUT_MS = 10_000;
    private final LocalAdb adb;

    InputCommand(LocalAdb adb) {
        this.adb = adb;
    }

    static String command(int keycode, int times, boolean longPress) {
        StringBuilder sb = new StringBuilder("shell:input keyevent");
        if (longPress) sb.append(" --longpress");
        for (int i = 0; i < times; i++) sb.append(' ').append(keycode);
        return sb.toString();
    }

    /** Throws as {@link LocalAdb#run} does. */
    @Override
    public void send(int keycode, int times, boolean longPress) throws IOException {
        byte[] out = adb.run(command(keycode, times, longPress), TIMEOUT_MS, 64 * 1024);
        String text = new String(out, StandardCharsets.UTF_8);
        if (text.contains("Exception") || text.contains("Error")) {
            throw new AdbException("input keyevent failed", true, false);
        }
    }

    @Override
    public boolean dpad() {
        return true;
    }
}
