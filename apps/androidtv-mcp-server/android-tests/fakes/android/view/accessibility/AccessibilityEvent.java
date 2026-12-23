package android.view.accessibility;

public final class AccessibilityEvent {
    public static final int CONTENT_CHANGE_TYPE_SUBTREE = 1;
    public static final int CONTENT_CHANGE_TYPE_TEXT = 2;
    public static final int TYPE_ANNOUNCEMENT = 16384;
    public static final int TYPE_VIEW_FOCUSED = 8;
    public static final int TYPE_WINDOW_CONTENT_CHANGED = 2048;
    public static final int TYPE_WINDOW_STATE_CHANGED = 32;

    public int type;
    public String pkg;
    public String cls;
    public int changes;

    public int getEventType() {
        return type;
    }

    public CharSequence getPackageName() {
        return pkg;
    }

    public CharSequence getClassName() {
        return cls;
    }

    public int getContentChangeTypes() {
        return changes;
    }
}
