package android.accessibilityservice;

import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.SurroundingText;
import android.view.inputmethod.TextAttribute;

import java.util.ArrayList;
import java.util.List;

/** Connected to one text field. */
public class InputMethod {
    /** What the field holds. */
    public String field = "";
    /** The app does not tell what its field holds. */
    public boolean silent;
    /** The field ignores typing. */
    public boolean deaf;
    public final List<String> calls = new ArrayList<>();
    private final AccessibilityInputConnection connection = new AccessibilityInputConnection();
    private int start;
    private int end;

    public InputMethod(AccessibilityService service) {}

    public final AccessibilityInputConnection getCurrentInputConnection() {
        return connection;
    }

    public void onStartInput(EditorInfo info, boolean restarting) {}

    public void onFinishInput() {}

    public final class AccessibilityInputConnection {
        public SurroundingText getSurroundingText(int before, int after, int flags) {
            return silent ? null : new SurroundingText(field, start, end, 0);
        }

        public void setSelection(int from, int to) {
            start = from;
            end = to;
        }

        public void performContextMenuAction(int id) {
            calls.add("menu " + id);
            start = 0;
            end = field.length();
        }

        public void commitText(CharSequence text, int cursor, TextAttribute attribute) {
            calls.add("commit " + text);
            if (!deaf) field = field.substring(0, start) + text + field.substring(end);
        }

        public void performEditorAction(int action) {
            calls.add("action " + action);
        }

        public void sendKeyEvent(KeyEvent event) {
            calls.add("key " + event.action + " " + event.code);
        }
    }
}
