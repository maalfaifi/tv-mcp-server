package app.androidtv.mcpserver.android;

import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;

import java.util.Arrays;
import java.util.Collections;

import app.androidtv.mcpserver.core.T;

/** Typing through the accessibility service (Android 13+). */
public class AccessibilityEditorTest {
    private static final String APP = "com.example.tv";
    private static final int TEXT = 0x01;
    private static final int PASSWORD = 0x81;

    private final AccessibilityEditor editor = new AccessibilityEditor(new TvAccessibilityService());

    private void start(int inputType, int options) {
        EditorInfo info = new EditorInfo();
        info.inputType = inputType;
        info.imeOptions = options;
        info.packageName = APP;
        editor.onStartInput(info, false);
    }

    public void testReplacesOrAppends() {
        start(TEXT, 0);
        editor.field = "lofi";
        T.eq(true, editor.commit(" beats", true, APP));
        T.eq("lofi beats", editor.field);
        T.eq(true, editor.commit("jazz", false, APP));
        T.eq("jazz", editor.field);
        T.eq(true, editor.commit("jazz", false, APP)); // the same text again counts
    }

    public void testAFieldThatTakesNothingIsNoSuccess() {
        start(TEXT, 0);
        editor.field = "old";
        editor.deaf = true;
        T.eq(false, editor.commit("new", false, APP));
    }

    public void testAnAppThatDoesNotTellItsText() {
        start(TEXT, 0);
        editor.silent = true;
        editor.field = "old";
        T.eq(true, editor.commit("new", false, APP));
        T.eq("new", editor.field);
        T.eq(Arrays.asList("menu " + android.R.id.selectAll, "commit new"), editor.calls);
    }

    public void testPasswordsAndOtherAppsAreRefused() {
        start(PASSWORD, EditorInfo.IME_ACTION_GO);
        T.eq(false, editor.commit("x", false, APP));
        T.eq(false, editor.submit(APP));
        start(TEXT, EditorInfo.IME_ACTION_GO);
        T.eq(false, editor.commit("x", false, "com.example.other"));
        T.eq(false, editor.submit("com.example.other"));
        T.eq(Collections.emptyList(), editor.calls);
    }

    public void testSubmitUsesTheFieldsActionElseEnter() {
        start(TEXT, EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        T.eq(true, editor.submit(APP));
        T.eq(Arrays.asList("action " + EditorInfo.IME_ACTION_SEARCH), editor.calls);
        editor.calls.clear();
        start(TEXT, EditorInfo.IME_ACTION_NONE);
        T.eq(true, editor.submit(APP));
        T.eq(Arrays.asList("key " + KeyEvent.ACTION_DOWN + " " + KeyEvent.KEYCODE_ENTER,
                "key " + KeyEvent.ACTION_UP + " " + KeyEvent.KEYCODE_ENTER), editor.calls);
    }

    public void testAttachedOnlyToAFieldStartedSince() {
        T.eq(false, editor.attached(0));
        SystemClock.now = 5000;
        start(TEXT, 0);
        T.eq(true, editor.attached(5000));
        T.eq(false, editor.attached(5001));
        editor.onFinishInput();
        T.eq(false, editor.attached(0));
        T.eq(false, editor.commit("x", false, APP));
        start(0, 0); // what has focus takes no text
        T.eq(false, editor.attached(0));
    }
}
