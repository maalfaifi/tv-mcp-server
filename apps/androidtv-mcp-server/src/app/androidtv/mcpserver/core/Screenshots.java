package app.androidtv.mcpserver.core;

import java.io.IOException;

import app.androidtv.mcpserver.core.legacy.LocalAdb;

/** Screen pixels ({@link Backends} picks the implementation per call). */
public interface Screenshots {
    /** Whether a screenshot can be taken now. */
    boolean available();

    /** A screenshot; throws {@link Backends.Refusal} when the path has none, else link failures. */
    ScreenCapture.Shot take(int maxSide, boolean png) throws IOException;

    /** A cheap fingerprint for {@link ScreenStill}, or null when the screen cannot be seen. */
    int[] signature() throws IOException;

    /** Local ADB: raw {@code screencap} ({@link ScreenCapture}). */
    final class Adb implements Screenshots {
        private final LocalAdb adb;
        private final ScreenCapture capture;

        Adb(LocalAdb adb, ScreenCapture capture) {
            this.adb = adb;
            this.capture = capture;
        }

        @Override
        public boolean available() {
            return adb.status().connected();
        }

        @Override
        public ScreenCapture.Shot take(int maxSide, boolean png) throws IOException {
            return capture.take(maxSide, png);
        }

        @Override
        public int[] signature() throws IOException {
            return capture.signature();
        }
    }

    /** Without ADB: none (a normal app cannot capture other apps' windows on API 29). */
    final class Accessibility implements Screenshots {
        private final Backends paths;

        Accessibility(Backends paths) {
            this.paths = paths;
        }

        @Override
        public boolean available() {
            return false;
        }

        @Override
        public ScreenCapture.Shot take(int maxSide, boolean png) throws IOException {
            throw new Backends.Refusal(paths.needsAdb("Taking a screenshot", "screencap runs over the local ADB "
                    + "link", false), false);
        }

        @Override
        public int[] signature() {
            return null;
        }
    }
}
