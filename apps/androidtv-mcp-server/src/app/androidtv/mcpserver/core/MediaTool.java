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
        final String cmd;
        final Integer seconds;
        try {
            Args a = new Args("media", arguments, "action", "cmd", "seconds");
            cmd = a.action(Arrays.asList("play", "pause", "toggle", "stop", "next", "previous",
                    "fast_forward", "rewind", "seek_relative", "seek_to"));
            boolean has = arguments.containsKey("seconds");
            int s = a.integer("seconds", 0, -86400, 86400);
            seconds = has ? s : null;
            boolean seek = cmd.startsWith("seek_");
            if (seek && seconds == null) throw a.bad(cmd + " needs seconds");
            if (cmd.equals("seek_to") && seconds < 0) throw a.bad("seek_to needs seconds of 0 or more");
            if (!seek && seconds != null) throw a.bad("seconds only goes with seek_relative or seek_to");
        } catch (TvState.Failure f) {
            return f.result;
        }
        Media media = tv.platform.media();
        String action = "Media " + cmd + (seconds != null ? " " + seconds + " s" : "");
        final Media.Sent[] sent = new Media.Sent[1];
        return tv.action(new TvState.Run(action).allowOnOwnScreen(), run -> {
            try {
                return media.check(cmd, seconds);
            } catch (IOException e) {
                return tv.platform.failure(e, "the media command", false).result;
            }
        }, run -> {
            String before = run.before.playback == null ? null : (String) run.before.playback.get("state");
            try {
                sent[0] = media.send(cmd, seconds, before);
            } catch (IOException e) {
                throw tv.platform.failure(e, "the media command", false);
            }
            run.action = action + " (" + sent[0].how + ")";
            return true;
        }, new TvState.Settle(300, 2000, null).freshPlayback(), false, null, sc -> {
            Object change = sc.get("change");
            sc.put("playback", ((Map<?, ?>) change).get("playback"));
            sc.put("via", sent[0].via);
        });
    }
}
