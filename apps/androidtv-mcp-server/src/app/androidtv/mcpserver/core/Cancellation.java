package app.androidtv.mcpserver.core;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Cooperative cancellation of one tools/call (protocol/README.md section 10.3). {@link McpServer} binds a token to
 * the thread running the call; {@code notifications/cancelled} sets it. Code before the commit point polls
 * {@link #requested()} (tv_wait_for's loop, the still-screen watch, the action flow just before its side effect)
 * and returns {@link #result()}. Once the call commits, cancellation is ignored and the real result is returned.
 */
public final class Cancellation {
    /** One call's state: set by the notification, read by the thread running the call. */
    public static final class Token {
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private volatile boolean committed;

        public void cancel() {
            cancelled.set(true);
        }
    }

    private static final ThreadLocal<Token> CURRENT = new ThreadLocal<>();

    private Cancellation() {}

    /** Binds token to this thread for one call; {@link #unbind()} in a finally. */
    static void bind(Token token) {
        CURRENT.set(token);
    }

    static void unbind() {
        CURRENT.remove();
    }

    /** True when the running call was cancelled and has not committed yet. False outside a call. */
    public static boolean requested() {
        Token t = CURRENT.get();
        return t != null && !t.committed && t.cancelled.get();
    }

    /** Marks the commit point: from here a side effect may have happened, so cancellation no longer applies. */
    public static void commit() {
        Token t = CURRENT.get();
        if (t != null) t.committed = true;
    }

    /** The `cancelled` error: nothing was sent. */
    public static ToolResult result() {
        return ToolResult.error(ErrorCode.CANCELLED, "The call was cancelled before it did anything. Nothing was "
                + "sent to the TV.", true, false);
    }
}
