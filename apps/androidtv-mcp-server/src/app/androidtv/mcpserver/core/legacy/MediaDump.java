package app.androidtv.mcpserver.core.legacy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.androidtv.mcpserver.core.InfoTool;
import app.androidtv.mcpserver.core.Json;

/**
 * Parses {@code dumpsys media_session} (Android 10's MediaSessionService dump) into the contract's
 * {@code $defs/Playback}. The server reads it over its own local ADB link instead of holding the
 * notification-listener permission (owner decision). Pure Java; tested on real captured dumps.
 *
 * <p>What the dump gives per session: package, active flag, the PlaybackState (state, position, speed,
 * elapsed-realtime of the last update, action bits) and the metadata's MediaDescription as one string
 * ("title, subtitle, description"). It gives no duration, so {@code duration_ms} is always null here.
 */
public final class MediaDump {
    private MediaDump() {}

    // android.media.session.PlaybackState
    static final int STATE_NONE = 0;
    static final int STATE_STOPPED = 1;
    static final int STATE_PAUSED = 2;
    static final int STATE_PLAYING = 3;
    static final int STATE_FAST_FORWARDING = 4;
    static final int STATE_REWINDING = 5;
    static final int STATE_BUFFERING = 6;
    static final int STATE_ERROR = 7;
    static final int STATE_CONNECTING = 8;

    static final long ACTION_STOP = 1;
    static final long ACTION_PAUSE = 2;
    static final long ACTION_PLAY = 4;
    static final long ACTION_REWIND = 8;
    static final long ACTION_SKIP_TO_PREVIOUS = 16;
    static final long ACTION_SKIP_TO_NEXT = 32;
    static final long ACTION_FAST_FORWARD = 64;
    public static final long ACTION_SEEK_TO = 256;
    static final long ACTION_PLAY_PAUSE = 512;

    /** One session record of the dump. Title and subtitle are UNTRUSTED. */
    public static final class Session {
        public String packageName;
        public boolean active;
        /** PlaybackState state, or -1 when the session has no state. */
        public int state = -1;
        public long positionMs = -1;
        public float speed;
        /** SystemClock.elapsedRealtime() of the last position update. */
        public long updatedMs;
        public long actions;
        public String title;
        public String subtitle;
    }

    /** The parsed dump: sessions in stack order (highest priority first) and the media-button session's package. */
    public static final class Parsed {
        public final List<Session> sessions = new ArrayList<>();
        public String mediaButtonPackage;
    }

    private static final Pattern STATE = Pattern.compile(
            "state=PlaybackState \\{state=(\\d+), position=(-?\\d+), buffered position=-?\\d+, speed=(-?[\\d.]+), "
                    + "updated=(\\d+), actions=(\\d+)");
    private static final Pattern MEDIA_BUTTON = Pattern.compile("Media button session is ([^/\\s]+)/");
    /** A session header in the stack: "    <tag> <package>/<tag> (userId=N)". */
    private static final Pattern HEADER = Pattern.compile("^ {4}\\S.* ([^/\\s]+)/.*\\(userId=\\d+\\)\\s*$");

    public static Parsed parse(String dump) {
        Parsed p = new Parsed();
        if (dump == null) return p;
        boolean inStack = false;
        Session cur = null;
        for (String raw : dump.split("\n")) {
            String line = raw.replace("\r", "");
            Matcher mb = MEDIA_BUTTON.matcher(line);
            if (mb.find()) p.mediaButtonPackage = mb.group(1);
            String t = line.trim();
            if (t.startsWith("Sessions Stack")) {
                inStack = true;
                continue;
            }
            if (!inStack) continue;
            if (!line.startsWith("    ")) { // the stack ends at the next section ("  Session2Tokens:")
                if (!t.isEmpty()) inStack = false;
                cur = null;
                continue;
            }
            Matcher h = HEADER.matcher(line);
            if (h.matches() && !line.startsWith("      ")) {
                cur = new Session();
                cur.packageName = h.group(1);
                p.sessions.add(cur);
                continue;
            }
            if (cur == null) continue;
            if (t.startsWith("package=")) {
                cur.packageName = t.substring("package=".length()).trim();
            } else if (t.startsWith("active=")) {
                cur.active = "true".equals(t.substring("active=".length()).trim());
            } else if (t.startsWith("state=")) {
                Matcher m = STATE.matcher(t);
                if (m.find()) {
                    cur.state = Integer.parseInt(m.group(1));
                    cur.positionMs = Long.parseLong(m.group(2));
                    cur.speed = Float.parseFloat(m.group(3));
                    cur.updatedMs = Long.parseLong(m.group(4));
                    cur.actions = Long.parseLong(m.group(5));
                }
            } else if (t.startsWith("metadata:")) {
                int d = t.indexOf("description=");
                if (d >= 0) description(cur, t.substring(d + "description=".length()));
            }
        }
        return p;
    }

