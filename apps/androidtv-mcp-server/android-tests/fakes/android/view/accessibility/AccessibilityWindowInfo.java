package android.view.accessibility;

import android.graphics.Rect;

public final class AccessibilityWindowInfo {
    public static final int TYPE_APPLICATION = 1;
    public static final int TYPE_INPUT_METHOD = 2;
    public static final int TYPE_SYSTEM = 3;

    public int id;
    public int type = 1;
    public String title;
    public AccessibilityNodeInfo root;
    public int recycled;

    public int getId() {
        return id;
    }

    public int getType() {
        return type;
    }

    public int getLayer() {
        return id;
    }

    public CharSequence getTitle() {
        return title;
    }

    public boolean isFocused() {
        return true;
    }

    public boolean isActive() {
        return true;
    }

    public void getBoundsInScreen(Rect out) {
        out.right = 1920;
        out.bottom = 1080;
    }

    public AccessibilityNodeInfo getRoot() {
        return root;
    }

    public void recycle() {
        recycled++;
    }
}
