package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import app.androidtv.mcpserver.core.adb.AdbException;

/**
 * tv_media: playback control. With an active media session (read with dumpsys over the local ADB link) the
 * command goes to that session's transport controls through the shell-side helper ({@code via: session});
 * without one, or if the helper is not running, play/pause/... are media keys ({@code via: key}). Seeking needs
 * a session that advertises seeking, else action-unsupported. Not a commit action (section 9.2).
 */
public final class MediaTool implements Tool {
    static final Map<String, Integer> KEYS = new HashMap<>();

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

    /** After the command: the app updates its session asynchronously. */
    static final long STATE_WAIT_MS = 1500;
    static final long STATE_POLL_MS = 150;

    private final TvState tv;

    public MediaTool(TvState tv) {
        this.tv = tv;
    }

    @Override
    public ToolResult call(Map<String, Object> arguments) throws Exception {
        final String cmd;
        final Integer seconds;
        try {
            Args a = new Args("media", arguments, "cmd", "seconds");
            cmd = a.oneOf("cmd", null, Arrays.asList("play", "pause", "toggle", "stop", "next", "previous",
                    "fast_forward", "rewind", "seek_relative", "seek_to"), true);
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
        if (tv.adb == null || tv.playback == null) return TvState.localAdbMissing(tv.adbStatus());
        LocalAdb.Status link = tv.adb.status();
        if (!link.connected()) return TvState.localAdbMissing(link);
        final boolean seek = cmd.startsWith("seek_");
        final String[] via = {"key"};
        final MediaDump.Session[] session = new MediaDump.Session[1];
        String action = "Media " + cmd + (seek ? " " + seconds + " s" : "");
        TvState.Check check = run -> {
            session[0] = tv.playback.session(0);
            if (!seek) return null;
            if (session[0] == null) {
                return ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, "Nothing is playing in a media session, so "
                        + "there is nothing to seek. Start playback first, or use tv_key FAST_FORWARD / REWIND.");
            }
            if ((session[0].actions & MediaDump.ACTION_SEEK_TO) == 0 || tv.helper == null) {
                return ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, "The app playing (" + session[0].packageName
                        + ") does not support seeking from outside. Use tv_media fast_forward / rewind or tv_key.");
            }
            return null;
        };
        return tv.action(new TvState.Run(action), check, run -> {
            String before = run.before.playback == null ? null : (String) run.before.playback.get("state");
            boolean sent = false;
            if (session[0] != null && tv.helper != null) {
                String reply = helper(session[0].packageName, cmd, seek ? seconds * 1000L : 0);
                if ("ok".equals(reply)) {
                    via[0] = "session";
                    sent = true;
                } else if (seek) {
                    throw new TvState.Failure(ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, "The media session "
                            + "refused the seek (" + (reply == null ? "helper not running" : reply) + "). Nothing was "
                            + "sent. Use tv_media fast_forward / rewind or tv_key."));
                }
            }
            if (!sent) key(cmd);
            tv.playback.invalidate();
            awaitState(cmd, before);
            run.action = "Media " + cmd + (seek ? " " + seconds + " s" : "") + " (" + (via[0].equals("session")
                    ? "media session of " + session[0].packageName : "media key") + ")";
            return true;
        }, new TvState.Settle(300, 2000, null).freshPlayback(), false, null, sc -> {
            Object change = sc.get("change");
            sc.put("playback", ((Map<?, ?>) change).get("playback"));
            sc.put("via", via[0]);
        });
    }

    /** The helper's answer, or null when it is not running. Failures midway may have sent the command. */
    private String helper(String pkg, String cmd, long argMs) throws Exception {
        try {
            return tv.helper.media(pkg, cmd, argMs);
        } catch (LocalAdb.NotConnected e) {
            throw new TvState.Failure(TvState.localAdbMissing(e.status));
        } catch (AdbException e) {
            if (!e.started) return null;
            throw new TvState.Failure(ToolResult.error(e.timedOut ? ErrorCode.TIMEOUT : ErrorCode.INTERNAL,
                    "The media command failed midway; it may have reached the app. Call tv_snapshot and check "
                            + "playback before anything else.", false, true), true);
        }
    }

    private void key(String cmd) throws Exception {
        if (tv.keySender == null) throw new TvState.Failure(TvState.localAdbMissing(tv.adbStatus()));
        try {
            tv.keySender.send(KEYS.get(cmd), 1, false);
        } catch (LocalAdb.NotConnected e) {
            throw new TvState.Failure(TvState.localAdbMissing(e.status));
        } catch (AdbException e) {
            throw new TvState.Failure(ToolResult.error(e.timedOut ? ErrorCode.TIMEOUT : ErrorCode.INTERNAL, e.started
                    ? "Sending the media key failed midway; it may have been pressed. Call tv_snapshot before "
                            + "anything else." : "The media key could not be sent. Nothing was pressed. Call tv_info "
                            + "to check local_adb.", false, e.started), e.started);
        } catch (IOException e) {
            throw new TvState.Failure(ToolResult.error(ErrorCode.INTERNAL, "The local ADB link failed while sending "
                    + "the media key; it may have been pressed. Call tv_snapshot before anything else.", false, true), true);
        }
    }

    /** Polls playback briefly until the command shows (apps update their session asynchronously). */
    private void awaitState(String cmd, String before) throws InterruptedException {
        long deadline = tv.device.uptimeMs() + STATE_WAIT_MS;
        while (tv.device.uptimeMs() < deadline) {
            Map<String, Object> p = tv.playback.get(0);
            String st = p == null ? null : (String) p.get("state");
            boolean done;
            switch (cmd) {
                case "play": done = "playing".equals(st); break;
                case "pause": done = "paused".equals(st); break;
                case "stop": done = st == null || "stopped".equals(st); break;
                case "toggle": done = st != null && !st.equals(before) && !"buffering".equals(st); break;
                default: return; // next/previous/seek/ff/rew: the settle is enough
            }
            if (done) return;
            tv.device.sleep(STATE_POLL_MS);
        }
    }
}
