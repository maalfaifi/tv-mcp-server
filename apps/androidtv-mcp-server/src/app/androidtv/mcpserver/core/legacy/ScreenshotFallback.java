package app.androidtv.mcpserver.core.legacy;

import java.io.IOException;

import app.androidtv.mcpserver.core.InputBackend.ScreenshotFailed;
import app.androidtv.mcpserver.core.ScreenCapture;
import app.androidtv.mcpserver.core.Screenshots;

/** The standard screenshots, and ADB's when Android reports that it could not take one. Refusals stand. */
final class ScreenshotFallback implements Screenshots {
    private final Screenshots standard;
    private final Screenshots adb;

    ScreenshotFallback(Screenshots standard, Screenshots adb) {
        this.standard = standard;
        this.adb = adb;
    }

    @Override
    public boolean available() {
        return standard.available();
    }

    @Override
    public ScreenCapture.Shot take(int maxSide, boolean png) throws IOException {
        try {
            return standard.take(maxSide, png);
        } catch (ScreenshotFailed e) {
            return adb.take(maxSide, png);
        }
    }

    @Override
    public int[] signature() throws IOException {
        try {
            return standard.signature();
        } catch (ScreenshotFailed e) {
            return adb.signature();
        }
    }
}
