package app.androidtv.mcpserver.core;

import java.io.IOException;

/**
 * Media keys through AudioManager (to the active session). Android keeps media sessions from normal apps, so there is
 * no paused state, title, position or seeking: only whether some app plays audio.
 */
final class StandardMedia implements Media {
    /** After a key: the app starts or stops its audio asynchronously. */
    static final long AUDIO_WAIT_MS = 1500;
    private static final long AUDIO_POLL_MS = 150;

    private final Keys keys;
    /** Null in builds and tests without it. */
    private final InputBackend input;
    private final Device device;

    StandardMedia(Keys keys, InputBackend input, Device device) {
        this.keys = keys;
        this.input = input;
        this.device = device;
    }

    private boolean audible() {
        return input != null && input.audioPlaying();
    }

    @Override
    public boolean readable() {
        return false;
    }

    @Override
    public boolean tells(Playback.State state) {
        return input != null && state == Playback.State.PLAYING;
    }

    @Override
    public Playback playback(long maxAgeMs) { // cheap: read every time
        return audible() ? Playback.audioOnly(Playback.State.PLAYING, null) : null;
    }

    @Override
    public ToolResult check(String cmd, Integer seconds) throws IOException {
        if (cmd.startsWith("seek_")) throw new Unsupported("Seeking", Platform.Gap.SEEKING);
        return null;
    }

    @Override
    public Sent send(String cmd, Integer seconds, Playback.State stateBefore) throws Exception {
        boolean before = audible();
        keys.send(MediaTool.KEYS.get(cmd), 1, false);
        switch (cmd) {
            case "play": await(true); break;
            case "pause":
            case "stop": await(false); break;
            case "toggle": await(!before); break;
            default: break; // next/previous/ff/rew: the settle is enough
        }
        return new Sent("key", "media key");
    }

    /** Waits briefly for audio to start or stop. */
    private void await(boolean audible) throws InterruptedException {
        long deadline = device.uptimeMs() + AUDIO_WAIT_MS;
        while (audible() != audible && device.uptimeMs() < deadline) device.sleep(AUDIO_POLL_MS);
    }
}
