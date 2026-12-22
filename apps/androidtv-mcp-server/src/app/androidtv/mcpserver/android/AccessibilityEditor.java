package app.androidtv.mcpserver.android;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.InputMethod;
import android.annotation.TargetApi;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.SurroundingText;

import app.androidtv.mcpserver.core.Handoff;
import app.androidtv.mcpserver.core.TextInput;

/**
 * The accessibility service's connection to the field with input focus (Android 13+): it types next to the user's
 * keyboard, which stays the active input method.
 */
@TargetApi(Build.VERSION_CODES.TIRAMISU)
final class AccessibilityEditor extends InputMethod implements TextInput {
    private static final long CALL_TIMEOUT_MS = 3000;
    /** More than any field tv_type fills: the text on each side of the cursor. */
    private static final int ALL = 100_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile long startedAt = -1;
    /** The connected field; null: none, or what has focus takes no text. */
    private volatile Editor editor;
    private volatile int action;

    AccessibilityEditor(AccessibilityService service) {
        super(service);
    }

    @Override
    public void onStartInput(EditorInfo info, boolean restarting) {
        super.onStartInput(info, restarting);
        action = info.imeOptions & EditorInfo.IME_MASK_ACTION;
        editor = info.inputType == 0 ? null : new Editor(info.inputType, info.packageName);
        startedAt = SystemClock.uptimeMillis();
    }

    @Override
    public void onFinishInput() {
        editor = null;
        super.onFinishInput();
    }

    @Override
    public boolean attached(long sinceMs) {
        return editor != null && startedAt >= sinceMs;
    }

    @Override
    public Editor editor() {
        return editor;
    }

    @Override
    public boolean commit(String text, boolean append, String expectedPackage) {
        return run(expectedPackage, ic -> {
            SurroundingText field = ic.getSurroundingText(ALL, ALL, 0);
            if (field == null) { // the app does not tell
                if (!append) ic.performContextMenuAction(android.R.id.selectAll);
                ic.commitText(text, 1, null);
                return true;
            }
            String before = field.getText().toString();
            int start = Math.max(0, field.getOffset());
            int end = start + before.length();
            ic.setSelection(append ? end : start, end);
            ic.commitText(text, 1, null);
            // These calls answer nothing, so read again: a field that still holds the old text did not take it.
            SurroundingText after = ic.getSurroundingText(ALL, ALL, 0);
            return after == null || !after.getText().toString().equals(before)
                    || before.equals(append ? before + text : text);
        });
    }

    @Override
    public boolean submit(String expectedPackage) {
        return run(expectedPackage, ic -> {
            if (action != EditorInfo.IME_ACTION_UNSPECIFIED && action != EditorInfo.IME_ACTION_NONE) {
                ic.performEditorAction(action);
                return true;
            }
            long now = SystemClock.uptimeMillis();
            ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0));
            ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0));
            return true;
        });
    }

    private interface Edit {
        boolean apply(AccessibilityInputConnection ic);
    }

    /** Runs edit on the main thread, where input starts and finishes, unless the field is refused. */
    private boolean run(String expectedPackage, Edit edit) {
        return Handoff.call(main::post, () -> {
            Editor to = editor;
            AccessibilityInputConnection ic = getCurrentInputConnection();
            return ic != null && to != null && to.refusal(expectedPackage) == null && edit.apply(ic);
        }, CALL_TIMEOUT_MS);
    }
}
