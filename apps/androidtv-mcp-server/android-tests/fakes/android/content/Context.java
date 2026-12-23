package android.content;

import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;

public abstract class Context {
    public final PackageManager packages = new PackageManager();

    public String getPackageName() {
        return "app.androidtv.mcpserver";
    }

    public PackageManager getPackageManager() {
        return packages;
    }

    public ContentResolver getContentResolver() {
        return null;
    }

    public Object getSystemService(String name) {
        return new DisplayManager();
    }
}
