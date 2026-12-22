package app.androidtv.mcpserver.core;

import java.util.Map;

import app.androidtv.mcpserver.core.legacy.KeyServerClient;
import app.androidtv.mcpserver.core.legacy.LocalAdb;
import app.androidtv.mcpserver.core.legacy.MediaDump;
import app.androidtv.mcpserver.core.legacy.PlaybackSource;
import app.androidtv.mcpserver.core.legacy.adb.AdbException;

/** Playback state and tv_media commands ({@link Backends} picks the implementation per call). */
public interface Media {
    /** Whether playback state can be read (tv_wait_for playing/paused, tv_info media_session). */
    boolean readable();

    /** $defs/Playback at most maxAgeMs old (0: read now), or null: nothing playing, or not readable. Never throws. */
    Map<String, Object> playback(long maxAgeMs);

    /**
     * Inside the action, before anything is sent: an error result for cmd (nothing sent), or null to go on. Actions
     * run one at a time, so what it read is what {@link #send} uses.
     */
    ToolResult check(String cmd, Integer seconds);

    /** Sends cmd (after check) and waits briefly for it to show; stateBefore: the playback state before. */
    Sent send(String cmd, Integer seconds, String stateBefore) throws Exception;

    /** How a command went: via ({@code session} or {@code key}) and the server-authored description. */
    final class Sent {
        public final String via;
        public final String how;

        Sent(String via, String how) {
            this.via = via;
            this.how = how;
        }
    }

    /**
     * Local ADB: the active session read with dumpsys ({@link PlaybackSource}); commands go to its transport
     * controls through the shell-side helper ({@code via: session}); without one, or if the helper is not
     * running, play/pause/... are media keys ({@code via: key}). Seeking needs a session that advertises it.
     */
    final class Adb implements Media {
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

        Adb(LocalAdb adb, PlaybackSource playback, KeyServerClient helper, Keys keys, Device device) {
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
        public Map<String, Object> playback(long maxAgeMs) {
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
        public Sent send(String cmd, Integer seconds, String stateBefore) throws Exception {
            boolean seek = cmd.startsWith("seek_");
            Sent sent = null;
            if (session != null && helper != null) {
                String reply = helper(session.packageName, cmd, seek ? seconds * 1000L : 0);
                if ("ok".equals(reply)) {
                    sent = new Sent("session", "media session of " + session.packageName);
                } else if (seek) {
                    throw new TvState.Failure(ToolResult.error(ErrorCode.ACTION_UNSUPPORTED, "The media session "
                            + "refused the seek (" + (reply == null ? "helper not running" : reply) + "). Nothing was "
                            + "sent. Use tv_media fast_forward / rewind or tv_key."));
                }
            }
            if (sent == null) {
                keys.send(MediaTool.KEYS.get(cmd), 1, false);
                sent = new Sent("key", "media key");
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
        private void await(String cmd, String before) throws InterruptedException {
            long deadline = device.uptimeMs() + STATE_WAIT_MS;
            while (device.uptimeMs() < deadline) {
                Map<String, Object> p = playback.get(0);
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
                device.sleep(STATE_POLL_MS);
            }
        }
    }

    /** Without ADB: media keys through AudioManager (to the active session); no state, no seeking. */
    final class Accessibility implements Media {
        private final Keys keys;
        private final Backends paths;

        Accessibility(Keys keys, Backends paths) {
            this.keys = keys;
            this.paths = paths;
        }

        @Override
        public boolean readable() {
            return false;
        }

        @Override
        public Map<String, Object> playback(long maxAgeMs) {
            return null;
        }

        @Override
        public ToolResult check(String cmd, Integer seconds) {
            if (!cmd.startsWith("seek_")) return null;
            return paths.needsAdb("Seeking", "it needs the app's media session, read over the local ADB link", false);
        }

        @Override
        public Sent send(String cmd, Integer seconds, String stateBefore) throws Exception {
            keys.send(MediaTool.KEYS.get(cmd), 1, false);
            return new Sent("key", "media key");
        }
    }
}
