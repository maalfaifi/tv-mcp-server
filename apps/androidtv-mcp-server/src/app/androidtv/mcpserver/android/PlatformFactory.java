package app.androidtv.mcpserver.android;

import android.content.Context;
import android.os.Build;

import java.io.File;

import app.androidtv.mcpserver.android.legacy.TvmcpIme;
import app.androidtv.mcpserver.android.legacy.UsbDebuggingSetup;
import app.androidtv.mcpserver.core.Log;
import app.androidtv.mcpserver.core.Platform;
import app.androidtv.mcpserver.core.StandardPlatform;
import app.androidtv.mcpserver.core.TvState;
import app.androidtv.mcpserver.core.legacy.LegacyPlatform;
import app.androidtv.mcpserver.core.legacy.adb.AdbKeyStore;
import app.androidtv.mcpserver.core.legacy.adb.AdbKeys;
import app.androidtv.mcpserver.core.legacy.adb.LocalAdbLink;

/**
 * The one place that chooses the platform, for one run of the server. Today always the legacy platform (the server's
 * own ADB link) around the standard one, on every Android version.
 */
final class PlatformFactory implements Platform.Factory {
    /** Not offered from Android 13, where the standard platform is to do without ADB; a link made earlier still works. */
    private static final UsbDebuggingSetup SETUP =
            new UsbDebuggingSetup(Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU);

    private final Context context;
    /** Connects lazily; its key lives in private storage (files/adb) and is created on the first connect. */
    private final LocalAdbLink link;

    PlatformFactory(Context context, Log log) {
        this.context = context;
        link = new LocalAdbLink(new AdbKeyStore(context.getFilesDir()), AdbKeys.keyName(Build.MODEL), log);
    }

    @Override
    public Platform create(TvState tv) {
        LegacyPlatform.Parts parts = new LegacyPlatform.Parts();
        parts.adb = link;
        parts.codec = new AndroidCodec();
        parts.keyServerApk = context.getPackageCodePath();
        parts.ime = TvmcpIme.INPUT;
        parts.imeState = new File(context.getFilesDir(), "ime_previous");
        return new LegacyPlatform(tv, new StandardPlatform(tv, new AccessibilityInput(context), parts.codec),
                parts);
    }

    /** The server is up: the setup on its screen works on this platform. */
    void serving() {
        SETUP.use(link);
    }

    void close() {
        SETUP.use(null);
        link.close();
    }

    /** The setup offered on the server's own screen. */
    static PlatformSetup setup() {
        return SETUP;
    }

    /** Debug only ({@link DumpReceiver}): forces a path; returns what to answer. */
    static String forcePath(String mode) {
        return LegacyPlatform.override(mode) ? "input backend: " + mode
                : "input_backend must be auto, adb or accessibility";
    }
}
