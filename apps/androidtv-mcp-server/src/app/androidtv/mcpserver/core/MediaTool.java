package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * tv_media: playback control through {@link Media}. Not a commit action (section 9.2).
 */
public final class MediaTool implements Tool {
    /** Commands that are also a media key. */
    public static final Map<String, Integer> KEYS = new HashMap<>();

    static {
        KEYS.put("play", 126);
        KEYS.put("pause", 127);
        KEYS.put("toggle", 85);
        KEYS.put("stop", 86);
        KEYS.put("next", 87);
        KEYS.put("previous", 88);
        KEYS.put("fast_forward", 90);
        KEYS.put("rewind", 89);
    }

    private final TvState tv;

    public MediaTool(TvState tv) {
        this.tv = tv;
    }

    @Override
    public ToolResult call(Map<String, Object> arguments) throws Exception {
        Args a = new Args("media", arguments, "action", "cmd", "seconds");
        String cmd = a.action(Arrays.asList("play", "pause", "toggle", "stop", "next", "previous",
                "fast_forward", "rewind", "seek_relative", "seek_to"));
        boolean has = arguments.containsKey("seconds");
        int s = a.integer("seconds", 0, -86400, 86400);
        Integer seconds = has ? s : null;
        boolean seek = cmd.startsWith("seek_");
        if (seek && seconds == null) throw a.bad(cmd + " needs seconds");
        if (cmd.equals("seek_to") && seconds < 0) throw a.bad("seek_to needs seconds of 0 or more");
        if (!seek && seconds != null) throw a.bad("seconds only goes with seek_relative or seek_to");
        return new Command(tv, cmd, seconds).allowOnOwnScreen().run();
    }

    private static final class Command extends Action {
        private final Media media;
        private final String cmd;
        private final Integer seconds;
        private Media.Sent sent;

        Command(TvState tv, String cmd, Integer seconds) {
            super(tv, "Media " + cmd + (seconds != null ? " " + seconds + " s" : ""),
                    new Settle(300, 2000, null).freshPlayback());
            media = tv.platform.media();
            this.cmd = cmd;
            this.seconds = seconds;
        }

        @Override
        void check() throws ToolFailure {
            try {
                ToolFailure.throwIf(media.check(cmd, seconds));
            } catch (IOException e) {
                throw tv.platform.failure(e, "the media command", false);
            }
        }

        @Override
        void act() throws Exception {
            try {
                sent = media.send(cmd, seconds, before.playback == null ? null : before.playback.state);
            } catch (IOException e) {
                throw tv.platform.failure(e, "the media command", false);
            }
            description += " (" + sent.how + ")";
        }

        @Override
        void addTo(Map<String, Object> structured) {
            structured.put("playback", ((Map<?, ?>) structured.get("change")).get("playback"));
            structured.put("via", sent.via);
        }
    }
}
