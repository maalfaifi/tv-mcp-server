package app.androidtv.mcpserver.android;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;

import java.util.concurrent.ConcurrentHashMap;

import app.androidtv.mcpserver.core.UiEvents;

/**
 * The server's AccessibilityService: tree reading for snapshots, global BACK/HOME, and the events that drive
 * epochs and settling. Enabled by the user (or over adb). The MCP server runs whether or not it is connected;
 * tools that need it answer permission-missing while {@link #get()} is null. No key filtering in this stage.
 */
public final class TvAccessibilityService extends AccessibilityService {
    private static volatile TvAccessibilityService instance;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean taskActive;
    private TaskGlow glow;

    /** Worker and watchdog threads publish the desired state. Only the main thread owns windows. */
    public static void setTaskActive(boolean active) {
        taskActive = active;
        MAIN.post(() -> {
            TvAccessibilityService service = instance;
            if (service != null) service.syncGlow();
        });
    }

    private void syncGlow() {
        if (taskActive) {
            if (glow == null) glow = new TaskGlow(this);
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
        instance = this;
        syncGlow();
        EVENTS.changed(SystemClock.uptimeMillis());
        android.util.Log.i(AndroidLog.TAG, "accessibility service connected");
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
