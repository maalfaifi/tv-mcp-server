package app.tvpilot.daemon.core;

import java.io.IOException;

/**
 * The daemon's own ADB link to the TV's adbd (decision A6): key injection and screen capture. Implemented by
 * {@link app.tvpilot.daemon.core.adb.LocalAdbLink}; tests use fakes.
 */
public interface LocalAdb {
    /** Wire names of the link states, as tv_info's text and error messages report them. */
    String CONNECTED = "connected";
    String CONNECTING = "connecting";
    String WAITING_FOR_USER = "waiting-for-user";
    String UNAUTHORIZED = "unauthorized";
    String UNAVAILABLE = "unavailable";

    /** State plus a daemon-authored reason (never screen text, never key material). */
    final class Status {
        public final String state;
        public final String reason;

        public Status(String state, String reason) {
            this.state = state;
            this.reason = reason;
        }

        public boolean connected() {
            return CONNECTED.equals(state);
        }
    }

    /** Thrown by {@link #run} when the link is not connected; nothing was sent. */
    final class NotConnected extends IOException {
        private static final long serialVersionUID = 1L;
        public final transient Status status;

        public NotConnected(Status status) {
            super("local ADB is " + status.state);
            this.status = status;
        }
    }

    /** The current state; never blocks. */
    Status status();

    /** Starts connecting in the background if not connected and not rate-limited; never blocks. */
    void connectInBackground();

    /**
     * Runs a device service ("shell:cmd" or "exec:cmd") and returns its output. Connects first if needed,
     * waiting briefly. Throws {@link NotConnected} if the link is not up (nothing sent), or an
     * {@link app.tvpilot.daemon.core.adb.AdbException} saying whether the command may have started.
     */
    byte[] run(String service, long timeoutMs, int maxBytes) throws IOException;
}
