package app.androidtv.mcpserver.core.legacy;

import app.androidtv.mcpserver.core.Device;
import app.androidtv.mcpserver.core.ErrorCode;
import app.androidtv.mcpserver.core.Keys;
import app.androidtv.mcpserver.core.Media;
import app.androidtv.mcpserver.core.MediaTool;
import app.androidtv.mcpserver.core.Playback;
import app.androidtv.mcpserver.core.ToolFailure;
import app.androidtv.mcpserver.core.ToolResult;
import app.androidtv.mcpserver.core.legacy.adb.AdbException;

/**
 * The active session read with dumpsys ({@link PlaybackSource}); commands go to its transport
 * controls through the shell-side helper ({@code via: session}); without one, or if the helper is not
 * running, play/pause/... are media keys ({@code via: key}). Seeking needs a session that advertises it.
 */
final class LegacyMedia implements Media {
    /** After the command: the app updates its session asynchronously. */
    static final long STATE_WAIT_MS = 1500;
    static final long STATE_POLL_MS = 150;

    private final LocalAdb adb;
    private final PlaybackSource playback;
    /** Null in builds without the helper. */
    private final KeyServerClient helper;
    private final Keys keys;
    private final Device device;
    private MediaDump.Session session;

    LegacyMedia(LocalAdb adb, PlaybackSource playback, KeyServerClient helper, Keys keys, Device device) {
        this.adb = adb;
        this.playback = playback;
        this.helper = helper;
        this.keys = keys;
        this.device = device;
    }

    @Override
    public boolean readable() {
        return adb.status().connected();
    }

    @Override
    public Playback playback(long maxAgeMs) {
        return playback.get(maxAgeMs);
    }

    @Override
    public ToolResult check(String cmd, Integer seconds) {
        session = playback.session(0);
        if (!cmd.startsWith("seek_")) return null;
        if (session == null) {
            return ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, "Nothing is playing in a media session, so "
                    + "there is nothing to seek. Start playback first, or use tv_key FAST_FORWARD / REWIND.");
        }
        if ((session.actions & MediaDump.ACTION_SEEK_TO) == 0 || helper == null) {
            return ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, "The app playing (" + session.packageName
                    + ") does not support seeking from outside. Use tv_media fast_forward / rewind or tv_key.");
        }
        return null;
    }

    @Override
    public Sent send(String cmd, Integer seconds, Playback.State stateBefore) throws Exception {
        boolean seek = cmd.startsWith("seek_");
        Sent sent = null;
        if (session != null && helper != null) {
            String reply = helper(session.packageName, cmd, seek ? seconds * 1000L : 0);
            if ("ok".equals(reply)) {
                sent = new Media.Sent("session", "media session of " + session.packageName);
            } else if (seek) {
                throw new ToolFailure(ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, "The media session "
                        + "refused the seek (" + (reply == null ? "helper not running" : reply) + "). Nothing was "
                        + "sent. Use tv_media fast_forward / rewind or tv_key."));
            }
        }
        if (sent == null) {
            keys.send(MediaTool.KEYS.get(cmd), 1, false);
            sent = new Media.Sent("key", "media key");
        }
        playback.invalidate();
        await(cmd, stateBefore);
        return sent;
    }

    /** The helper's answer, or null when it is not running. Failures midway may have sent the command. */
    private String helper(String pkg, String cmd, long argMs) throws Exception {
        try {
            return helper.media(pkg, cmd, argMs);
        } catch (AdbException e) {
            if (!e.started) return null;
            throw e;
        }
    }

    /** Polls playback briefly until the command shows (apps update their session asynchronously). */
    private void await(String cmd, Playback.State before) throws InterruptedException {
        long deadline = device.uptimeMs() + STATE_WAIT_MS;
        while (device.uptimeMs() < deadline) {
            Playback p = playback.get(0);
            Playback.State st = p == null ? null : p.state;
            boolean done;
            switch (cmd) {
                case "play": done = st == Playback.State.PLAYING; break;
                case "pause": done = st == Playback.State.PAUSED; break;
                case "stop": done = st == null || st == Playback.State.STOPPED; break;
                case "toggle": done = st != null && st != before && st != Playback.State.BUFFERING; break;
                default: return; // next/previous/seek/ff/rew: the settle is enough
            }
            if (done) return;
            device.sleep(STATE_POLL_MS);
        }
    }
}
