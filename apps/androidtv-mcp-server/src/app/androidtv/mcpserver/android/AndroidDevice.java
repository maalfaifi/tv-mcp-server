package app.androidtv.mcpserver.android;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.androidtv.mcpserver.core.Device;
import app.androidtv.mcpserver.core.UiNode;
import app.androidtv.mcpserver.core.UiScreen;

/**
 * {@link Device} on the TV: the AccessibilityService for the tree, global actions and activity starts (an
 * enabled accessibility service is exempt from Android 10's background activity-start limits), PackageManager
 * for apps and links.
 */
public final class AndroidDevice implements Device {
    private final Context context;

    public AndroidDevice(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public void setTaskActive(boolean active) {
        TvAccessibilityService.setTaskActive(active);
    }

    @Override
    public boolean accessibility() {
        return TvAccessibilityService.get() != null;
    }

    @Override
    public UiScreen capture() {
        TvAccessibilityService s = TvAccessibilityService.get();
        return s == null ? null : NodeCapture.capture(s);
    }

    @Override
    public long uptimeMs() {
        return SystemClock.uptimeMillis();
    }

    @Override
    public long elapsedRealtimeMs() {
        return SystemClock.elapsedRealtime();
    }

    @Override
    public long lastChangeMs() {
        return TvAccessibilityService.EVENTS.lastChangeAtMs();
    }

    @Override
    public String foregroundPackage() {
        String[] fg = TvAccessibilityService.EVENTS.foreground();
        return fg == null ? null : fg[0];
    }

    @Override
    public String ownScreen() {
        return MainActivity.inFront() ? context.getPackageName() : null;
    }

    @Override
    public int uidOf(String pkg) {
        try {
            return context.getPackageManager().getApplicationInfo(pkg, 0).uid;
        } catch (PackageManager.NameNotFoundException e) {
            return -1;
        }
    }

    @Override
    public void sleep(long ms) throws InterruptedException {
        Thread.sleep(ms);
    }

    @Override
    public List<App> launcherApps() {
        PackageManager pm = context.getPackageManager();
        Map<String, App> apps = new LinkedHashMap<>();
        for (String category : new String[] {Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (ResolveInfo ri : pm.queryIntentActivities(i, 0)) {
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(context.getPackageName()) || apps.containsKey(pkg)) continue;
                ApplicationInfo ai = ri.activityInfo.applicationInfo;
                boolean system = (ai.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
                CharSequence label = ai.loadLabel(pm);
                apps.put(pkg, new App(pkg, label == null ? pkg : label.toString(), system));
            }
        }
        return new ArrayList<>(apps.values());
    }

    @Override
    public String appLabel(String pkg) {
        try {
            PackageManager pm = context.getPackageManager();
            CharSequence l = pm.getApplicationInfo(pkg, 0).loadLabel(pm);
            return l == null ? null : l.toString();
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    @Override
    public String launcherPackage() {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo ri = context.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
        if (ri == null || ri.activityInfo == null || "android".equals(ri.activityInfo.packageName)) return null;
        return ri.activityInfo.packageName;
    }

    @Override
    public boolean launch(String pkg) {
        PackageManager pm = context.getPackageManager();
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = pm.getLaunchIntentForPackage(pkg);
        if (i == null) return false;
        start(i);
        return true;
    }

    @Override
    public String resolveLink(String uri, String pkg) {
        Intent i = view(uri, pkg);
        PackageManager pm = context.getPackageManager();
        ResolveInfo best = pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
        if (best != null && best.activityInfo != null && !"android".equals(best.activityInfo.packageName)) {
            return best.activityInfo.packageName;
        }
        // No default (the resolver would ask): take the highest-priority handler instead of showing a chooser.
        List<ResolveInfo> all = pm.queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY);
        return all.isEmpty() ? null : all.get(0).activityInfo.packageName;
    }

    @Override
    public void openLink(String uri, String handler) {
        start(view(uri, handler));
    }

    @Override
    public boolean globalAction(String which) {
        TvAccessibilityService s = TvAccessibilityService.get();
        if (s == null) return false;
        return s.performGlobalAction("home".equals(which) ? AccessibilityService.GLOBAL_ACTION_HOME
                : AccessibilityService.GLOBAL_ACTION_BACK);
    }

    /**
     * The root node of the window with this id, or null. Every window info is recycled, whatever happens; the
     * caller owns the root (NodeCapture.find takes it over and recycles it).
     */
    private static AccessibilityNodeInfo rootOf(TvAccessibilityService s, int windowId) {
        List<AccessibilityWindowInfo> windows = s.getWindows();
        AccessibilityNodeInfo root = null;
        try {
            for (AccessibilityWindowInfo w : windows) {
                if (root == null && w.getId() == windowId) root = w.getRoot();
            }
        } finally {
            for (AccessibilityWindowInfo w : windows) w.recycle();
        }
        return root;
    }

    @Override
    public boolean nodeAction(int windowId, String nodeId, int action) {
        TvAccessibilityService s = TvAccessibilityService.get();
        if (s == null) return false;
        AccessibilityNodeInfo root = rootOf(s, windowId);
        if (root == null) return false;
        AccessibilityNodeInfo n = NodeCapture.find(root, nodeId);
        if (n == null) return false;
        try {
            return n.performAction(action == UiNode.ACT_CLICK ? AccessibilityNodeInfo.ACTION_CLICK
                    : action == UiNode.ACT_SCROLL_FORWARD ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    : AccessibilityNodeInfo.ACTION_FOCUS);
        } finally {
            n.recycle();
        }
    }

    @Override
    public boolean setText(int windowId, String nodeId, String text) {
        TvAccessibilityService s = TvAccessibilityService.get();
        if (s == null) return false;
        AccessibilityNodeInfo root = rootOf(s, windowId);
        if (root == null) return false;
        AccessibilityNodeInfo n = NodeCapture.find(root, nodeId);
        if (n == null) return false;
        try {
            if (n.isPassword()) return false; // the floor refuses these first; never type a secret here either
            android.os.Bundle args = new android.os.Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        } finally {
            n.recycle();
        }
    }

    @Override
    public String imeId() {
        return TvmcpIme.ID;
    }

    @Override
    public void imeArm(boolean armed) {
        TvmcpIme.arm(armed);
    }

    @Override
    public boolean imeAttached(long sinceMs) {
        return TvmcpIme.attached(sinceMs);
    }

    @Override
    public ImeEditor imeEditor() {
        return TvmcpIme.editor();
    }

    @Override
    public boolean imeCommit(String text, boolean append, String expectedPackage) {
        return TvmcpIme.commit(text, append, expectedPackage);
    }

    @Override
    public boolean imeSubmit(String expectedPackage) {
        return TvmcpIme.submit(expectedPackage);
    }

    private static Intent view(String uri, String pkg) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
        i.addCategory(Intent.CATEGORY_BROWSABLE);
        if (pkg != null) i.setPackage(pkg);
        return i;
    }

    /** Starts from the accessibility service's context when connected (allowed from the background). */
    private void start(Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        TvAccessibilityService s = TvAccessibilityService.get();
        (s != null ? s : context).startActivity(i);
    }
}
