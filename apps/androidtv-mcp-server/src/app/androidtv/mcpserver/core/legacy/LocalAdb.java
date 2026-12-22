package app.androidtv.mcpserver.core.legacy;

import java.io.IOException;

/**
 * The server's own ADB link to the TV's adbd (decision A6): key injection and screen capture. Implemented by
 * {@link app.androidtv.mcpserver.core.legacy.adb.LocalAdbLink}; tests use fakes.
 */
public interface LocalAdb {
    /** Wire names of the link states, as tv_info's text and error messages report them. */
    String CONNECTED = "connected";
    String CONNECTING = "connecting";
    String WAITING_FOR_USER = "waiting-for-user";
    String UNAUTHORIZED = "unauthorized";
    String UNAVAILABLE = "unavailable";

    /** State plus a server-authored reason (never screen text, never key material). */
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

    /** A long-lived, two-way device stream (a helper process's stdin/stdout). */
    interface Pipe {
        /** Writes all of data; waits for the device's flow control up to timeoutMs. */
        void write(byte[] data, long timeoutMs) throws IOException;

        /** Reads up to len bytes; -1 at the end. Blocks until data, the end, or timeoutMs. */
        int read(byte[] b, int off, int len, long timeoutMs) throws IOException;

        boolean isClosed();

        void close();
    }

    /** The current state; never blocks. */
    Status status();

    /** Starts connecting in the background if not connected and not rate-limited; never blocks. */
    void connectInBackground();

    /**
     * Like {@link #connectInBackground} but skips a refusal or failure back-off: only for an explicit request by
     * the user on the TV ("Allow full access"), never for a tool call.
     */
    default void retryNow() {
        connectInBackground();
    }

    /**
     * Runs a device service ("shell:cmd" or "exec:cmd") and returns its output. Connects first if needed,
     * waiting briefly. Throws {@link NotConnected} if the link is not up (nothing sent), or an
     * {@link app.androidtv.mcpserver.core.legacy.adb.AdbException} saying whether the command may have started.
     */
    byte[] run(String service, long timeoutMs, int maxBytes) throws IOException;

    /** Opens a long-lived stream to a service; throws like {@link #run}. */
    Pipe open(String service, long timeoutMs) throws IOException;
}
