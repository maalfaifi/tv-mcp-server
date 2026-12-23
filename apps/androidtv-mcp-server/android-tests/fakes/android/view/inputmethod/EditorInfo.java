package android.view.inputmethod;

public class EditorInfo {
    public static final int IME_ACTION_GO = 2;
    public static final int IME_ACTION_NONE = 1;
    public static final int IME_ACTION_SEARCH = 3;
    public static final int IME_FLAG_NO_EXTRACT_UI = 268435456;

    public int inputType;
    public int imeOptions;
    public String packageName;
}
