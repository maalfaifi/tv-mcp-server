package app.androidtv.mcpserver.core;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Shows on the TV that an AI is using it: on while tool calls run and for {@link #LINGER_MS} after the last one. */
final class ActivityGlow {
    /** An AI thinks 10-30 s between two calls of one request; shorter would flicker, longer would outstay it. */
    static final int LINGER_MS = 30_000;

    private final Device device;
    private final ScheduledExecutorService timer;
    private int running;
    private long started;

    ActivityGlow(Device device) {
        this(device, new ScheduledThreadPoolExecutor(1, r -> {
            Thread thread = new Thread(r, "tvmcp-glow");
            thread.setDaemon(true);
            return thread;
        }));
    }

    ActivityGlow(Device device, ScheduledExecutorService timer) {
        this.device = device;
        this.timer = timer;
    }

    synchronized void callStarted() {
        running++;
        started++;
        if (!timer.isShutdown()) device.setGlow(true);
    }

    synchronized void callEnded() {
        running--;
        if (running > 0 || timer.isShutdown()) return;
        long last = started;
        timer.schedule(() -> fade(last), LINGER_MS, TimeUnit.MILLISECONDS);
    }

    /** Turns the glow off unless another call started after the one that scheduled this. */
    private synchronized void fade(long last) {
        if (started == last && !timer.isShutdown()) device.setGlow(false);
    }

    /** Off for good: calls still running or arriving later no longer show. */
    synchronized void close() {
        timer.shutdownNow();
        device.setGlow(false);
    }
}
