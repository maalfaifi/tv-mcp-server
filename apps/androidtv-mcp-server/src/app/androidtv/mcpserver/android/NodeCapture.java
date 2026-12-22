package app.androidtv.mcpserver.android;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.provider.Settings;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.lang.reflect.Method;
import java.util.List;

import app.androidtv.mcpserver.core.Device;
import app.androidtv.mcpserver.core.UiNode;
import app.androidtv.mcpserver.core.UiScreen;

/**
 * Copies the accessibility trees of all interactive windows into the plain {@link UiScreen} model. Everything
 * else (filtering, labels, rows, refs) happens in core. Sensitive field text is masked here, so a real
 * password never leaves this class.
 */
final class NodeCapture {
    static final int MAX_NODES = 4000;
    static final int MAX_DEPTH = 80;
    static final int MAX_TEXT = 2000;

    private static Method sourceNodeId;
    private static boolean sourceNodeIdTried;

    private int nodes;

    private NodeCapture() {}

    static UiScreen capture(AccessibilityService service) {
        return new NodeCapture().run(service);
    }

    private UiScreen run(AccessibilityService service) {
        UiScreen s = new UiScreen();
        s.takenAtMs = System.currentTimeMillis();
        Point size = screenSize(service);
        s.width = Math.max(1, size.x);
        s.height = Math.max(1, size.y);
        String[] fg = TvAccessibilityService.EVENTS.foreground();
        if (fg != null) {
            s.eventPackage = fg[0];
            s.eventActivity = fg[1];
        }
        s.imePackage = imePackage(service);
        String own = service.getPackageName();
        List<AccessibilityWindowInfo> windows = service.getWindows();
        for (AccessibilityWindowInfo w : windows) {
            try {
                UiScreen.Window out = new UiScreen.Window();
                out.id = w.getId();
                out.type = type(w.getType());
                out.layer = w.getLayer();
                CharSequence title = w.getTitle();
                out.title = title == null ? null : clip(title.toString());
                out.focused = w.isFocused();
                out.active = w.isActive();
                Rect r = new Rect();
                w.getBoundsInScreen(r);
                out.bounds = new int[] {r.left, r.top, r.right, r.bottom};
                AccessibilityNodeInfo root = w.getRoot();
                if (root != null) {
                    try {
                        CharSequence pkg = root.getPackageName();
                        out.packageName = pkg == null ? null : pkg.toString();
                        if (own.equals(out.packageName)) continue; // the server's own windows are never included
                        out.root = copy(root, 0);
                    } finally {
                        root.recycle();
                    }
                }
                s.windows.add(out);
            } finally {
                w.recycle();
            }
        }
        return s;
    }

