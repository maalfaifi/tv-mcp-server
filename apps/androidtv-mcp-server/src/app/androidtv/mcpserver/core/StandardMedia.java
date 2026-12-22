package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.Map;

/** Media keys through AudioManager (to the active session); no state, no seeking. */
final class StandardMedia implements Media {
    private final Keys keys;

    StandardMedia(Keys keys) {
        this.keys = keys;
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
    public ToolResult check(String cmd, Integer seconds) throws IOException {
        if (cmd.startsWith("seek_")) throw new Unsupported("Seeking", Platform.Gap.SEEKING);
        return null;
    }

    @Override
    public Sent send(String cmd, Integer seconds, String stateBefore) throws Exception {
        keys.send(MediaTool.KEYS.get(cmd), 1, false);
        return new Sent("key", "media key");
    }
}
