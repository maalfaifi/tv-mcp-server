package app.androidtv.mcpserver.android.legacy;

import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;

import app.androidtv.mcpserver.core.Handoff;
import app.androidtv.mcpserver.core.legacy.ServerIme;

/**
 * The server keyboard, with no visible keys. tv_type makes it the active input method only while it commits
 * text into a field that refuses accessibility set-text ({@code ImeSwitch} switches it on and back).
 * Committed text is never logged or kept. When a field starts input while tv_type is not typing through it
 * (unarmed), it switches itself away to the previous input method.
 */
public final class TvmcpIme extends InputMethodService {
    /** The running IME, for the server's threads. */
    public static final ServerIme INPUT = new ServerIme() {
        @Override
        public String id() {
            return "app.androidtv.mcpserver/.android.legacy.TvmcpIme";
        }

        @Override
        public void arm(boolean on) {
            armedAt = SystemClock.uptimeMillis();
            armed = on;
        }

        @Override
        public boolean attached(long sinceMs) {
            TvmcpIme ime = instance;
            long at = startedAt;
            return ime != null && at >= 0 && at >= Math.max(sinceMs, armedAt) && ime.getCurrentInputConnection() != null;
        }

        @Override
        public Editor editor() {
            return instance == null || startedAt < 0 ? null : new Editor(editorInputType, editorPackage);
        }

        @Override
        public boolean commit(String text, boolean append, String expectedPackage) {
            return run(expectedPackage, ic -> type(ic, text, append));
        }

        @Override
        public boolean submit(String expectedPackage) {
            final int action = imeAction;
            return run(expectedPackage, ic -> press(ic, action));
        }
    };
    private static final long CALL_TIMEOUT_MS = 3000;

    private static volatile TvmcpIme instance;
    private static volatile long startedAt = -1;
    /** How long after an unarmed input start the IME waits before switching away (an arm racing it wins). */
    private static final long SWITCH_AWAY_DELAY_MS = 300;
    /** True while tv_type types through this IME; when false, the IME switches itself away. */
    private static volatile boolean armed;
    private static volatile long armedAt;
    private static volatile int imeAction;
    /** The attached editor's EditorInfo inputType and package (onStartInput), checked before every edit. */
    private static volatile int editorInputType;
    private static volatile String editorPackage;
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        startedAt = -1;
        super.onDestroy();
    }

    @Override
    public void onStartInput(EditorInfo attribute, boolean restarting) {
        super.onStartInput(attribute, restarting);
        imeAction = attribute == null ? EditorInfo.IME_ACTION_UNSPECIFIED
                : attribute.imeOptions & EditorInfo.IME_MASK_ACTION;
        editorInputType = attribute == null ? 0 : attribute.inputType;
        editorPackage = attribute == null ? null : attribute.packageName;
        // inputType 0 = no editor (a plain view took focus): nothing to type into.
        startedAt = attribute != null && attribute.inputType != 0 ? SystemClock.uptimeMillis() : -1;
        if (!armed && startedAt >= 0) {
            // Nobody is typing through us: the user was left on a keyboard with no keys (a crash, a failed
            // switch back). Give the field back to another input method.
            main.postDelayed(() -> {
                if (!armed && startedAt >= 0) switchAway();
            }, SWITCH_AWAY_DELAY_MS);
        }
    }

    /** Switches to the previous input method, else the next one (API 28+; earlier the server's recovery does). */
    private void switchAway() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return;
        try {
            if (switchToPreviousInputMethod()) return;
        } catch (RuntimeException e) {
            // fall through to the next one
        }
        try {
            switchToNextInputMethod(false);
        } catch (RuntimeException e) {
            // nothing more the IME can do; tv_info's recovery switches back over the link
        }
    }

    @Override
    public void onFinishInput() {
        startedAt = -1;
        editorInputType = 0;
        editorPackage = null;
        super.onFinishInput();
    }

    @Override
    public boolean onEvaluateInputViewShown() {
        return false; // no keys on screen
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    /** Replace: selects everything first. */
    private static boolean type(InputConnection ic, String text, boolean append) {
        ic.beginBatchEdit();
        try {
            ExtractedText et = ic.getExtractedText(new ExtractedTextRequest(), 0);
            int len = et == null || et.text == null ? -1 : et.text.length();
            if (len >= 0) {
                int start = et.startOffset;
                if (append) ic.setSelection(start + len, start + len);
                else ic.setSelection(start, start + len);
            } else if (!append) {
                ic.performContextMenuAction(android.R.id.selectAll);
            }
            return ic.commitText(text, 1);
        } finally {
            ic.endBatchEdit();
        }
    }

    /** The field's editor action, else ENTER. */
    private static boolean press(InputConnection ic, int action) {
        if (action != EditorInfo.IME_ACTION_UNSPECIFIED && action != EditorInfo.IME_ACTION_NONE) {
            return ic.performEditorAction(action);
        }
        long now = SystemClock.uptimeMillis();
        boolean down = ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0));
        boolean up = ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0));
        return down && up;
    }

    private interface Edit {
        boolean apply(InputConnection ic);
    }

    /** Runs edit on the IME's thread, unless the editor is refused. */
    private static boolean run(String expectedPackage, Edit edit) {
        final TvmcpIme ime = instance;
        if (ime == null) return false;
        // An edit that has not started within the timeout is dropped, never applied late (core Handoff).
        return Handoff.call(ime.main::post, () -> {
            InputConnection ic = ime.getCurrentInputConnection();
            EditorInfo ei = ime.getCurrentInputEditorInfo();
            // Never type into a password/PIN editor or another app's editor, whatever the server asked.
            boolean allowed = ei != null && startedAt >= 0
                    && new ServerIme.Editor(editorInputType, editorPackage).refusal(expectedPackage) == null
                    && new ServerIme.Editor(ei.inputType, ei.packageName).refusal(expectedPackage) == null;
            return ic != null && allowed && edit.apply(ic);
        }, CALL_TIMEOUT_MS);
    }
}
