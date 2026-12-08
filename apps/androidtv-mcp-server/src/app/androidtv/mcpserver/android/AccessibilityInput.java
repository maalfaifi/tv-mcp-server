package app.androidtv.mcpserver.android;

import android.content.Context;
import android.media.AudioManager;
import android.os.Build;
import android.os.SystemClock;
import android.view.KeyEvent;

import app.androidtv.mcpserver.core.AudioDump;
import app.androidtv.mcpserver.core.InputBackend;

/**
 * {@link InputBackend} on the TV without USB debugging: the AccessibilityService's global actions (the D-pad ones
 * from API 33, passed as ints: this build compiles against platform 29) and AudioManager for media keys and the
 * music stream.
 */
final class AccessibilityInput implements InputBackend {
    private final AudioManager audio;

    AccessibilityInput(Context context) {
        audio = (AudioManager) context.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
    }

    @Override
    public int sdk() {
        return Build.VERSION.SDK_INT;
    }

    @Override
    public boolean globalAction(int action) {
        TvAccessibilityService s = TvAccessibilityService.get();
        return s != null && s.performGlobalAction(action);
    }

    @Override
    public boolean mediaKey(int keycode) {
        if (audio == null) return false;
        try {
            long t = SystemClock.uptimeMillis();
            KeyEvent down = new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keycode, 0);
            audio.dispatchMediaKeyEvent(down);
            audio.dispatchMediaKeyEvent(KeyEvent.changeAction(down, KeyEvent.ACTION_UP));
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public AudioDump.Music volume() {
        AudioDump.Music m = new AudioDump.Music();
        if (audio == null) return m;
        try {
            m.max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            m.min = Build.VERSION.SDK_INT >= 28 ? audio.getStreamMinVolume(AudioManager.STREAM_MUSIC) : 0;
            m.muted = audio.isStreamMute(AudioManager.STREAM_MUSIC);
            m.useFixedVolume = audio.isVolumeFixed();
            m.index = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        } catch (RuntimeException e) {
            m.index = -1;
        }
        return m;
    }

    @Override
    public boolean adjustVolume(int direction) {
        if (audio == null) return false;
        try {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI);
            return true;
        } catch (RuntimeException e) { // SecurityException: do-not-disturb policy
            return false;
        }
    }

    @Override
    public boolean setVolume(int index) {
        if (audio == null) return false;
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, index, AudioManager.FLAG_SHOW_UI);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
