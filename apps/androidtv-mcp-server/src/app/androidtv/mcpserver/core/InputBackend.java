package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;

/**
 * The platform calls behind the accessibility path ({@link StandardKeys}, {@link StandardVolume},
 * {@link StandardScreenshots}): what a normal app with the server's AccessibilityService can do without Developer
 * options: global actions, typing, screenshots; through AudioManager media keys, the music stream and whether media
 * plays. Android: {@code android/AccessibilityInput}; tests use a fake.
 */
public interface InputBackend {
    /** AccessibilityService.GLOBAL_ACTION_* ids (the D-pad ones exist from API 33). */
    int GLOBAL_BACK = 1;
    int GLOBAL_HOME = 2;
    int GLOBAL_DPAD_UP = 16;
    int GLOBAL_DPAD_DOWN = 17;
    int GLOBAL_DPAD_LEFT = 18;
    int GLOBAL_DPAD_RIGHT = 19;
    int GLOBAL_DPAD_CENTER = 20;
    /** First API level with the D-pad global actions. */
    int SDK_DPAD_ACTIONS = 33;

    /** AudioManager.ADJUST_* directions. */
    int ADJUST_RAISE = 1;
    int ADJUST_LOWER = -1;
    int ADJUST_MUTE = -100;
    int ADJUST_UNMUTE = 100;
    int ADJUST_TOGGLE_MUTE = 101;

    /** First API level with AccessibilityService.takeScreenshot. */
    int SDK_SCREENSHOT = 30;

    /** AccessibilityService.ERROR_TAKE_SCREENSHOT_* codes that need their own answer. */
    int SCREENSHOT_NO_ACCESS = 2;
    int SCREENSHOT_TOO_SOON = 3;
    int SCREENSHOT_SECURE = 6;

    /** takeScreenshot failed with this ERROR_TAKE_SCREENSHOT_* code. */
    final class ScreenshotFailed extends IOException {
        private static final long serialVersionUID = 1L;
        final int code;

        public ScreenshotFailed(int code) {
            super("takeScreenshot error " + code);
            this.code = code;
        }
    }

    /** Build.VERSION.SDK_INT. */
    int sdk();

    /** performGlobalAction(action); false if refused or the service is not connected. */
    boolean globalAction(int action);

    /** AudioManager.dispatchMediaKeyEvent, down then up; false if it could not be dispatched. */
    boolean mediaKey(int keycode);

    /** The accessibility service's own connection to text fields, or null (before Android 13, or service off). */
    TextInput textInput();

    /** Whether some app plays media audio now. Android does not say which. */
    boolean audioPlaying();

    /** STREAM_MUSIC now (index -1 when unknown). */
    AudioDump.Music volume();

    /** adjustStreamVolume(STREAM_MUSIC, direction, FLAG_SHOW_UI); false if refused. */
    boolean adjustVolume(int direction);

    /** setStreamVolume(STREAM_MUSIC, index, FLAG_SHOW_UI); false if refused. */
    boolean setVolume(int index);

    /**
     * Asks once for the pixels of the screen (from {@link #SDK_SCREENSHOT}); returns at once. The answer is the
     * frame or {@link ScreenshotFailed}, and may never come. The frame may come at half size when its longest side
     * still has minSide pixels.
     */
    CompletableFuture<ScreenCapture.Frame> screenshot(int minSide);
}
