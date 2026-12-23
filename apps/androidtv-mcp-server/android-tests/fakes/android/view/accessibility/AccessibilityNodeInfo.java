package android.view.accessibility;

import android.graphics.Rect;

import java.util.ArrayList;
import java.util.List;

public class AccessibilityNodeInfo {
    public static final int ACTION_CLICK = 16;
    public static final int ACTION_COPY = 16384;
    public static final int ACTION_FOCUS = 1;
    public static final int ACTION_SET_TEXT = 2097152;

    public static final class AccessibilityAction {
        public static final AccessibilityAction ACTION_IME_ENTER = new AccessibilityAction(0x01020054);
        private final int id;

        public AccessibilityAction(int id) {
            this.id = id;
        }

        public int getId() {
            return id;
        }
    }

    public static final class CollectionInfo {
        public int getRowCount() {
            return 0;
        }

        public int getColumnCount() {
            return 0;
        }
    }

    public static final class CollectionItemInfo {}

    public static final class RangeInfo {}

    public long id;
    public String cls = "android.view.View";
    public String pkg = "com.example.tv";
    public String viewId;
    public String text;
    public String hint;
    public String description;
    public int inputType;
    public int maxLength = -1;
    public boolean password;
    public boolean editable;
    public boolean focusable;
    public boolean focused;
    public final List<AccessibilityAction> actions = new ArrayList<>();
    public final List<AccessibilityNodeInfo> children = new ArrayList<>();
    /** The app took the node away: its children cannot be read. */
    public boolean stale;
    public int recycled;

    public AccessibilityNodeInfo getChild(int i) {
        if (stale) throw new IllegalStateException("stale");
        return children.get(i);
    }

    public void getBoundsInScreen(Rect out) {
        out.right = 100;
        out.bottom = 50;
    }

    public void recycle() {
        recycled++;
    }

    public boolean isPassword() {
        return password;
    }

    public boolean isEditable() {
        return editable;
    }

    public boolean isFocusable() {
        return focusable;
    }

    public boolean isFocused() {
        return focused;
    }

    public boolean isAccessibilityFocused() {
        return false;
    }

    public boolean isClickable() {
        return false;
    }

    public boolean isLongClickable() {
        return false;
    }

    public boolean isCheckable() {
        return false;
    }

    public boolean isChecked() {
        return false;
    }

    public boolean isSelected() {
        return false;
    }

    public boolean isEnabled() {
        return false;
    }

    public boolean isScrollable() {
        return false;
    }

    public boolean isVisibleToUser() {
        return false;
    }

    public boolean isHeading() {
        return false;
    }

    public boolean isShowingHintText() {
        return false;
    }

    public CharSequence getClassName() {
        return cls;
    }

    public CharSequence getPackageName() {
        return pkg;
    }

    public String getViewIdResourceName() {
        return viewId;
    }

    public CharSequence getContentDescription() {
        return description;
    }

    public CharSequence getHintText() {
        return hint;
    }

    public CharSequence getText() {
        return text;
    }

    public CharSequence getPaneTitle() {
        return null;
    }

    public int getInputType() {
        return inputType;
    }

    public int getMaxTextLength() {
        return maxLength;
    }

    public CollectionInfo getCollectionInfo() {
        return null;
    }

    public CollectionItemInfo getCollectionItemInfo() {
        return null;
    }

    public RangeInfo getRangeInfo() {
        return null;
    }

    public List<AccessibilityAction> getActionList() {
        return actions;
    }

    public int getChildCount() {
        return children.size();
    }

    public long getSourceNodeId() {
        return id;
    }
}
