package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/** Handoff: IME edits run within their deadline or never. */
public class HandoffTest {
    public void testRunsAndReturnsTheOutcome() {
        T.eq(true, Handoff.call(Runnable::run, () -> true, 100));
        T.eq(false, Handoff.call(Runnable::run, () -> false, 100));
        T.eq(false, Handoff.call(Runnable::run, () -> {
            throw new IllegalStateException("editor gone");
        }, 100));
    }

    public void testATaskThatMissedItsDeadlineNeverRuns() {
        List<Runnable> queue = new ArrayList<>(); // a main thread that is stuck
        AtomicInteger typed = new AtomicInteger();
        T.eq(false, Handoff.call(queue::add, () -> {
            typed.incrementAndGet();
            return true;
        }, 20));
        T.eq(1, queue.size());
        queue.get(0).run(); // the main thread gets to it after the tool reported failure
        T.eq(0, typed.get()); // nothing typed late
    }

    public void testATaskAlreadyRunningAtTheDeadlineCounts() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread[] worker = {null};
        // Lets the task finish well after the 80 ms deadline.
        Thread timer = new Thread(() -> {
            try {
                started.await();
                Thread.sleep(250);
            } catch (InterruptedException e) {
                // release anyway
            }
            release.countDown();
        });
        timer.start();
        boolean ok = Handoff.call(r -> {
            worker[0] = new Thread(r);
            worker[0].start();
        }, () -> {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                return false;
            }
            return true;
        }, 80);
        T.eq(true, ok); // it was already typing at the deadline: its outcome is what happened
        worker[0].join();
        timer.join();
    }
}
