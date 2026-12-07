package app.androidtv.mcpserver.core;

import java.util.Objects;

/**
 * Keeps one mDNS registration alive (Android-free, so it is tested on the JVM). A failed registration is retried
 * with exponential backoff, at once when a network comes up; when the default network changes to another one,
 * the live registration is redone (unregister, then register) so it is announced afresh.
 *
 * <p>Calls come from NSD, connectivity and timer threads, so every method is synchronized. {@link Ops} methods
 * run with the lock held: they may only start asynchronous work, or report a synchronous failure back
 * through {@link #failed()} as their last act.
 */
public final class MdnsKeeper {
    public static final long FIRST_DELAY_MS = 2_000;
    public static final long MAX_DELAY_MS = 5 * 60_000;

    public interface Ops {
        /** Starts a registration; its outcome comes back through registered() or failed(). */
        void register();

        /** Starts removing the registration; the outcome comes back through unregistered() or unregisterFailed(). */
        void unregister();

        /** Calls retry() after delayMs, replacing any pending call. */
        void schedule(long delayMs);

        /** Drops the pending retry() call, if any. */
        void cancel();
    }

    enum State { STOPPED, REGISTERING, REGISTERED, UNREGISTERING, WAITING }

    private final Ops ops;
    private State state = State.STOPPED;
    private long delayMs = FIRST_DELAY_MS;
    /** The current default network (an opaque token), null while there is none or none was reported yet. */
    private Object network;
    /** The network the live registration was made on; null = made before any network was known. */
    private Object registeredOn;

    public MdnsKeeper(Ops ops) {
        this.ops = ops;
    }

    synchronized State state() {
        return state;
    }

    public synchronized void start() {
        if (state == State.STOPPED) register();
    }

    public synchronized void stop() {
        State was = state;
        state = State.STOPPED;
        ops.cancel();
        if (was == State.REGISTERING || was == State.REGISTERED) ops.unregister();
    }

    public synchronized void registered() {
        if (state != State.REGISTERING) return;
        state = State.REGISTERED;
        delayMs = FIRST_DELAY_MS;
        if (changed()) redo(); // the network changed while registering
    }

    /** A registration failed; returns the delay before the next attempt, or -1 when none is planned. */
    public synchronized long failed() {
        if (state != State.REGISTERING) return -1;
        state = State.WAITING;
        long d = delayMs;
        delayMs = Math.min(delayMs * 2, MAX_DELAY_MS);
        ops.schedule(d);
        return d;
    }

    public synchronized void retry() {
        if (state == State.WAITING) register();
    }

    public synchronized void unregistered() {
        if (state == State.UNREGISTERING) register();
    }

    /** The old registration may still be live: keep it rather than risk a duplicate (renamed) instance. */
    public synchronized void unregisterFailed() {
        if (state != State.UNREGISTERING) return;
        state = State.REGISTERED;
        registeredOn = network;
    }

    public synchronized void networkAvailable(Object n) {
        network = n;
        switch (state) {
            case WAITING:
                ops.cancel();
                delayMs = FIRST_DELAY_MS;
                register();
                break;
            case REGISTERED:
                if (registeredOn == null) registeredOn = n; // the platform announces on new interfaces itself
                else if (changed()) redo();
                break;
            case REGISTERING:
                if (registeredOn == null) registeredOn = n; // registered() redoes it if it changes again
                break;
            default:
                break; // STOPPED; UNREGISTERING registers on the latest network next
        }
    }

    public synchronized void networkLost(Object n) {
        if (Objects.equals(network, n)) network = null;
    }

    private boolean changed() {
        return registeredOn != null && network != null && !registeredOn.equals(network);
    }

    private void redo() {
        state = State.UNREGISTERING;
        ops.unregister();
    }

    private void register() {
        state = State.REGISTERING;
        registeredOn = network;
        ops.register(); // last: a synchronous failure calls failed() from inside
    }
}
