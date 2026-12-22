package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** The glow follows tool calls, whatever the tool, through the server's one dispatch path. */
public class ActivityGlowTest {
    /** Keeps what was scheduled; {@link #runNext} fires the oldest, as if its delay had passed. */
    private static final class FakeTimer extends ScheduledThreadPoolExecutor {
        final Deque<Runnable> due = new ArrayDeque<>();

        FakeTimer() {
            super(1);
        }

        @Override
        public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
            T.eq((long) ActivityGlow.LINGER_MS, unit.toMillis(delay));
            due.add(command);
            return null;
        }

        void runNext() {
            due.remove().run();
        }
    }

    private final FakeTv tv = new FakeTv();
    private final FakeTimer timer = new FakeTimer();
    private final ActivityGlow glow = new ActivityGlow(tv, timer);
    private final McpServer server;

    public ActivityGlowTest() throws Exception {
        server = Fixtures.server(glow);
    }

    private static Map<String, Object> call(McpServer server, String tool, String args) {
        return server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"" + tool
                + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8)).body;
    }

    public void testACallTurnsItOnAndTheTimeoutOff() {
        T.eq(false, tv.glow);
        call(server, "tv_echo", "{}");
        T.eq(true, tv.glow);
        timer.runNext();
        T.eq(false, tv.glow);
    }

    public void testAFailingCallCountsToo() {
        call(server, "tv_boom", "{}");
        T.eq(true, tv.glow);
        timer.runNext();
        T.eq(false, tv.glow);
    }

    public void testAFurtherCallExtendsIt() {
        call(server, "tv_echo", "{}");
        call(server, "tv_echo", "{}");
        timer.runNext(); // the first call's timeout
        T.eq(true, tv.glow);
        timer.runNext();
        T.eq(false, tv.glow);
    }

    public void testARunningCallKeepsItOn() {
        call(server, "tv_echo", "{}");
        glow.callStarted();
        timer.runNext();
        T.eq(true, tv.glow);
        call(server, "tv_echo", "{}"); // a shorter call beside it starts no timeout
        T.eq(0, timer.due.size());
        glow.callEnded();
        timer.runNext();
        T.eq(false, tv.glow);
    }

    public void testWaitForGlowsWhileItWaits() throws Exception {
        boolean[] seen = {false};
        tv.onSleep = () -> seen[0] = tv.glow;
        McpServer real = RealContract.server(tv);
        call(real, "wait_for", "{\"condition\":\"ime_shown\",\"timeout_s\":30}");
        T.eq(true, seen[0]);
        real.close();
        T.eq(false, tv.glow);
    }

    public void testServerStopClearsItForGood() {
        glow.callStarted();
        server.close();
        T.eq(false, tv.glow);
        glow.callEnded();
        call(server, "tv_echo", "{}");
        T.eq(false, tv.glow);
        T.eq(0, timer.due.size());
    }

    public void testOnlyToolCallsGlow() {
        server.handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}".getBytes(StandardCharsets.UTF_8));
        T.eq(false, tv.glow);
    }

    /** Clients with a cached tool list may still call the tools contract 0.4.0 removed. */
    public void testARemovedToolIsAClearError() throws Exception {
        McpServer real = RealContract.server(tv);
        for (String tool : new String[] {"task_start", "task_heartbeat", "task_end"}) {
            Map<String, Object> error = map(call(real, tool, "{}").get("error"));
            T.eq(-32602L, ((Number) error.get("code")).longValue());
            T.eq("Unknown tool: " + tool, error.get("message"));
        }
        T.eq(false, tv.glow);
    }
}
