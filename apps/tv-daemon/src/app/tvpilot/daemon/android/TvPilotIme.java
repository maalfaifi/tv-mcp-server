package app.tvpilot.daemon.android;

import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;

import app.tvpilot.daemon.core.Device;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The TVPilot keyboard, with no visible keys. tv_type makes it the active input method only while it commits
 * text into a field that refuses accessibility set-text (core {@code ImeSwitch} switches back afterwards).
 * Committed text is never logged or kept.
 */
public final class TvPilotIme extends InputMethodService {
    static final String ID = "app.tvpilot.daemon/.android.TvPilotIme";
    private static final long CALL_TIMEOUT_MS = 3000;

    private static volatile TvPilotIme instance;
    private static volatile long startedAt = -1;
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

    /** True when a field's input started at or after sinceMs (uptime clock). */
    static boolean attached(long sinceMs) {
        TvPilotIme ime = instance;
        long at = startedAt;
        return ime != null && at >= 0 && at >= sinceMs && ime.getCurrentInputConnection() != null;
    }

    /** The attached editor, or null when none is attached. */
    static Device.ImeEditor editor() {
        if (instance == null || startedAt < 0) return null;
        return new Device.ImeEditor(editorInputType, editorPackage);
    }

    /**
     * Commits text into the attached field (replace: select everything first). Runs on the IME's thread.
     * Refuses password/PIN editors and editors of another package than expectedPackage.
     */
    static boolean commit(String text, boolean append, String expectedPackage) {
        return run(expectedPackage, ic -> {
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
        });
    }

    /** The field's editor action (search, go, done...), else ENTER. Refuses editors as {@link #commit} does. */
    static boolean submit(String expectedPackage) {
        final int action = imeAction;
        return run(expectedPackage, ic -> {
            if (action != EditorInfo.IME_ACTION_UNSPECIFIED && action != EditorInfo.IME_ACTION_NONE) {
                return ic.performEditorAction(action);
            }
            long now = SystemClock.uptimeMillis();
            boolean down = ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0));
            boolean up = ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0));
            return down && up;
        });
    }

    private interface Edit {
        boolean apply(InputConnection ic);
    }

    private static boolean run(String expectedPackage, Edit edit) {
        final TvPilotIme ime = instance;
        if (ime == null) return false;
        final AtomicBoolean ok = new AtomicBoolean();
        final CountDownLatch done = new CountDownLatch(1);
        ime.main.post(() -> {
            try {
                InputConnection ic = ime.getCurrentInputConnection();
                EditorInfo ei = ime.getCurrentInputEditorInfo();
                // Never type into a password/PIN editor or another app's editor, whatever the daemon asked.
                boolean allowed = ei != null && startedAt >= 0
                        && new Device.ImeEditor(editorInputType, editorPackage).refusal(expectedPackage) == null
                        && new Device.ImeEditor(ei.inputType, ei.packageName).refusal(expectedPackage) == null;
                ok.set(ic != null && allowed && edit.apply(ic));
            } catch (RuntimeException e) {
                ok.set(false);
            } finally {
                done.countDown();
            }
        });
        try {
            return done.await(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS) && ok.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
