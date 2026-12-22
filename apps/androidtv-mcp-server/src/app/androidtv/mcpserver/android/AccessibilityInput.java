package app.androidtv.mcpserver.android;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Paint;
import android.graphics.Picture;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Build;
import android.os.SystemClock;
import android.view.Display;
import android.view.KeyEvent;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import app.androidtv.mcpserver.core.AudioDump;
import app.androidtv.mcpserver.core.InputBackend;
import app.androidtv.mcpserver.core.ScreenCapture;
import app.androidtv.mcpserver.core.TextInput;

/**
 * {@link InputBackend} on the TV without USB debugging: the AccessibilityService's global actions (the D-pad ones
 * from API 33) and screenshots (API 30), and AudioManager for media keys and the music stream.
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
    public TextInput textInput() {
        TvAccessibilityService s = TvAccessibilityService.get();
        return s == null ? null : s.textInput();
    }

    @Override
    public boolean audioPlaying() {
        if (audio == null) return false;
        for (AudioPlaybackConfiguration player : audio.getActivePlaybackConfigurations()) { // only started ones
            AudioAttributes what = player.getAudioAttributes();
            boolean media = what.getUsage() == AudioAttributes.USAGE_MEDIA || what.getUsage() == AudioAttributes.USAGE_UNKNOWN;
            if (media && what.getContentType() != AudioAttributes.CONTENT_TYPE_SONIFICATION) return true;
        }
        return false;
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

    @Override
    public CompletableFuture<ScreenCapture.Frame> screenshot(int minSide) {
        CompletableFuture<ScreenCapture.Frame> answer = new CompletableFuture<>();
        TvAccessibilityService s = TvAccessibilityService.get();
        if (s == null) {
            answer.completeExceptionally(new ScreenshotFailed(SCREENSHOT_NO_ACCESS));
            return answer;
        }
        // The system keeps the callback long after its answer: it must let go of the frame, or they pile up.
        AtomicReference<CompletableFuture<ScreenCapture.Frame>> pending = new AtomicReference<>(answer);
        try {
            // Runnable::run: on the binder thread that brings the answer, never the main thread.
            s.takeScreenshot(Display.DEFAULT_DISPLAY, Runnable::run, new AccessibilityService.TakeScreenshotCallback() {
                @Override
                public void onSuccess(AccessibilityService.ScreenshotResult result) {
                    CompletableFuture<ScreenCapture.Frame> to = pending.getAndSet(null);
                    try {
                        to.complete(frame(result, minSide));
                    } catch (RuntimeException | OutOfMemoryError e) {
                        to.completeExceptionally(e);
                    }
                }

                @Override
                public void onFailure(int code) {
                    pending.getAndSet(null).completeExceptionally(new ScreenshotFailed(code));
                }
            });
        } catch (SecurityException e) { // the running service was bound without the capability
            answer.completeExceptionally(new ScreenshotFailed(SCREENSHOT_NO_ACCESS));
        } catch (RuntimeException e) {
            answer.completeExceptionally(e);
        }
        return answer;
    }

    private static ScreenCapture.Frame frame(AccessibilityService.ScreenshotResult result, int minSide) {
        try (HardwareBuffer buffer = result.getHardwareBuffer()) {
            Bitmap onGpu = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
            if (onGpu == null) throw new IllegalStateException("unreadable screenshot buffer");
            boolean half = Math.max(onGpu.getWidth(), onGpu.getHeight()) / 2 >= minSide;
            Bitmap pixels = half ? half(onGpu) : onGpu.copy(Bitmap.Config.ARGB_8888, false);
            onGpu.recycle();
            if (pixels == null) throw new IllegalStateException("screenshot copy failed");
            return AndroidCodec.frame(pixels);
        }
    }

    /**
     * Halved on the GPU, so that only a quarter of the pixels is copied to memory. At exactly half size its filter
     * averages 2x2 pixels, like {@link ScreenCapture#downscale}; smaller sizes would skip pixels.
     */
    private static Bitmap half(Bitmap onGpu) {
        int w = onGpu.getWidth() / 2;
        int h = onGpu.getHeight() / 2;
        Picture picture = new Picture();
        picture.beginRecording(w, h).drawBitmap(onGpu, null, new Rect(0, 0, w, h), new Paint(Paint.FILTER_BITMAP_FLAG));
        picture.endRecording();
        return Bitmap.createBitmap(picture, w, h, Bitmap.Config.ARGB_8888);
    }
}