    /**
     * MediaDescription.toString() is "title, subtitle, description" with no escaping, and titles often contain
     * ", ", so split from the right: the last part is the description, the one before it the subtitle.
     */
    static void description(Session s, String d) {
        int last = d.lastIndexOf(", ");
        int prev = last > 0 ? d.lastIndexOf(", ", last - 1) : -1;
        if (prev < 0) {
            s.title = nullable(last > 0 ? d.substring(0, last) : d);
            return;
        }
        s.title = nullable(d.substring(0, prev));
        s.subtitle = nullable(d.substring(prev + 2, last));
    }

    private static String nullable(String s) {
        String t = s.trim();
        return t.isEmpty() || "null".equals(t) ? null : t;
    }

    /**
     * The session to report: among active sessions with a playback state, the first (highest priority) one
     * that is playing or about to, else the media-button session, else the first. Null when none.
     */
    public static Session pick(Parsed p) {
        List<Session> c = new ArrayList<>();
        for (Session s : p.sessions) if (s.active && s.state > STATE_NONE) c.add(s);
        if (c.isEmpty()) return null;
        for (Session s : c) {
            String st = state(s.state);
            if ("playing".equals(st) || "buffering".equals(st) || "connecting".equals(st)) return s;
        }
        for (Session s : c) if (s.packageName.equals(p.mediaButtonPackage)) return s;
        return c.get(0);
    }

    /** Contract state for a PlaybackState state (null for NONE / unknown). */
    static String state(int s) {
        switch (s) {
            case STATE_PLAYING:
            case STATE_FAST_FORWARDING:
            case STATE_REWINDING:
                return "playing";
            case STATE_PAUSED:
                return "paused";
            case STATE_STOPPED:
                return "stopped";
            case STATE_BUFFERING:
            case 9: // SKIPPING_TO_PREVIOUS
            case 10: // SKIPPING_TO_NEXT
            case 11: // SKIPPING_TO_QUEUE_ITEM
                return "buffering";
            case STATE_ERROR:
                return "error";
            case STATE_CONNECTING:
                return "connecting";
            default:
                return null;
        }
    }

    /** Contract action names, in the enum's order. */
    static List<Object> actions(long a) {
        List<Object> out = new ArrayList<>();
        if ((a & (ACTION_PLAY | ACTION_PLAY_PAUSE)) != 0) out.add("play");
        if ((a & (ACTION_PAUSE | ACTION_PLAY_PAUSE)) != 0) out.add("pause");
        if ((a & ACTION_STOP) != 0) out.add("stop");
        if ((a & ACTION_SKIP_TO_NEXT) != 0) out.add("next");
        if ((a & ACTION_SKIP_TO_PREVIOUS) != 0) out.add("previous");
        if ((a & ACTION_SEEK_TO) != 0) out.add("seek");
        if ((a & ACTION_FAST_FORWARD) != 0) out.add("fast_forward");
        if ((a & ACTION_REWIND) != 0) out.add("rewind");
        return out;
    }

    /** Position now: a playing session's position moves on from its last update at its speed. Null if unknown. */
    static Long position(Session s, long elapsedNowMs) {
        if (s.positionMs < 0) return null;
        long pos = s.positionMs;
        if ("playing".equals(state(s.state)) && s.speed != 0 && elapsedNowMs > s.updatedMs && s.updatedMs > 0) {
            pos += (long) ((elapsedNowMs - s.updatedMs) * (double) s.speed);
        }
        return Math.max(0, pos);
    }

    /** $defs/Playback of the picked session, or null. elapsedNowMs is the TV's SystemClock.elapsedRealtime(). */
    public static Map<String, Object> playback(String dump, long elapsedNowMs) {
        Session s = pick(parse(dump));
        if (s == null || state(s.state) == null) return null;
        return Json.obj(
                "state", state(s.state),
                "package", InfoTool.clip(s.packageName, 200),
                "title", s.title == null ? null : InfoTool.clip(s.title, 200),
                "subtitle", s.subtitle == null ? null : InfoTool.clip(s.subtitle, 200),
                "position_ms", position(s, elapsedNowMs),
                "duration_ms", null,
                "actions", actions(s.actions),
                "source", "media_session");
    }
}
