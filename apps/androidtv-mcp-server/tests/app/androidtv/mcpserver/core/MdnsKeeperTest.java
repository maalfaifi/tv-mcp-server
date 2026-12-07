package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.List;

final class MdnsKeeperTest {
    /** Records the calls the keeper makes; failNow makes the next register() fail synchronously. */
    private static final class FakeOps implements MdnsKeeper.Ops {
        final List<String> calls = new ArrayList<>();
        MdnsKeeper keeper;
        boolean failNow;

        @Override
        public void register() {
            calls.add("register");
            if (failNow) {
                failNow = false;
                keeper.failed();
            }
        }

        @Override
        public void unregister() {
            calls.add("unregister");
        }

        @Override
        public void schedule(long delayMs) {
            calls.add("schedule " + delayMs);
        }

        @Override
        public void cancel() {
            calls.add("cancel");
        }

        String take() {
            String s = String.join(", ", calls);
            calls.clear();
            return s;
        }
    }

    private final FakeOps ops = new FakeOps();
    private final MdnsKeeper k = new MdnsKeeper(ops);

    {
        ops.keeper = k;
    }

    public void testRegistersOnceOnStart() {
        k.start();
        k.start();
        k.registered();
        T.eq("register", ops.take());
        T.eq(MdnsKeeper.State.REGISTERED, k.state());
    }

    public void testRetriesFailuresWithCappedBackoff() {
        k.start();
        T.eq(2_000L, k.failed());
        T.eq("register, schedule 2000", ops.take());
        k.retry();
        T.eq(4_000L, k.failed());
        long d = 0;
        for (int i = 0; i < 20; i++) {
            k.retry();
            d = k.failed();
        }
        T.eq(MdnsKeeper.MAX_DELAY_MS, d);
        k.retry();
        k.registered();
        ops.take();
        // Success resets the backoff for the next failure.
        k.networkAvailable("a");
        k.networkAvailable("b");
        T.eq("unregister", ops.take());
        k.unregistered();
        T.eq(2_000L, k.failed());
    }

    public void testSynchronousFailureIsRetried() {
        ops.failNow = true;
        k.start();
        T.eq("register, schedule 2000", ops.take());
        T.eq(MdnsKeeper.State.WAITING, k.state());
    }

    public void testNetworkComingUpRetriesAtOnce() {
        k.start();
        k.failed();
        k.retry();
        k.failed(); // backoff now 8 s
        ops.take();
        k.networkAvailable("wifi");
        T.eq("cancel, register", ops.take());
        T.eq(2_000L, k.failed()); // backoff reset
    }

    public void testFirstNetworkIsAdoptedWithoutReregistering() {
        k.start();
        k.networkAvailable("wifi"); // the callback's first report, while registering
        k.registered();
        k.networkAvailable("wifi");
        T.eq("register", ops.take());
    }

    public void testNetworkChangeRedoesTheRegistration() {
        k.networkAvailable("wifi");
        k.start();
        k.registered();
        k.networkLost("wifi");
        k.networkAvailable("ethernet");
        T.eq("register, unregister", ops.take());
        k.unregistered();
        k.registered();
        T.eq("register", ops.take());
        k.networkAvailable("ethernet");
        T.eq("", ops.take());
    }

    public void testChangeWhileRegisteringRedoesAfterwards() {
        k.networkAvailable("wifi");
        k.start();
        k.networkAvailable("ethernet");
        k.registered();
        T.eq("register, unregister", ops.take());
    }

    public void testUnregisterFailureKeepsTheOldRegistration() {
        k.networkAvailable("wifi");
        k.start();
        k.registered();
        k.networkAvailable("ethernet");
        k.unregisterFailed();
        T.eq(MdnsKeeper.State.REGISTERED, k.state());
        k.networkAvailable("ethernet");
        T.eq("register, unregister", ops.take());
    }

    public void testStopCancelsAndIgnoresLateCallbacks() {
        k.start();
        k.failed();
        ops.take();
        k.stop();
        T.eq("cancel", ops.take());
        k.retry();
        k.networkAvailable("wifi");
        k.registered();
        T.eq(-1L, k.failed());
        T.eq("", ops.take());

        MdnsKeeper live = new MdnsKeeper(ops);
        live.start();
        live.registered();
        ops.take();
        live.stop();
        T.eq("cancel, unregister", ops.take());
    }
}
