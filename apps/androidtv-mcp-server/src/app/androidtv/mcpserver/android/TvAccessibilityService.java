package app.androidtv.mcpserver.android;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.InputMethod;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import app.androidtv.mcpserver.core.TextInput;
import app.androidtv.mcpserver.core.UiEvents;

/**
 * The server's AccessibilityService: tree reading for snapshots, global BACK/HOME, and the events that drive
 * epochs and settling. Enabled by the user (or over adb). The MCP server runs whether or not it is connected;
 * tools that need it answer permission-missing while {@link #get()} is null. No key filtering in this stage.
 */
public final class TvAccessibilityService extends AccessibilityService {
    private static volatile TvAccessibilityService instance;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean glowOn;
    private EdgeGlow glow;
    /** Android's node cache may hold outdated text, see {@link #dropOutdatedNodes()}. */
    private final AtomicBoolean outdated = new AtomicBoolean();

    /** Tool and timer threads publish the desired state. Only the main thread owns windows. */
    public static void setGlow(boolean on) {
        glowOn = on;
        MAIN.post(() -> {
            TvAccessibilityService service = instance;
            if (service != null) service.syncGlow();
        });
    }

    private void syncGlow() {
        if (glowOn) {
            if (glow == null) glow = new EdgeGlow(this);
            glow.show();
        } else if (glow != null) {
            glow.hide();
        }
    }

    private void disconnect() {
        if (instance == this) instance = null;
        if (glow != null) glow.remove();
        glow = null;
    }

    /** Static so tools keep a consistent view across service reconnects. */
    static final UiEvents EVENTS = new UiEvents();
    private static final ConcurrentHashMap<String, Boolean> IS_ACTIVITY = new ConcurrentHashMap<>();

    /** The connected service, or null when accessibility is off. */
    public static TvAccessibilityService get() {
        return instance;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Set here, not in the service's XML, which older versions read too.
            AccessibilityServiceInfo info = getServiceInfo();
            info.flags |= AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR;
            setServiceInfo(info);
        }
        instance = this;
        syncGlow();
        EVENTS.changed(SystemClock.uptimeMillis());
        android.util.Log.i(AndroidLog.TAG, "accessibility service connected");
        startServer();
    }

    /** A TV that kills the app (TCL's guard, after boot) brings back only this service, not the server. */
    private void startServer() {
        try {
            McpServerService.start(this);
        } catch (IllegalStateException e) { // Android 12+ may refuse it to an app in the background
            android.util.Log.w(AndroidLog.TAG, "server not started", e);
        }
    }

    @Override
    public InputMethod onCreateInputMethod() {
        return new AccessibilityEditor(this);
    }

    /** Typing into the focused field; null before Android 13. */
    TextInput textInput() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ? (AccessibilityEditor) getInputMethod() : null;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        disconnect();
        android.util.Log.i(AndroidLog.TAG, "accessibility service unbound");
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        disconnect();
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        CharSequence pkg = event.getPackageName();
        if (pkg != null && pkg.toString().equals(getPackageName())) return;
        long now = SystemClock.uptimeMillis();
        switch (event.getEventType()) {
            case AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED:
                CharSequence cls = event.getClassName();
                if (pkg != null && cls != null && isActivity(pkg.toString(), cls.toString())) {
                    EVENTS.activity(pkg.toString(), cls.toString(), now);
                } else {
                    EVENTS.changed(now);
                }
                break;
            case AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED:
                if ((event.getContentChangeTypes() & AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE) == 0) {
                    outdated.set(true);
                }
                EVENTS.changed(now);
                break;
            case AccessibilityEvent.TYPE_WINDOWS_CHANGED:
            case AccessibilityEvent.TYPE_VIEW_SCROLLED:
            case AccessibilityEvent.TYPE_VIEW_FOCUSED:
            case AccessibilityEvent.TYPE_VIEW_SELECTED:
            case AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED:
            case AccessibilityEvent.TYPE_VIEW_CLICKED:
                EVENTS.changed(now);
                break;
            default:
                break; // hover, announcements, notifications: not screen changes
        }
    }

    /**
     * Clears Android's cache of the screen's nodes if it may be outdated. When several texts change together (a row
     * scrolls by giving its cards new titles), one event names only their common parent, and Android refreshes that
     * node alone: its children keep their old text. Only then, as reading everything anew takes longer.
     */
    void dropOutdatedNodes() {
        if (!outdated.getAndSet(false)) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clearCache();
        } else {
            setServiceInfo(getServiceInfo()); // changes nothing, but clears the cache too
        }
    }

    @Override
    public void onInterrupt() {}

    /** Window-state events also come for dialogs and plain views; only real activities define an epoch. */
    private boolean isActivity(String pkg, String cls) {
        String key = pkg + "/" + cls;
        Boolean known = IS_ACTIVITY.get(key);
        if (known != null) return known;
        boolean is;
        try {
            getPackageManager().getActivityInfo(new ComponentName(pkg, cls), 0);
            is = true;
        } catch (PackageManager.NameNotFoundException e) {
            is = false;
        } catch (RuntimeException e) {
            is = false;
        }
        if (IS_ACTIVITY.size() < 2000) IS_ACTIVITY.put(key, is);
        return is;
    }
}
