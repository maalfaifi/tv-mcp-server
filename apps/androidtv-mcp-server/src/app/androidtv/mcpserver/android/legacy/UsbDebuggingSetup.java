package app.androidtv.mcpserver.android.legacy;

import android.content.Context;
import android.provider.Settings;

import app.androidtv.mcpserver.android.PlatformSetup;
import app.androidtv.mcpserver.android.SettingsPage;
import app.androidtv.mcpserver.core.legacy.AdbSetup;
import app.androidtv.mcpserver.core.legacy.LocalAdb;

/** {@link AdbSetup} on the server's own screen, with the TV's switches and Settings pages. */
public final class UsbDebuggingSetup implements PlatformSetup {
    private final AdbSetup setup;

    public UsbDebuggingSetup(boolean offered) {
        setup = new AdbSetup(offered);
    }

    /** The link to set up; null when the server stops. */
    public void use(LocalAdb link) {
        setup.use(link);
    }

    @Override
    public String status() {
        return setup.status();
    }

    @Override
    public void visit() {
        setup.visit();
    }

    @Override
    public void refresh(Context context) {
        setup.refresh(on(context, Settings.Global.ADB_ENABLED));
    }

    @Override
    public boolean needed() {
        return setup.needed();
    }

    @Override
    public String action() {
        return "Set up USB debugging";
    }

    @Override
    public String explanation(Context context) {
        return AdbSetup.explanation(developerOptions(context), on(context, Settings.Global.ADB_ENABLED));
    }

    @Override
    public String openAction(Context context) {
        return developerOptions(context) ? "Open Developer options" : "Open About";
    }

    @Override
    public String open(Context context) {
        setup.asked();
        return developerOptions(context)
                ? SettingsPage.open(context, Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, "Developer options")
                : SettingsPage.open(context, Settings.ACTION_DEVICE_INFO_SETTINGS, "About");
    }

    private static boolean developerOptions(Context context) {
        return on(context, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED);
    }

    private static boolean on(Context context, String setting) {
        return Settings.Global.getInt(context.getContentResolver(), setting, 0) == 1;
    }
}
