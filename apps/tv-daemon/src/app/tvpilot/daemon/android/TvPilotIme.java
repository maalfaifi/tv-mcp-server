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
        // inputType 0 = no editor (a plain view took focus): nothing to type into.
        startedAt = attribute != null && attribute.inputType != 0 ? SystemClock.uptimeMillis() : -1;
    }

    @Override
    public void onFinishInput() {
        startedAt = -1;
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

    /** Commits text into the attached field (replace: select everything first). Runs on the IME's thread. */
    static boolean commit(String text, boolean append) {
        return run(ic -> {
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

    /** The field's editor action (search, go, done...), else ENTER. */
    static boolean submit() {
        final int action = imeAction;
        return run(ic -> {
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

    private static boolean run(Edit edit) {
        final TvPilotIme ime = instance;
        if (ime == null) return false;
        final AtomicBoolean ok = new AtomicBoolean();
        final CountDownLatch done = new CountDownLatch(1);
        ime.main.post(() -> {
            try {
                InputConnection ic = ime.getCurrentInputConnection();
                ok.set(ic != null && startedAt >= 0 && edit.apply(ic));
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
