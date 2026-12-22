package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.Map;

/** Playback state and tv_media commands. */
public interface Media {
    /** Whether playback state can be read (tv_wait_for playing/paused, tv_info media_session). */
    boolean readable();

    /** $defs/Playback at most maxAgeMs old (0: read now), or null: nothing playing, or not readable. Never throws. */
    Map<String, Object> playback(long maxAgeMs);

    /**
     * Inside the action, before anything is sent: an error result for cmd (nothing sent), or null to go on; throws
     * {@link Refusal} for what the platform cannot do. Actions run one at a time, so what it read is what {@link #send} uses.
     */
    ToolResult check(String cmd, Integer seconds) throws IOException;

    /** Sends cmd (after check) and waits briefly for it to show; stateBefore: the playback state before. */
    Sent send(String cmd, Integer seconds, String stateBefore) throws Exception;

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
