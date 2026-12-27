package app.androidtv.mcpserver.android;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.os.Build;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;

import app.androidtv.mcpserver.core.T;

/** What accessibility events and the service's life tell the server. */
public class TvAccessibilityServiceTest {
    private final TvAccessibilityService service = new TvAccessibilityService();

    public TvAccessibilityServiceTest() {
        Build.VERSION.SDK_INT = 34;
    }

    private void event(int type, String pkg, String cls, int changes) {
        SystemClock.now += 10;
        AccessibilityEvent e = new AccessibilityEvent();
        e.type = type;
        e.pkg = pkg;
        e.cls = cls;
        e.changes = changes;
        service.onAccessibilityEvent(e);
    }

    private static long lastChange() {
        return TvAccessibilityService.EVENTS.lastChangeAtMs();
    }

    public void testOnlyActivitiesComeToTheFront() {
        service.packages.activities.add("com.example.tv/com.example.tv.Main");
        event(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, "com.example.tv", "com.example.tv.Main", 0);
        T.eq("com.example.tv.Main", TvAccessibilityService.EVENTS.foreground()[1]);
        event(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, "com.example.tv", "android.app.Dialog", 0);
        T.eq("com.example.tv.Main", TvAccessibilityService.EVENTS.foreground()[1]);
        T.eq(SystemClock.now, lastChange()); // still a change
    }

    public void testOwnEventsAndAnnouncementsAreNoChange() {
        event(AccessibilityEvent.TYPE_VIEW_FOCUSED, "com.example.tv", null, 0);
        long before = lastChange();
        T.eq(SystemClock.now, before);
        event(AccessibilityEvent.TYPE_VIEW_FOCUSED, "app.androidtv.mcpserver", null, 0);
        event(AccessibilityEvent.TYPE_ANNOUNCEMENT, "com.example.tv", null, 0);
        T.eq(before, lastChange());
    }

    public void testNodesAreReadAnewOnlyAfterTheirTextChanged() {
        int content = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED;
        event(content, "com.example.tv", null, AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE);
        service.dropOutdatedNodes();
        T.eq(0, service.cleared);
        event(content, "com.example.tv", null, AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT);
        service.dropOutdatedNodes();
        service.dropOutdatedNodes();
        T.eq(1, service.cleared);
        T.eq(0, service.infoSet);
        Build.VERSION.SDK_INT = 29; // no clearCache before Android 13
        event(content, "com.example.tv", null, AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT);
        service.dropOutdatedNodes();
        T.eq(1, service.cleared);
        T.eq(1, service.infoSet);
    }

    public void testConnectedUntilUnboundOrReplaced() {
        service.onServiceConnected();
        T.check(TvAccessibilityService.get() == service, "connected");
        T.eq(AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR, service.info.flags);
        TvAccessibilityService next = new TvAccessibilityService();
        Build.VERSION.SDK_INT = 29;
        next.onServiceConnected();
        T.eq(0, next.info.flags); // Android 13+ only
        service.onDestroy(); // the old one ends late
        T.check(TvAccessibilityService.get() == next, "the new one stays");
        next.onUnbind(null);
        T.eq(null, TvAccessibilityService.get());
    }

    public void testConnectingStartsTheServer() {
        McpServerService.starts = 0;
        service.onServiceConnected();
        T.eq(1, McpServerService.starts);
        McpServerService.refusal = new IllegalStateException("startForegroundService() not allowed");
        try {
            service.onServiceConnected();
        } finally {
            McpServerService.refusal = null;
        }
        T.eq(2, McpServerService.starts);
        T.check(TvAccessibilityService.get() == service, "connected without the server");
        service.onUnbind(null);
    }
}
