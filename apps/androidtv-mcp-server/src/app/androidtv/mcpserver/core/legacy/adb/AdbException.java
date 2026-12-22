package app.androidtv.mcpserver.core.legacy.adb;

import java.io.IOException;

/** A failed ADB stream. started: the device accepted the OPEN, so the command may have run. */
public class AdbException extends IOException {
    private static final long serialVersionUID = 1L;
    public final boolean started;
    public final boolean timedOut;

    public AdbException(String message, boolean started, boolean timedOut) {
        super(message);
        this.started = started;
        this.timedOut = timedOut;
    }
}
