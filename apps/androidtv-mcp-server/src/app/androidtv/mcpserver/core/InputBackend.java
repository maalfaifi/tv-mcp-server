package app.androidtv.mcpserver.core;

/**
 * The platform calls behind the accessibility path ({@link Keys.Accessibility}, {@link Volume.Accessibility}): what
 * a normal app with the server's AccessibilityService can do without Developer options: global actions, media
 * keys and the music stream through AudioManager. Android: {@code android/AccessibilityInput}; tests use a fake.
 */
public interface InputBackend {
    /** AccessibilityService.GLOBAL_ACTION_* ids (the D-pad ones exist from API 33; the build's android.jar is 29). */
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

    /** Build.VERSION.SDK_INT. */
    int sdk();

    /** performGlobalAction(action); false if refused or the service is not connected. */
    boolean globalAction(int action);

    /** AudioManager.dispatchMediaKeyEvent, down then up; false if it could not be dispatched. */
    boolean mediaKey(int keycode);

    /** STREAM_MUSIC now (index -1 when unknown). */
    AudioDump.Music volume();

    /** adjustStreamVolume(STREAM_MUSIC, direction, FLAG_SHOW_UI); false if refused. */
    boolean adjustVolume(int direction);

    /** setStreamVolume(STREAM_MUSIC, index, FLAG_SHOW_UI); false if refused. */
    boolean setVolume(int index);
}
