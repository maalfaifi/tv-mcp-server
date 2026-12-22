package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** A fake accessibility/AudioManager backend that logs what it was asked. */
public final class FakeInput implements InputBackend {
    public int sdk = 29;
    public boolean accept = true;
    /** Refuses every action after this many calls. */
    public int refuseAfter = Integer.MAX_VALUE;
    /** Runs once, right after the next global action. */
    public Runnable onAction;
    public final List<String> calls = new ArrayList<>();
    public int index = 5;
    public boolean muted;

    /** The answer to each screenshot request (default: a page), and how many were asked for. */
    public Supplier<CompletableFuture<ScreenCapture.Frame>> screen = () -> shows(false);
    public int screenshots;

    static CompletableFuture<ScreenCapture.Frame> shows(boolean black) {
        return CompletableFuture.completedFuture(FakeCodec.frame(FakeCodec.raw(192, 108, black)));
    }

    public static CompletableFuture<ScreenCapture.Frame> fails(int code) {
        CompletableFuture<ScreenCapture.Frame> f = new CompletableFuture<>();
        f.completeExceptionally(new ScreenshotFailed(code));
        return f;
    }

    @Override
    public CompletableFuture<ScreenCapture.Frame> screenshot(int minSide) {
        screenshots++;
        return screen.get();
    }

    @Override public int sdk() { return sdk; }

    @Override
    public boolean globalAction(int action) {
        calls.add("global " + action);
        boolean done = accept && calls.size() <= refuseAfter;
        Runnable then = onAction;
        onAction = null;
        if (then != null) then.run();
        return done;
    }

    @Override
    public boolean mediaKey(int keycode) {
        calls.add("media " + keycode);
        onMediaKey.run();
        return accept;
    }

    /** The connection to text fields; null as before Android 13. */
    public TextInput text;

    @Override
    public TextInput textInput() {
        return text;
    }

    public boolean audioPlaying;
    /** Runs on every media key (what the app does with it). */
    public Runnable onMediaKey = () -> {};

    @Override
    public boolean audioPlaying() {
        return audioPlaying;
    }

    @Override
    public AudioDump.Music volume() {
        AudioDump.Music m = new AudioDump.Music();
        m.index = index;
        m.min = 0;
        m.max = 15;
        m.muted = muted;
        return m;
    }

    @Override
    public boolean adjustVolume(int direction) {
        calls.add("adjust " + direction);
        if (direction == ADJUST_RAISE) index = Math.min(15, index + 1);
        if (direction == ADJUST_LOWER) index = Math.max(0, index - 1);
        if (direction == ADJUST_MUTE) muted = true;
        if (direction == ADJUST_UNMUTE) muted = false;
        return accept;
    }

    @Override
    public boolean setVolume(int i) {
        calls.add("set " + i);
        index = i;
        return accept;
    }
}
