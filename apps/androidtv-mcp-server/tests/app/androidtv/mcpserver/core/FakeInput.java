package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.List;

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
        return accept;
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