    private UiNode copy(AccessibilityNodeInfo n, int depth) {
        nodes++;
        UiNode u = new UiNode();
        u.id = sourceId(n);
        CharSequence cls = n.getClassName();
        u.className = cls == null ? "" : cls.toString();
        CharSequence pkg = n.getPackageName();
        u.packageName = pkg == null ? null : pkg.toString();
        u.viewId = n.getViewIdResourceName();
        u.inputType = n.getInputType();
        u.maxLength = n.getMaxTextLength();
        u.password = n.isPassword();
        u.editable = n.isEditable();
        CharSequence desc = n.getContentDescription();
        u.contentDesc = desc == null ? null : clip(desc.toString());
        CharSequence hint = n.getHintText();
        u.hint = hint == null ? null : clip(hint.toString());
        CharSequence text = n.getText();
        if (u.isSensitive()) { // after everything isSensitive reads: hint, description, view id, length
            u.text = UiNode.mask(text); // the real value never leaves the TV
        } else {
            u.text = text == null ? null : clip(text.toString());
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) { // API 28; stays null on 8.x
            CharSequence pane = n.getPaneTitle();
            u.paneTitle = pane == null ? null : clip(pane.toString());
        }
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        u.bounds = new int[] {r.left, r.top, r.right, r.bottom};
        u.focusable = n.isFocusable();
        u.focused = n.isFocused();
        u.accessibilityFocused = n.isAccessibilityFocused();
        u.clickable = n.isClickable();
        u.longClickable = n.isLongClickable();
        u.checkable = n.isCheckable();
        u.checked = n.isChecked();
        u.selected = n.isSelected();
        u.enabled = n.isEnabled();
        u.scrollable = n.isScrollable();
        u.visible = n.isVisibleToUser();
        u.heading = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && n.isHeading(); // API 28
        u.showingHint = n.isShowingHintText();
        u.actions = actions(n);
        AccessibilityNodeInfo.CollectionInfo ci = n.getCollectionInfo();
        if (ci != null) {
            u.collectionRows = ci.getRowCount();
            u.collectionCols = ci.getColumnCount();
        }
        u.collectionItem = n.getCollectionItemInfo() != null;
        u.range = n.getRangeInfo() != null;
        int count = n.getChildCount();
        for (int i = 0; i < count && depth < MAX_DEPTH && nodes < MAX_NODES; i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c == null) continue;
            try {
                u.children.add(copy(c, depth + 1));
            } finally {
                c.recycle();
            }
        }
        return u;
    }

    /**
     * The node under root (inclusive) whose source id is nodeId, or null. Takes ownership of root: every node
     * except the returned one is recycled.
     */
    static AccessibilityNodeInfo find(AccessibilityNodeInfo root, String nodeId) {
        java.util.ArrayDeque<AccessibilityNodeInfo> queue = new java.util.ArrayDeque<>();
        queue.add(root);
        int seen = 0;
        AccessibilityNodeInfo found = null;
        try {
            while (!queue.isEmpty()) {
                AccessibilityNodeInfo n = queue.poll();
                if (found == null && seen++ < MAX_NODES && nodeId.equals(sourceId(n))) {
                    found = n;
                    continue;
                }
                try {
                    if (found == null && seen < MAX_NODES) {
                        for (int i = 0; i < n.getChildCount(); i++) {
                            AccessibilityNodeInfo c = n.getChild(i);
                            if (c != null) queue.add(c);
                        }
                    }
                } finally {
                    n.recycle();
                }
            }
        } catch (RuntimeException e) {
            // a node went stale mid-walk: recycle what is left and report not found
            for (AccessibilityNodeInfo n : queue) n.recycle();
            if (found != null) found.recycle();
            return null;
        }
        return found;
    }

    private static int actions(AccessibilityNodeInfo n) {
        int a = 0;
        List<AccessibilityNodeInfo.AccessibilityAction> list = n.getActionList();
        if (list == null) return 0;
        for (AccessibilityNodeInfo.AccessibilityAction action : list) {
            int id = action.getId();
            if (id == AccessibilityNodeInfo.ACTION_FOCUS) a |= UiNode.ACT_FOCUS;
            else if (id == AccessibilityNodeInfo.ACTION_CLICK) a |= UiNode.ACT_CLICK;
            else if (id == AccessibilityNodeInfo.ACTION_LONG_CLICK) a |= UiNode.ACT_LONG_CLICK;
            else if (id == AccessibilityNodeInfo.ACTION_SET_TEXT) a |= UiNode.ACT_SET_TEXT;
            else if (id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) a |= UiNode.ACT_SCROLL_FORWARD;
            else if (id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) a |= UiNode.ACT_SCROLL_BACKWARD;
            else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    && id == AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId()) a |= UiNode.ACT_IME_ENTER;
        }
        return a;
    }

    /** The Android action id for one of the UiNode.ACT_* that {@link Device#nodeAction} performs. */
    static int androidAction(int act) {
        switch (act) {
            case UiNode.ACT_FOCUS:
                return AccessibilityNodeInfo.ACTION_FOCUS;
            case UiNode.ACT_CLICK:
                return AccessibilityNodeInfo.ACTION_CLICK;
            case UiNode.ACT_IME_ENTER:
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    return AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId();
                }
                break;
            default:
                break;
        }
        throw new IllegalArgumentException("no such node action: " + act);
    }

    /**
     * The node's source id (accessibility view id + virtual descendant id) via the hidden getSourceNodeId; if
     * that is blocked, the node's hashCode, which Android derives from the same ids plus the window id.
     */
    private static String sourceId(AccessibilityNodeInfo n) {
        if (!sourceNodeIdTried) {
            sourceNodeIdTried = true;
            try {
                sourceNodeId = AccessibilityNodeInfo.class.getMethod("getSourceNodeId");
            } catch (Throwable t) {
                sourceNodeId = null;
            }
        }
        if (sourceNodeId != null) {
            try {
                return Long.toHexString((Long) sourceNodeId.invoke(n));
            } catch (Throwable t) {
                sourceNodeId = null;
            }
        }
        return "h" + Integer.toHexString(n.hashCode());
    }

    private static String type(int t) {
        switch (t) {
            case AccessibilityWindowInfo.TYPE_APPLICATION: return "app";
            case AccessibilityWindowInfo.TYPE_INPUT_METHOD: return "ime";
            case AccessibilityWindowInfo.TYPE_SYSTEM: return "system";
            case AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY: return "overlay";
            case AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER: return "divider";
            default: return "unknown";
        }
    }

    static String imePackage(Context context) {
        String id = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        if (id == null || id.isEmpty()) return null;
        int slash = id.indexOf('/');
        return slash > 0 ? id.substring(0, slash) : id;
    }

    static Point screenSize(Context context) {
        Point size = new Point(1920, 1080);
        DisplayManager dm = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
        Display display = dm.getDisplay(Display.DEFAULT_DISPLAY);
        if (display != null) display.getRealSize(size);
        return size;
    }

    private static String clip(String s) {
        return s.length() <= MAX_TEXT ? s : s.substring(0, MAX_TEXT);
    }
}
