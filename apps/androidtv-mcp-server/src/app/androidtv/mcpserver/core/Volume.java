package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import app.androidtv.mcpserver.core.legacy.LocalAdb;

/** The music stream for tv_volume ({@link Backends} picks the implementation per call). */
public interface Volume {
    /** The music stream now; an empty one (level unknown) when it cannot be read. */
    AudioDump.Music read();

    /**
     * Applies cmd (up, down, mute, unmute, set: index) to the stream read as before; returns the action's
     * description (action, or what differs). Throws {@link TvState.Failure} or IO errors for {@link Backends#failure}.
     */
    String apply(String cmd, int index, AudioDump.Music before, String action) throws Exception;

    /**
     * Local ADB: volume keys (through the key helper, like the remote, so the TV shows its volume bar), set is
     * {@code media volume --set}; read from {@code dumpsys audio}.
     */
    final class Adb implements Volume {
        static final String DUMP = "exec:dumpsys audio";

        private final LocalAdb adb;
        private final Keys keys;

        Adb(LocalAdb adb, Keys keys) {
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
                throw new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, "The TV refused the volume change. "
                        + "Call tv_volume up / down instead.", false, true), true);
            }
        }
    }

    /** Without ADB: AudioManager on the music stream ({@link InputBackend}). */
    final class Accessibility implements Volume {
        private final Backends paths;

        Accessibility(Backends paths) {
            this.paths = paths;
        }

        @Override
        public AudioDump.Music read() {
            return paths.input == null ? new AudioDump.Music() : paths.input.volume();
        }

        @Override
        public String apply(String cmd, int index, AudioDump.Music before, String action) throws Exception {
            InputBackend input = paths.input;
            if (input == null) {
                throw new Backends.Refusal(paths.needsAdb("Changing the volume", "this server build has no "
                        + "AudioManager access", false), false);
            }
            boolean ok;
            switch (cmd) {
                case "up": ok = input.adjustVolume(InputBackend.ADJUST_RAISE); break;
                case "down": ok = input.adjustVolume(InputBackend.ADJUST_LOWER); break;
                case "mute": ok = input.adjustVolume(InputBackend.ADJUST_MUTE); break;
                case "unmute": ok = input.adjustVolume(InputBackend.ADJUST_UNMUTE); break;
                default: ok = input.setVolume(index);
            }
            if (!ok) {
                throw new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, "The TV refused the volume change. "
                        + "Nothing was changed."));
            }
            return action + " (AudioManager)";
        }
    }
}
