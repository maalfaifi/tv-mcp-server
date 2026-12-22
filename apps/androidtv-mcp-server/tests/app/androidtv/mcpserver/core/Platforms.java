package app.androidtv.mcpserver.core;

import app.androidtv.mcpserver.core.legacy.LegacyPlatform;
import app.androidtv.mcpserver.core.legacy.LocalAdb;

/** Builds the platforms the tests run on. */
public final class Platforms {
    private Platforms() {}

    /** The standard platform alone; input may be null. */
    public static Platform.Factory standard(InputBackend input) {
        return tv -> new StandardPlatform(tv, input, new FakeCodec());
    }

    /** What the app ships: ADB when the link is up, else the standard platform; input may be null. */
    public static Platform.Factory legacy(InputBackend input, LegacyPlatform.Parts parts) {
        return tv -> new LegacyPlatform(tv, new StandardPlatform(tv, input, parts.codec), parts);
    }

    public static LegacyPlatform.Parts parts(LocalAdb adb, ScreenCapture.Codec codec) {
        LegacyPlatform.Parts p = new LegacyPlatform.Parts();
        p.adb = adb;
        p.codec = codec;
        return p;
    }

    public static LegacyPlatform.Parts parts(FieldTv tv) {
        LegacyPlatform.Parts p = parts(tv.adb, null);
        p.ime = tv.ime;
        return p;
    }
}
