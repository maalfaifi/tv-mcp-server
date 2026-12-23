package app.androidtv.mcpserver.android;

import android.os.Build;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import app.androidtv.mcpserver.core.T;
import app.androidtv.mcpserver.core.UiNode;
import app.androidtv.mcpserver.core.UiScreen;

/** What of the screen reaches the server, and what never does. */
public class NodeCaptureTest {
    private final TvAccessibilityService service = new TvAccessibilityService();

    public NodeCaptureTest() {
        Build.VERSION.SDK_INT = 34;
    }

    private static AccessibilityNodeInfo node(long id, String text) {
        AccessibilityNodeInfo n = new AccessibilityNodeInfo();
        n.id = id;
        n.text = text;
        return n;
    }

    private AccessibilityWindowInfo window(int type, AccessibilityNodeInfo root) {
        AccessibilityWindowInfo w = new AccessibilityWindowInfo();
        w.id = service.windows.size() + 1;
        w.type = type;
        w.root = root;
        service.windows.add(w);
        return w;
    }

    private UiNode only(AccessibilityNodeInfo n) {
        service.windows.clear();
        window(AccessibilityWindowInfo.TYPE_APPLICATION, n);
        return NodeCapture.capture(service).windows.get(0).root;
    }

    public void testSecretsAreMasked() {
        AccessibilityNodeInfo password = node(1, "hunter2");
        password.password = true;
        T.eq(UiNode.mask("hunter2"), only(password).text);
        AccessibilityNodeInfo pin = node(1, "4711");
        pin.editable = true;
        pin.hint = "Enter PIN";
        T.eq(UiNode.mask("4711"), only(pin).text);
        AccessibilityNodeInfo byId = node(1, "4711");
        byId.editable = true;
        byId.viewId = "com.example.tv:id/pin_entry";
        T.eq(UiNode.mask("4711"), only(byId).text);
        T.eq("Trailer", only(node(1, "Trailer")).text);
    }

    public void testOwnWindowsAreLeftOut() {
        AccessibilityNodeInfo own = node(1, "the token");
        own.pkg = "app.androidtv.mcpserver";
        AccessibilityWindowInfo w = window(AccessibilityWindowInfo.TYPE_APPLICATION, own);
        window(AccessibilityWindowInfo.TYPE_APPLICATION, node(2, "Home"));
        UiScreen s = NodeCapture.capture(service);
        T.eq(1, s.windows.size());
        T.eq("com.example.tv", s.windows.get(0).packageName);
        T.eq(1, own.recycled);
        T.eq(1, w.recycled);
    }

    public void testWindowsAndTree() {
        AccessibilityNodeInfo root = node(0x10, null);
        AccessibilityNodeInfo child = node(0x1f, "Play");
        child.focusable = true;
        child.focused = true;
        root.children.add(child);
        window(AccessibilityWindowInfo.TYPE_APPLICATION, root).title = "Movies";
        window(AccessibilityWindowInfo.TYPE_INPUT_METHOD, null);
        window(AccessibilityWindowInfo.TYPE_SYSTEM, null);
        UiScreen s = NodeCapture.capture(service);
        T.eq("Movies", s.windows.get(0).title);
        T.eq("app", s.windows.get(0).type);
        T.eq("ime", s.windows.get(1).type);
        T.eq("system", s.windows.get(2).type);
        T.eq("com.example.keyboard", s.imePackage);
        T.eq(1920, s.width);
        UiNode play = s.windows.get(0).root.children.get(0);
        T.eq("1f", play.id);
        T.eq("Play", play.text);
        T.check(play.focusable && play.focused, "focus");
        T.eq(1, child.recycled);
    }

    public void testActions() {
        AccessibilityNodeInfo n = node(1, "x");
        int enter = AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId();
        for (int id : new int[] {AccessibilityNodeInfo.ACTION_FOCUS, AccessibilityNodeInfo.ACTION_CLICK,
                AccessibilityNodeInfo.ACTION_SET_TEXT, enter, AccessibilityNodeInfo.ACTION_COPY}) {
            n.actions.add(new AccessibilityNodeInfo.AccessibilityAction(id));
        }
        int basic = UiNode.ACT_FOCUS | UiNode.ACT_CLICK | UiNode.ACT_SET_TEXT;
        T.eq(basic | UiNode.ACT_IME_ENTER, only(n).actions);
        T.eq(AccessibilityNodeInfo.ACTION_FOCUS, NodeCapture.androidAction(UiNode.ACT_FOCUS));
        T.eq(AccessibilityNodeInfo.ACTION_CLICK, NodeCapture.androidAction(UiNode.ACT_CLICK));
        T.eq(enter, NodeCapture.androidAction(UiNode.ACT_IME_ENTER));
        Build.VERSION.SDK_INT = 29; // no enter action before Android 11
        T.eq(basic, only(n).actions);
        T.throwsA(IllegalArgumentException.class, () -> NodeCapture.androidAction(UiNode.ACT_IME_ENTER));
    }

    public void testAnEndlessTreeIsCut() {
        AccessibilityNodeInfo loop = node(1, "x");
        loop.children.add(loop);
        int depth = 0;
        for (UiNode n = only(loop); !n.children.isEmpty(); n = n.children.get(0)) depth++;
        T.eq(NodeCapture.MAX_DEPTH, depth);
    }

    public void testFindKeepsOnlyTheNodeItReturns() {
        AccessibilityNodeInfo root = node(1, null);
        AccessibilityNodeInfo a = node(0xa, "a");
        AccessibilityNodeInfo b = node(0xb, "b");
        root.children.add(a);
        root.children.add(b);
        T.check(NodeCapture.find(root, "b") == b, "found");
        T.eq(1, root.recycled);
        T.eq(1, a.recycled);
        T.eq(0, b.recycled);
        T.eq(null, NodeCapture.find(root, "c"));
        root.stale = true;
        T.eq(null, NodeCapture.find(root, "b"));
    }
}
