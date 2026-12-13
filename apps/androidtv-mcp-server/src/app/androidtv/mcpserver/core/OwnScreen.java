package app.androidtv.mcpserver.core;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * The server's own screen ({@link Device#ownScreen()}: token, pairing, "Allow full access") is never an agent's to
 * act on (protocol/README.md section 9.1). Its windows are not captured, so nothing there could be classified.
 * {@link TvState#action} refuses every action on it unless its {@link TvState.Run} is marked allowed: leaving it
 * (back, home, launch, open_link) or not pressing anything there (volume, media, the keys below).
 */
public final class OwnScreen {
    private OwnScreen() {}

    public static final String MESSAGE = "The AskRemote app's own screen is in front. Agents cannot act on it. Call "
            + "tv_back or tv_home to leave it, or ask the user.";

    /** tv_key keys allowed there: they leave it or only change volume or playback. */
    static final Set<String> KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList("BACK", "HOME",
            "VOLUME_UP", "VOLUME_DOWN", "MUTE", "PLAY_PAUSE", "PLAY", "PAUSE", "STOP", "NEXT", "PREVIOUS",
            "FAST_FORWARD", "REWIND")));

    /** True if every key may be pressed while the server's own screen is in front. */
    static boolean allows(Collection<String> keys) {
        return KEYS.containsAll(keys);
    }

    static ToolResult refused() {
        return ToolResult.error(ErrorCode.POLICY_BLOCKED, MESSAGE);
    }
}
