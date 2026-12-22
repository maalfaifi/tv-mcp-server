package app.androidtv.mcpserver.android;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.widget.Toast;

/** Opens a page of the TV's Settings for the owner. TVs may lack any of them. */
public final class SettingsPage {
    private SettingsPage() {}

    /**
     * Opens the page, else the main Settings with the way to it. Returns what to tell the owner, or null when the
     * page itself opened.
     *
     * @param name the page's name under Device Preferences
     */
    public static String open(Context context, String action, String name) {
        if (start(context, action)) return null;
        String way = "Settings → Device Preferences → " + name;
        if (!start(context, Settings.ACTION_SETTINGS)) {
            return "This TV does not let apps open Settings. Open it from the home screen: " + way + ".";
        }
        // Settings now covers the server's screen.
        Toast.makeText(context, "Go to " + way, Toast.LENGTH_LONG).show();
        return "This TV has no direct way to that page. Go to " + way + ".";
    }

    private static boolean start(Context context, String action) {
        Intent i = new Intent(action);
        ResolveInfo found = context.getPackageManager().resolveActivity(i, 0);
        // Android TV answers for pages a TV does not have with a stub that only says so.
        if (found == null || found.activityInfo.packageName.endsWith(".frameworkpackagestubs")) return false;
        try {
            context.startActivity(i);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }
}
