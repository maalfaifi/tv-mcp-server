package app.androidtv.mcpserver.core.legacy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import app.androidtv.mcpserver.core.AudioDump;
import app.androidtv.mcpserver.core.ErrorCode;
import app.androidtv.mcpserver.core.Keys;
import app.androidtv.mcpserver.core.ToolFailure;
import app.androidtv.mcpserver.core.ToolResult;
import app.androidtv.mcpserver.core.Volume;

/**
 * Volume keys (through the key helper, like the remote, so the TV shows its volume bar), set is
 * {@code media volume --set}; read from {@code dumpsys audio}.
 */
final class LegacyVolume implements Volume {
    static final String DUMP = "exec:dumpsys audio";

    private final LocalAdb adb;
    private final Keys keys;

    LegacyVolume(LocalAdb adb, Keys keys) {
        this.adb = adb;
        this.keys = keys;
    }

    @Override
    public AudioDump.Music read() {
        try {
            return AudioDump.parse(new String(adb.run(DUMP, 3000, 512 * 1024), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return new AudioDump.Music();
        }
    }

    @Override
    public String apply(String cmd, int index, AudioDump.Music b, String action) throws Exception {
        switch (cmd) {
            case "up": keys.send(24, 1, false); break;
            case "down": keys.send(25, 1, false); break;
            case "mute":
                if (b.known() && b.muted) return "Volume was already muted";
                keys.send(164, 1, false);
                break;
            case "unmute":
                if (b.known() && !b.muted) return "Volume was not muted";
                keys.send(164, 1, false);
                break;
            default:
                set(index);
        }
        return action;
    }

    private void set(int index) throws Exception {
        byte[] out = adb.run("shell:media volume --stream 3 --set " + index, 10_000, 64 * 1024);
        String t = new String(out, StandardCharsets.UTF_8);
        if (t.contains("Exception") || t.contains("Error")) {
            throw new ToolFailure(ToolResult.error(ErrorCode.INTERNAL, "The TV refused the volume change. "
                    + "Call tv_volume up / down instead.", false, true), true);
        }
    }
}
