package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.Arrays;
import java.util.Map;

/**
 * tv_volume through {@link Volume} (local ADB: volume keys and {@code media volume}; accessibility: AudioManager;
 * {@link Backends}). The music stream is read before and after. Not a commit action (section 9.2).
 */
public final class VolumeTool implements Tool {
    static final long WAIT_MS = 1200;
    static final long POLL_MS = 100;

    private final TvState tv;

    public VolumeTool(TvState tv) {
        this.tv = tv;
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
        Volume volume = tv.paths.volume();
        final AudioDump.Music[] now = new AudioDump.Music[2];
        String action = cmd.equals("set") ? "Volume set to " + level : "Volume " + cmd;
        return tv.action(new TvState.Run(action).allowOnOwnScreen(), run -> {
            now[0] = volume.read();
            if (cmd.equals("set") && !now[0].known()) {
                return ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, "The TV does not report a music volume "
                        + "range, so a level cannot be set. Use tv_volume up / down.");
            }
            return null;
        }, run -> {
            AudioDump.Music b = now[0];
            try {
                run.action = volume.apply(cmd, cmd.equals("set") ? b.indexFor(level) : 0, b, run.action);
            } catch (IOException e) {
                throw tv.paths.failure(e, "the volume change", false);
            }
            now[1] = await(volume, cmd, b);
            return true;
        }, new TvState.Settle(200, 1200, null), false, null, sc -> sc.put("volume", now[1].json()));
    }

    /** Polls the stream briefly until the command shows. */
    private AudioDump.Music await(Volume volume, String cmd, AudioDump.Music before) throws InterruptedException {
        long deadline = tv.device.uptimeMs() + WAIT_MS;
        AudioDump.Music m;
        while (true) {
            m = volume.read();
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
}
