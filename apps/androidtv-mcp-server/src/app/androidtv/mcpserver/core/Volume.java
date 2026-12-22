package app.androidtv.mcpserver.core;

/** The music stream for tv_volume. */
public interface Volume {
    /** The music stream now; an empty one (level unknown) when it cannot be read. */
    AudioDump.Music read();

    /**
     * Applies cmd (up, down, mute, unmute, set: index) to the stream read as before; returns the action's
     * description (action, or what differs). Throws {@link TvState.Failure} or IO errors for {@link Platform#failure}.
     */
    String apply(String cmd, int index, AudioDump.Music before, String action) throws Exception;
}
