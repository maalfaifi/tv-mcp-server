package android.accessibilityservice;

import android.content.Context;
import android.content.Intent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.List;

public abstract class AccessibilityService extends Context {
    public final List<AccessibilityWindowInfo> windows = new ArrayList<>();
    public final AccessibilityServiceInfo info = new AccessibilityServiceInfo();
    /** How often the node cache was cleared: directly, and by setting the service's info. */
    public int cleared;
    public int infoSet;

    public abstract void onAccessibilityEvent(AccessibilityEvent event);

    public abstract void onInterrupt();

    protected void onServiceConnected() {}

    public boolean onUnbind(Intent intent) {
        return false;
    }

    public void onDestroy() {}

    public InputMethod onCreateInputMethod() {
        return null;
    }

    public List<AccessibilityWindowInfo> getWindows() {
        return windows;
    }

    public final AccessibilityServiceInfo getServiceInfo() {
        return info;
    }

    public final void setServiceInfo(AccessibilityServiceInfo i) {
        infoSet++;
    }

    public final boolean clearCache() {
        cleared++;
        return true;
    }
}
