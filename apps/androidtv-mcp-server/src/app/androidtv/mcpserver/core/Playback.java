package app.androidtv.mcpserver.core;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** What plays, as far as the platform in use can tell. Title and subtitle are UNTRUSTED. */
public final class Playback {
    public enum State {
        PLAYING("playing"), PAUSED("paused"), STOPPED("stopped"), BUFFERING("buffering"), CONNECTING("connecting"),
        ERROR("error");

        /** In the contract. */
        public final String wire;

        State(String wire) {
            this.wire = wire;
        }
    }

    public final State state;
    /** Null when it is not known whose it is. */
    public final String packageName;
    private final String title;
    private final String subtitle;
    private final Long positionMs;
    /** The transport actions the session offers, in the contract's words. */
    private final List<Object> actions;
    /** Known only from its audio, without a media session. */
    private final boolean audioOnly;

    private Playback(State state, String packageName, String title, String subtitle, Long positionMs,
            List<Object> actions, boolean audioOnly) {
        this.state = state;
        this.packageName = clip(packageName);
        this.title = clip(title);
        this.subtitle = clip(subtitle);
        this.positionMs = positionMs;
        this.actions = actions;
        this.audioOnly = audioOnly;
    }

    private static String clip(String s) {
        return s == null ? null : Text.clip(s, 200);
    }

    /** From a media session; what is unknown is null. */
    public static Playback session(State state, String packageName, String title, String subtitle, Long positionMs,
            List<Object> actions) {
        return new Playback(state, packageName, title, subtitle, positionMs, actions, false);
    }

    /** From a player known only from its audio; packageName null when it is not known whose it is. */
    public static Playback audioOnly(State state, String packageName) {
        return new Playback(state, packageName, null, null, null, Json.arr(), true);
    }

    static boolean isPlaying(Playback p) {
        return p != null && p.state == State.PLAYING;
    }

    /**
     * Playing, with transport actions (or the foreground app's started audio player). YouTube on the MiTV leaves a
     * session "playing" with no actions (and a position of hours) after playback ended, over a still results page: that
     * one does not count. Nor does audio of an unknown app: it may be music behind a page that is still loading.
     */
    static boolean isVideoPlaying(Playback p) {
        return isPlaying(p) && (p.audioOnly ? p.packageName != null : !p.actions.isEmpty());
    }

    /** A different session, state or item; the position moving on is not a change. */
    static boolean changed(Playback a, Playback b) {
        if (a == null || b == null) return a != b;
        return a.state != b.state || !Objects.equals(a.packageName, b.packageName)
                || !Objects.equals(a.title, b.title) || !Objects.equals(a.subtitle, b.subtitle);
    }

    /** $defs/Playback, or null for none. */
    static Map<String, Object> json(Playback p) {
        return p == null ? null : p.json();
    }

    /** $defs/Playback. The duration is never known. */
    public Map<String, Object> json() {
        return Json.obj(
                "state", state.wire,
                "package", packageName,
                "title", title,
                "subtitle", subtitle,
                "position_ms", positionMs,
                "duration_ms", null,
                "actions", actions,
                "source", audioOnly ? "audio" : "media_session");
    }
}
