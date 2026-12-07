package app.androidtv.mcpserver.core;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * Runs a task on another thread (the server IME's main thread) and waits for it at most a deadline. A task that
 * has not started by then never runs: the caller has already reported "nothing was typed", so the text must not
 * arrive late. A task that already started is waited for (briefly) and its outcome counts.
 */
public final class Handoff {
    private static final int PENDING = 0;
    private static final int RUNNING = 1;
    private static final int CANCELLED = 2;
    /** How long a task that already started may still take after the deadline. */
    static final long RUNNING_GRACE_MS = 5000;

    private Handoff() {}

    /** True when task ran (started within timeoutMs) and returned true. */
    public static boolean call(Executor post, BooleanSupplier task, long timeoutMs) {
        final AtomicInteger state = new AtomicInteger(PENDING);
        final AtomicBoolean ok = new AtomicBoolean();
        final CountDownLatch done = new CountDownLatch(1);
        post.execute(() -> {
            if (!state.compareAndSet(PENDING, RUNNING)) return; // too late: the caller gave up on it
            try {
                ok.set(task.getAsBoolean());
            } catch (RuntimeException e) {
                ok.set(false);
            } finally {
                done.countDown();
            }
        });
        boolean interrupted = false;
        try {
            if (done.await(timeoutMs, TimeUnit.MILLISECONDS)) return ok.get();
        } catch (InterruptedException e) {
            interrupted = true;
        }
        try {
            if (state.compareAndSet(PENDING, CANCELLED)) return false; // never runs now
            // It is running: what it does is what happened.
            try {
                return done.await(RUNNING_GRACE_MS, TimeUnit.MILLISECONDS) && ok.get();
            } catch (InterruptedException e) {
                interrupted = true;
                return false;
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}
