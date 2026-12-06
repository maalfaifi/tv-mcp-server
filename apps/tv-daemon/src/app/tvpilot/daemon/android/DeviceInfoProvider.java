package app.tvpilot.daemon.android;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.provider.Settings;
import android.view.Display;

import java.io.IOException;

import app.tvpilot.daemon.core.DeviceInfo;
import app.tvpilot.daemon.core.Secrets;

/** Reads tv_info's device facts from Android. accessibility is filled in by tv_info from the live service. */
final class DeviceInfoProvider {
    private final Context context;
    private final String daemonVersion;

    DeviceInfoProvider(Context context, String daemonVersion) {
        this.context = context.getApplicationContext();
        this.daemonVersion = daemonVersion;
    }

    DeviceInfo get() {
        DeviceInfo d = new DeviceInfo();
        try {
            d.id = Secrets.deviceId(context.getFilesDir());
        } catch (IOException e) {
            d.id = "";
        }
        String name = Settings.Global.getString(context.getContentResolver(), Settings.Global.DEVICE_NAME);
        d.name = name != null ? name : Build.MODEL;
        d.manufacturer = Build.MANUFACTURER;
        d.model = Build.MODEL;
        d.androidRelease = Build.VERSION.RELEASE;
        d.sdk = Build.VERSION.SDK_INT;
        DisplayManager dm = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
        Display display = dm.getDisplay(Display.DEFAULT_DISPLAY);
        if (display != null) {
            Point size = new Point();
            display.getRealSize(size);
            d.screenWidth = size.x;
            d.screenHeight = size.y;
        }
        d.launcher = homeLauncher();
        d.daemonPackage = context.getPackageName();
        d.daemonVersion = daemonVersion;
        return d;
    }

    private String homeLauncher() {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo ri = context.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
        if (ri == null || ri.activityInfo == null) return null;
        String pkg = ri.activityInfo.packageName;
        return "android".equals(pkg) ? null : pkg; // "android" = the chooser: no default launcher
    }
}
