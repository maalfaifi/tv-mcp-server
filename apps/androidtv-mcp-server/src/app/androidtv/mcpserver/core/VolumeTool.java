package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;

import app.androidtv.mcpserver.core.adb.AdbException;

/**
 * tv_volume over the local ADB link: up/down/mute/unmute are volume keys (through the key helper, like the
 * remote, so the TV shows its volume bar), set is {@code media volume --set} on the music stream. The volume
 * is read from {@code dumpsys audio} before and after. Not a commit action (section 9.2).
 */
public final class VolumeTool implements Tool {
    static final String DUMP = "exec:dumpsys audio";
    static final long WAIT_MS = 1200;
    static final long POLL_MS = 100;

    private final TvState tv;

    public VolumeTool(TvState tv) {
        this.tv = tv;
    }

    /** The music stream now; an empty one (level unknown) when the dump fails. */
    static AudioDump.Music read(LocalAdb adb) {
        try {
            return AudioDump.parse(new String(adb.run(DUMP, 3000, 512 * 1024), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return new AudioDump.Music();
        }
    }

    @Override
    public ToolResult call(Map<String, Object> arguments) throws Exception {
        final String cmd;
        final int level;
        try {
            Args a = new Args("volume", arguments, "cmd", "level");
            cmd = a.oneOf("cmd", null, Arrays.asList("up", "down", "mute", "unmute", "set"), true);
            boolean has = arguments.containsKey("level");
            level = a.integer("level", -1, 0, 100);
            if (cmd.equals("set") && !has) throw a.bad("set needs level (0-100)");
            if (!cmd.equals("set") && has) throw a.bad("level only goes with set");
        } catch (TvState.Failure f) {
            return f.result;
        }
        if (tv.adb == null) return TvState.localAdbMissing(tv.adbStatus());
        LocalAdb.Status link = tv.adb.status();
        if (!link.connected()) return TvState.localAdbMissing(link);
        final AudioDump.Music[] now = new AudioDump.Music[2];
        String action = cmd.equals("set") ? "Volume set to " + level : "Volume " + cmd;
        return tv.action(new TvState.Run(action), run -> {
            now[0] = read(tv.adb);
            if (cmd.equals("set") && !now[0].known()) {
                return ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, "The TV does not report a music volume "
                        + "range, so a level cannot be set. Use tv_volume up / down.");
            }
            return null;
        }, run -> {
            AudioDump.Music b = now[0];
            switch (cmd) {
                case "up": key(24); break;
                case "down": key(25); break;
                case "mute":
                    if (!b.known() || !b.muted) key(164);
                    else run.action = "Volume was already muted";
                    break;
                case "unmute":
                    if (!b.known() || b.muted) key(164);
                    else run.action = "Volume was not muted";
                    break;
                default:
                    set(b.indexFor(level));
            }
            now[1] = await(cmd, b);
            return true;
        }, new TvState.Settle(200, 1200, null), false, null, sc -> sc.put("volume", now[1].json()));
    }

    /** Polls the stream briefly until the command shows. */
    private AudioDump.Music await(String cmd, AudioDump.Music before) throws InterruptedException {
        long deadline = tv.device.uptimeMs() + WAIT_MS;
        AudioDump.Music m;
        while (true) {
            m = read(tv.adb);
            boolean done;
            switch (cmd) {
                case "up": done = m.index != before.index || before.index >= before.max; break;
                case "down": done = m.index != before.index || before.index <= before.min; break;
                case "mute": done = m.muted; break;
                case "unmute": done = !m.muted; break;
                default: done = true;
            }
            if (done || !m.known() || tv.device.uptimeMs() >= deadline) return m;
            tv.device.sleep(POLL_MS);
        }
    }

    private void set(int index) throws Exception {
        try {
            byte[] out = tv.adb.run("shell:media volume --stream 3 --set " + index, 10_000, 64 * 1024);
            String t = new String(out, StandardCharsets.UTF_8);
            if (t.contains("Exception") || t.contains("Error")) {
                throw new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, "The TV refused the volume change. "
                        + "Call tv_volume up / down instead.", false, true), true);
            }
        } catch (LocalAdb.NotConnected e) {
            throw new TvState.Failure(TvState.localAdbMissing(e.status));
        } catch (AdbException e) {
            throw new TvState.Failure(ToolResult.error(e.timedOut ? ErrorCode.TIMEOUT : ErrorCode.INTERNAL,
                    "Setting the volume failed" + (e.started ? " midway; it may have changed." : ".")
                            + " Call tv_volume up / down or check the TV.", false, e.started), e.started);
        }
    }

    private void key(int code) throws Exception {
        if (tv.keySender == null) throw new TvState.Failure(TvState.localAdbMissing(tv.adbStatus()));
        try {
            tv.keySender.send(code, 1, false);
        } catch (LocalAdb.NotConnected e) {
            throw new TvState.Failure(TvState.localAdbMissing(e.status));
        } catch (AdbException e) {
            throw new TvState.Failure(ToolResult.error(e.timedOut ? ErrorCode.TIMEOUT : ErrorCode.INTERNAL, e.started
                    ? "Sending the volume key failed midway; it may have been pressed." : "The volume key could not "
                            + "be sent. Nothing was pressed. Call tv_info to check local_adb.", false, e.started),
                    e.started);
        }
    }
}
