package app.androidtv.mcpserver.android.legacy;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;

import app.androidtv.mcpserver.android.AndroidDevice;
import app.androidtv.mcpserver.android.AndroidLog;
import app.androidtv.mcpserver.android.MainActivity;
import app.androidtv.mcpserver.android.TvAccessibilityService;
import app.androidtv.mcpserver.core.UiNode;
import app.androidtv.mcpserver.core.UiScreen;
import app.androidtv.mcpserver.core.legacy.FullAccessDevice;

/**
 * {@link FullAccessDevice} on the TV: the tree, clicks and scrolls through {@link AndroidDevice} (the server's
 * AccessibilityService), Settings pages started from the service's context, Settings.Global for the two switches.
 */
final class AndroidFullAccessDevice implements FullAccessDevice {
    private final Context context;
    private final AndroidDevice device;

    AndroidFullAccessDevice(Context context) {
        this.context = context.getApplicationContext();
        this.device = new AndroidDevice(context);
    }

    @Override
    public boolean accessibility() {
        return device.accessibility();
    }

    @Override
    public UiScreen capture() {
        return device.capture();
    }

    @Override
    public boolean click(int windowId, String nodeId) {
        return device.nodeAction(windowId, nodeId, UiNode.ACT_CLICK);
    }

    @Override
    public boolean scrollForward(int windowId, String nodeId) {
        return device.nodeAction(windowId, nodeId, UiNode.ACT_SCROLL_FORWARD);
    }

    @Override
    public String open(Page page) {
        String action = page == Page.DEVICE_INFO ? Settings.ACTION_DEVICE_INFO_SETTINGS
                : page == Page.DEVELOPMENT ? Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
                : Settings.ACTION_SETTINGS;
        Intent i = new Intent(action);
        ResolveInfo ri = context.getPackageManager().resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
        if (ri == null || ri.activityInfo == null) return null;
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        try {
            start(i);
        } catch (RuntimeException e) {
            return null;
        }
        return ri.activityInfo.packageName;
    }

    @Override
    public boolean developerOptionsEnabled() {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1;
    }

    @Override
    public boolean adbEnabled() {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1;
    }

    @Override
    public String buildDisplay() {
        return Build.DISPLAY;
    }

    @Override
    public void returnToApp() {
        Intent i = new Intent(context, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            start(i);
        } catch (RuntimeException e) {
            android.util.Log.w(AndroidLog.TAG, "full access: could not return to the server's screen", e);
        }
    }

    @Override
    public long uptimeMs() {
        return SystemClock.uptimeMillis();
    }

    @Override
    public void sleep(long ms) throws InterruptedException {
        Thread.sleep(ms);
    }

    /** From the accessibility service's context when connected (allowed from the background), else the app's. */
    private void start(Intent i) {
        TvAccessibilityService s = TvAccessibilityService.get();
        (s != null ? s : context).startActivity(i);
    }
}
