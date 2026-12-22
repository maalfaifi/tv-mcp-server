package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.Map;

/** Playback state and tv_media commands. */
public interface Media {
    /** Whether the active media session can be read now (tv_info media_session). */
    boolean readable();

    /** Whether it can be told now that something is "playing" or "paused" (tv_wait_for). */
    default boolean tells(String state) {
        return readable();
    }

    /** $defs/Playback at most maxAgeMs old (0: read now), or null: nothing known to play. Never throws. */
    Map<String, Object> playback(long maxAgeMs);

    /**
     * Inside the action, before anything is sent: an error result for cmd (nothing sent), or null to go on; throws
     * {@link Refusal} for what the platform cannot do. Actions run one at a time, so what it read is what {@link #send} uses.
     */
    ToolResult check(String cmd, Integer seconds) throws IOException;

    /** Sends cmd (after check) and waits briefly for it to show; stateBefore: the playback state before. */
    Sent send(String cmd, Integer seconds, String stateBefore) throws Exception;

    /**
     * $defs/Playback for a player known only from its audio, without a session; packageName null when it is not known
     * whose it is.
     */
    static Map<String, Object> audioOnly(String state, String packageName) {
        return Json.obj(
                "state", state,
                "package", packageName == null ? null : InfoTool.clip(packageName, 200),
                "title", null,
                "subtitle", null,
                "position_ms", null,
                "duration_ms", null,
                "actions", Json.arr(),
                "source", "audio");
    }

    /** How a command went: via ({@code session} or {@code key}) and the server-authored description. */
    final class Sent {
        public final String via;
        public final String how;

        public Sent(String via, String how) {
            this.via = via;
            this.how = how;
        }
    }
}
