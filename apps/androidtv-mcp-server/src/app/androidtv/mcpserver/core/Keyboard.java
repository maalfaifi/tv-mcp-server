package app.androidtv.mcpserver.core;

import java.io.IOException;

import app.androidtv.mcpserver.core.legacy.ImeSwitch;
import app.androidtv.mcpserver.core.legacy.LocalAdb;

/** The server keyboard (IME) for tv_type ({@link Backends} picks the implementation per call). */
public interface Keyboard {
    /** Whether the server keyboard can be switched to now. */
    boolean available();

    /** Makes the server keyboard the active input method; throws {@link Backends.Refusal} when the path has none. */
    void activate() throws IOException;

    /** Switches the user's keyboard back; false if that failed. */
    boolean restore();

    /** Restores the user's keyboard if a crash left the server's active; false if that failed. */
    boolean recover();

    /** Local ADB: {@code ime enable/set} ({@link ImeSwitch}). */
    final class Adb implements Keyboard {
        private final LocalAdb adb;
        private final ImeSwitch ime;

        Adb(LocalAdb adb, ImeSwitch ime) {
            this.adb = adb;
            this.ime = ime;
        }

        @Override
        public boolean available() {
            return adb.status().connected();
        }

        @Override
        public void activate() throws IOException {
            ime.activate();
        }

        @Override
        public boolean restore() {
            return ime.restore();
        }

        @Override
        public boolean recover() {
            return ime.recover();
        }
    }

    /** Without ADB: none (switching input methods needs WRITE_SECURE_SETTINGS); set_text only. */
    final class Accessibility implements Keyboard {
        private final Backends paths;

        Accessibility(Backends paths) {
            this.paths = paths;
        }

        @Override
        public boolean available() {
            return false;
        }

        @Override
        public void activate() throws IOException {
            throw new Backends.Refusal(paths.needsAdb("Typing with the server keyboard", "input methods are switched "
                    + "over the local ADB link", false), false);
        }

        @Override
        public boolean restore() {
            return true;
        }

        @Override
        public boolean recover() {
            return true;
        }
    }
}
