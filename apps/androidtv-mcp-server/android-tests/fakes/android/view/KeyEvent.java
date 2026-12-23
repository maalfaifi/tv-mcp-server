package android.view;

public class KeyEvent {
    public static final int ACTION_DOWN = 0;
    public static final int ACTION_UP = 1;
    public static final int KEYCODE_ENTER = 66;

    public final int action;
    public final int code;

    public KeyEvent(long downTime, long eventTime, int action, int code, int repeat) {
        this.action = action;
        this.code = code;
    }
}
