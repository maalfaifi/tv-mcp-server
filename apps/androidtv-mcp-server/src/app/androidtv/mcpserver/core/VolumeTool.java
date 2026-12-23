package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.Arrays;
import java.util.Map;

/**
 * tv_volume through {@link Volume}. The music stream is read before and after. Not a commit action (section 9.2).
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
        Args a = new Args("volume", arguments, "action", "cmd", "level");
        String cmd = a.action(Arrays.asList("up", "down", "mute", "unmute", "set"));
        boolean has = arguments.containsKey("level");
        int level = a.integer("level", -1, 0, 100);
        if (cmd.equals("set") && !has) throw a.bad("set needs level (0-100)");
        if (!cmd.equals("set") && has) throw a.bad("level only goes with set");
        return new Change(tv, cmd, level).allowOnOwnScreen().run();
    }

    private static final class Change extends Action {
        private final Volume volume;
        private final String cmd;
        /** For set, 0-100. */
        private final int level;
        private AudioDump.Music was;
        private AudioDump.Music now;

        Change(TvState tv, String cmd, int level) {
            super(tv, cmd.equals("set") ? "Volume set to " + level : "Volume " + cmd, new Settle(200, 1200, null));
            volume = tv.platform.volume();
            this.cmd = cmd;
            this.level = level;
        }

        @Override
        void check() throws ToolFailure {
            was = volume.read();
            if (cmd.equals("set") && !was.known()) {
                throw new ToolFailure(ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, "The TV does not report a music volume "
                        + "range, so a level cannot be set. Use tv_volume up / down."));
            }
        }

        @Override
        void act() throws Exception {
            try {
                description = volume.apply(cmd, cmd.equals("set") ? was.indexFor(level) : 0, was, description);
            } catch (IOException e) {
                throw tv.platform.failure(e, "the volume change", false);
            }
            now = await();
        }

        @Override
        void addTo(Map<String, Object> structured) {
            structured.put("volume", now.json());
        }

        /** Polls the stream briefly until the command shows. */
        private AudioDump.Music await() throws InterruptedException {
            long deadline = tv.device.uptimeMs() + WAIT_MS;
            AudioDump.Music m;
            while (true) {
                m = volume.read();
                boolean done;
                switch (cmd) {
                    case "up": done = m.index != was.index || was.index >= was.max; break;
                    case "down": done = m.index != was.index || was.index <= was.min; break;
                    case "mute": done = m.muted; break;
                    case "unmute": done = !m.muted; break;
                    default: done = true;
                }
                if (done || !m.known() || tv.device.uptimeMs() >= deadline) return m;
                tv.device.sleep(POLL_MS);
            }
        }
    }
}
