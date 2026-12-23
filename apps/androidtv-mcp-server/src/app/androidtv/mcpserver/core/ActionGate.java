package app.androidtv.mcpserver.core;

/** One action at a time (section 10.4), and housekeeping only while none runs. */
public final class ActionGate {
    /** How long an action waits for housekeeping (the keyboard recovery) before device-busy. */
    private static final long HOUSEKEEPING_WAIT_MS = 10_000;

    private enum Holder { ACTION, HOUSEKEEPING }

    /** Null when free. */
    private Holder holder;

    /**
     * Runs r if no action is running (housekeeping that must not interleave with an action, such as the IME recovery);
     * false, without running it, when the gate is taken. An action that arrives meanwhile waits for it instead of
     * failing with device-busy: housekeeping is not "another action" (section 10.4).
     */
    public boolean whenIdle(Runnable r) {
        synchronized (this) {
            if (holder != null) return false;
            holder = Holder.HOUSEKEEPING;
        }
        try {
            r.run();
            return true;
        } finally {
            leave();
        }
    }

    /** Takes the gate for an action; waits out housekeeping, never another action. False when an action holds it. */
    synchronized boolean enter() throws InterruptedException {
        long deadline = System.nanoTime() + HOUSEKEEPING_WAIT_MS * 1_000_000L;
        while (holder == Holder.HOUSEKEEPING) {
            long left = (deadline - System.nanoTime()) / 1_000_000L;
            if (left <= 0) break;
            wait(left);
        }
        if (holder != null) return false;
        holder = Holder.ACTION;
        return true;
    }

    synchronized void leave() {
        holder = null;
        notifyAll();
    }
}
