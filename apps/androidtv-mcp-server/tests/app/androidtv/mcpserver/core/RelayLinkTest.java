package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.io.File;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import app.androidtv.mcpserver.core.relay.RelayHttp;
import app.androidtv.mcpserver.core.relay.RelayLink;
import app.androidtv.mcpserver.core.relay.RelayStatus;
import app.androidtv.mcpserver.core.relay.RelayStore;
import app.androidtv.mcpserver.core.relay.WebSocketClient;

/** RelayLink end to end against a fake relay on loopback: pairing, hello, rpc, keepalive, unpairing. */
public class RelayLinkTest {
    private static final String BEARER = "Bearer " + FakeRelayHttp.TV_ID + "." + FakeRelayHttp.SECRET;
    private final FakeRelayHttp http = new FakeRelayHttp();
    private final RelayStore store;
    private final FakeWsServer relay;
    private WebSocketClient.Dialer dialer = WebSocketClient.dialer((host, session) -> false);

    public RelayLinkTest() throws Exception {
        File dir = Files.createTempDirectory("tvmcp-relaylink").toFile();
        dir.deleteOnExit();
        store = new RelayStore(dir, RelayStore.Cipher.NONE);
        relay = new FakeWsServer();
    }

    /** No pings unless a test asks for them (an unread ping would time the link out). */
    private RelayLink link(RelayLink.Dispatcher d, long pingMs, long pongTimeoutMs) {
        RelayLink.Options o = new RelayLink.Options();
        o.dialer = dialer;
        o.pingMs = pingMs;
        o.pongTimeoutMs = pongTimeoutMs;
        o.backoffMinMs = 20;
        o.backoffMaxMs = 40;
        o.sleeper = ms -> Thread.sleep(Math.min(ms, 30));
        return new RelayLink(relay.url("http"), store, http, d,
                Json.obj("model", "MiTV-MOOQ0", "contract", "0.3.0", "server", "0.3.1"), o, Log.NONE);
    }

    private RelayLink link(RelayLink.Dispatcher d) {
        return link(d, 60_000, 60_000);
    }

    private static RelayLink.Dispatcher mcp() throws Exception {
        McpServer server = Fixtures.server();
        return rpc -> server.handle(rpc).body;
    }

    private static void waitFor(BooleanSupplier condition, String what) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) throw new AssertionError("timed out waiting for " + what);
            Thread.sleep(5);
        }
    }

    private static void waitForState(RelayLink link, RelayStatus.State state) throws InterruptedException {
        waitFor(() -> link.status().state == state, state + " (is " + link.status().text() + ")");
    }

    /** Throws when {@code refused} writes to it or closes it, as Android does on the UI thread. */
    private static final class OffThreadSocket extends Socket {
        private final Thread refused;

        OffThreadSocket(Thread refused) {
            this.refused = refused;
        }

        private void check() {
            if (Thread.currentThread() == refused) throw new IllegalStateException("network on the caller's thread");
        }

        @Override
        public OutputStream getOutputStream() throws IOException {
            return new FilterOutputStream(super.getOutputStream()) {
                @Override
                public void write(byte[] b, int off, int len) throws IOException {
                    check();
                    out.write(b, off, len);
                }
            };
        }

        @Override
        public void close() throws IOException {
            check();
            super.close();
        }
    }

    /** Accepts the link's connection, upgrades and returns it with the hello read. */
    private FakeWsServer.Conn connected(RelayLink link) throws Exception {
        FakeWsServer.Conn c = relay.accept();
        T.eq("GET /tv/connect HTTP/1.1", c.requestLine);
        T.eq(BEARER, c.headers.get("authorization"));
        c.upgrade();
        T.eq("{\"type\":\"hello\",\"relay_version\":1,\"model\":\"MiTV-MOOQ0\",\"contract\":\"0.3.0\",\"server\":\"0.3.1\"}",
                c.readText());
        waitForState(link, RelayStatus.State.CONNECTED);
        return c;
    }

    private static Map<String, Object> frame(FakeWsServer.Conn c) throws Exception {
        return map(Json.parse(c.readText()));
    }

    public void testPairsConnectsAndAnswersThroughTheMcpDispatcher() throws Exception {
        http.on("/tv/init", FakeRelayHttp.init("BCDF-GHJK", 600, 1))
                .on("/tv/token", FakeRelayHttp.error(400, "authorization_pending"))
                .on("/tv/token", FakeRelayHttp.token());
        RelayLink link = link(mcp());
        T.eq(RelayStatus.State.NOT_PAIRED, link.status().state);
        link.pair();
        try (FakeWsServer.Conn c = connected(link)) {
            T.eq("Connected as Living Room (Sam)", link.status().text());
            T.eq(FakeRelayHttp.TV_ID, store.credentials().tvId);
            T.check(store.enabled(), "enabled");

            c.sendText("{\"type\":\"rpc\",\"id\":\"req_1\",\"rpc\":{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\","
                    + "\"params\":{" + T.DATA + "\"name\":\"tv_echo\",\"arguments\":{\"x\":\"مرحبا\"}}}}");
            Map<String, Object> r = frame(c);
            T.eq("rpc_result", r.get("type"));
            T.eq("req_1", r.get("id"));
            Map<String, Object> rpc = map(r.get("rpc"));
            T.eq(7L, rpc.get("id"));
            T.eq("{\"args\":{\"x\":\"مرحبا\"}}", Json.write(map(map(rpc.get("result")).get("structuredContent"))));

            c.sendText("{\"type\":\"rpc\",\"id\":\"req_2\",\"rpc\":{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}}");
            T.eq("{\"type\":\"rpc_result\",\"id\":\"req_2\",\"rpc\":null}", c.readText());

            c.sendText("{\"type\":\"rpc\",\"id\":\"req_3\",\"rpc\":{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"nope\"}}");
            T.eq(-32601L, map(map(frame(c).get("rpc")).get("error")).get("code"));

            c.sendText("{\"type\":\"something-new\"}");
            c.sendText("{\"type\":\"rpc\",\"id\":\"req_4\",\"rpc\":{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"ping\"}}");
            T.eq("req_4", frame(c).get("id"));
            link.stop();
            T.eq(FakeWsServer.CLOSE, c.read().op);
            T.eq("Off (paired as Living Room)", link.status().text());
        }
    }

    public void testRequestsRunConcurrentlyAndAnswerInAnyOrder() throws Exception {
        store.saveCredentials(FakeRelayHttp.credentials());
        CountDownLatch together = new CountDownLatch(3);
        RelayLink link = link(rpc -> {
            together.countDown();
            try {
                T.check(together.await(5, TimeUnit.SECONDS), "three calls at once");
                if ("first".equals(map(rpc).get("id"))) Thread.sleep(100);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return Json.obj("jsonrpc", "2.0", "id", map(rpc).get("id"), "result", Json.obj());
        });
        link.enable();
        try (FakeWsServer.Conn c = connected(link)) {
            for (String id : new String[] {"first", "second", "third"}) {
                c.sendText("{\"type\":\"rpc\",\"id\":\"req_" + id + "\",\"rpc\":{\"jsonrpc\":\"2.0\",\"id\":\"" + id
                        + "\",\"method\":\"ping\"}}");
            }
            Set<Object> ids = new HashSet<>();
            for (int i = 0; i < 3; i++) ids.add(frame(c).get("id"));
            T.eq(3, ids.size());
            link.stop();
        }
    }

    public void testNoPongReconnects() throws Exception {
        store.saveCredentials(FakeRelayHttp.credentials());
        RelayLink link = link(mcp(), 50, 100);
        link.enable();
        try (FakeWsServer.Conn c = connected(link)) {
            int pings = 0;
            FakeWsServer.Frame f;
            while ((f = c.read()).op != FakeWsServer.CLOSE) {
                T.eq("ping", f.text());
                pings++;
            }
            T.check(pings >= 2, "pinged until the timeout: " + pings);
        }
        // Answering pongs keeps the second connection up past several timeouts.
        try (FakeWsServer.Conn c = connected(link)) {
            for (int i = 0; i < 6; i++) {
                T.eq("ping", c.readText());
                c.sendText("pong");
            }
            T.eq(RelayStatus.State.CONNECTED, link.status().state);
            link.stop();
        }
    }

    public void testOtherFailuresRetry() throws Exception {
        store.saveCredentials(FakeRelayHttp.credentials());
        RelayLink link = link(mcp());
        link.enable();
        relay.accept().refuse(503);
        try (FakeWsServer.Conn c = relay.accept()) {
            c.upgrade();
            c.readText();
            c.sendClose(4000); // replaced by a newer connection
        }
        try (FakeWsServer.Conn c = connected(link)) {
            T.check(store.credentials() != null, "still paired");
            link.stop();
            T.eq(FakeWsServer.CLOSE, c.read().op);
        }
    }

    public void testRenameWhileConnectedShowsAtOnceAndIsKept() throws Exception {
        store.saveCredentials(FakeRelayHttp.credentials());
        RelayLink link = link(mcp());
        link.enable();
        HomePage page = new HomePage(true);
        try (FakeWsServer.Conn c = connected(link)) {
            T.eq("Living Room is ready", page.remote(link, 0).title);
            c.sendText("{\"type\":\"name\",\"name\":\"Skyworth\"}");
            waitFor(() -> "Skyworth".equals(link.status().name), "the new name");
            T.eq("Skyworth is ready", page.remote(link, 0).title);
            T.eq("Connected as Skyworth (Sam)", link.status().text());

            // Same connection, still answering; names that are none change nothing.
            c.sendText("{\"type\":\"name\"}");
            c.sendText("{\"type\":\"name\",\"name\":\" \"}");
            c.sendText("{\"type\":\"rpc\",\"id\":\"req_1\",\"rpc\":{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}}");
            T.eq("req_1", frame(c).get("id"));
            T.eq("Connected as Skyworth (Sam)", link.status().text());
            link.stop();
        }
        T.eq("Off (paired as Skyworth)", link.status().text());
        T.eq(BEARER, "Bearer " + store.credentials().bearer());
        T.check(store.enabled(), "remote control still on");

        // The app restarts: the new name is there before the relay is.
        RelayLink restarted = link(mcp());
        restarted.startIfEnabled();
        try (FakeWsServer.Conn c = relay.accept()) {
            T.eq("Connecting as Skyworth", restarted.status().text());
            T.eq(BEARER, c.headers.get("authorization"));
            restarted.stop();
        }
    }

    public void testRenameWhileOfflineArrivesWithTheNextConnection() throws Exception {
        store.saveCredentials(FakeRelayHttp.credentials());
        RelayLink link = link(mcp());
        link.enable();
        try (FakeWsServer.Conn c = connected(link)) {
            c.sendClose(1001);
        }
        try (FakeWsServer.Conn c = connected(link)) {
            T.eq("Living Room", link.status().name);
            c.sendText("{\"type\":\"name\",\"name\":\"Skyworth\"}");
            waitFor(() -> "Skyworth".equals(link.status().name), "the new name");
            c.sendClose(1001);
        }
        // Losing the connection does not bring the old name back.
        FakeWsServer.Conn refused = relay.accept();
        T.eq("Skyworth", link.status().name);
        refused.refuse(503);
        waitForState(link, RelayStatus.State.OFFLINE);
        T.eq("Skyworth", link.status().name);
        link.stop();
        T.eq(BEARER, "Bearer " + store.credentials().bearer());
    }

    public void testClose4401Unpairs() throws Exception {
        store.saveCredentials(FakeRelayHttp.credentials());
        RelayLink link = link(mcp());
        link.enable();
        try (FakeWsServer.Conn c = connected(link)) {
            c.sendClose(4401);
            waitForState(link, RelayStatus.State.NOT_PAIRED);
        }
        assertUnpaired(link);
    }

    public void testUnpairedMessageUnpairs() throws Exception {
        store.saveCredentials(FakeRelayHttp.credentials());
        RelayLink link = link(mcp());
        link.enable();
        try (FakeWsServer.Conn c = connected(link)) {
            c.sendText("{\"type\":\"unpaired\"}");
            waitForState(link, RelayStatus.State.NOT_PAIRED);
        }
        assertUnpaired(link);
    }

    public void test401AtConnectUnpairs() throws Exception {
        store.saveCredentials(FakeRelayHttp.credentials());
        RelayLink link = link(mcp());
        link.enable();
        relay.accept().refuse(401);
        waitForState(link, RelayStatus.State.NOT_PAIRED);
        assertUnpaired(link);
    }

    private void assertUnpaired(RelayLink link) throws Exception {
        T.eq("Not paired (unpaired on the relay)", link.status().text());
        T.eq(null, store.credentials());
        T.check(!store.enabled(), "remote control off");
    }

    public void testUnpairOnTheTvTellsTheRelay() throws Exception {
        store.saveCredentials(FakeRelayHttp.credentials());
        http.on("/tv/unpair", new RelayHttp.Response(204, null));
        RelayLink link = link(mcp());
        link.enable();
        try (FakeWsServer.Conn c = connected(link)) {
            link.unpair();
            T.eq(FakeWsServer.CLOSE, c.read().op);
        }
        T.eq("Bearer " + http.sent.get(0).bearer, BEARER);
        T.eq("/tv/unpair", http.sent.get(0).path);
        T.eq(null, store.credentials());
        T.eq(RelayStatus.State.NOT_PAIRED, link.status().state);
    }

    public void testTurnOffKeepsThePairing() throws Exception {
        store.saveCredentials(FakeRelayHttp.credentials());
        RelayLink link = link(mcp());
        link.startIfEnabled();
        T.eq("Off (paired as Living Room)", link.status().text());
        link.enable();
        try (FakeWsServer.Conn c = connected(link)) {
            link.disable();
            T.eq(FakeWsServer.CLOSE, c.read().op);
        }
        T.eq("Off (paired as Living Room)", link.status().text());
        T.check(store.credentials() != null, "still paired");
        T.check(!store.enabled(), "off");
    }

    /** The UI thread turns the link off and ends the service; Android throws on network use there. */
    public void testTurningOffAndStoppingUseNoNetworkOnTheCallersThread() throws Exception {
        Thread caller = Thread.currentThread();
        dialer = (host, port, tls, timeoutMs) -> {
            Socket s = new OffThreadSocket(caller);
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            return s;
        };
        store.saveCredentials(FakeRelayHttp.credentials());
        RelayLink link = link(mcp());
        link.enable();
        try (FakeWsServer.Conn c = connected(link)) {
            link.disable();
            T.eq(FakeWsServer.CLOSE, c.read().op);
        }
        link.enable();
        try (FakeWsServer.Conn c = connected(link)) {
            link.stop();
            T.eq(FakeWsServer.CLOSE, c.read().op);
        }
    }

    public void testPairingEndsWithOneCode() throws Exception {
        for (String error : new String[] {"access_denied", "expired_token"}) {
            http.on("/tv/init", FakeRelayHttp.init("BCDF-GHJK", 600, 1)).on("/tv/token", FakeRelayHttp.error(400, error));
            RelayLink link = link(mcp());
            link.pair();
            waitFor(() -> link.status().reason != null, "pairing to end");
            T.eq(error.equals("access_denied") ? "Not paired (refused on the phone)" : "Not paired (code expired)",
                    link.status().text());
            T.check(store.credentials() == null, "not paired");
            T.check(!store.enabled(), "remote control stays off");
        }
        T.eq(2L, http.count("/tv/init"));
    }

    public void testNewCodeReplacesTheOneShown() throws Exception {
        http.on("/tv/init", FakeRelayHttp.init("BCDF-GHJK", 600, 1))
                .on("/tv/init", FakeRelayHttp.init("LMNP-QRST", 600, 1));
        for (int i = 0; i < 400; i++) http.on("/tv/token", FakeRelayHttp.error(400, "authorization_pending"));
        RelayLink link = link(mcp());
        link.pair();
        waitFor(() -> link.status().code != null, "first code");
        link.pair();
        waitFor(() -> link.status().code != null && "LMNP-QRST".equals(link.status().code.userCode), "second code");
        link.stop();
        T.eq("Not paired", link.status().text());
    }

    public void testPairingAndTurningOnAreSeparate() throws Exception {
        RelayLink link = link(mcp());
        T.throwsA(IllegalStateException.class, link::enable);
        link.disable(); // always allowed: it only turns off
        T.eq("Not paired", link.status().text());
        store.saveCredentials(FakeRelayHttp.credentials());
        T.throwsA(IllegalStateException.class, link::pair);
        T.eq(0L, http.count("/tv/init"));
    }

    public void testStartNeverPairs() throws Exception {
        store.setEnabled(true); // left by 0.3.4 or 0.3.5 while pairing
        RelayLink link = link(mcp());
        link.startIfEnabled();
        T.eq("Not paired", link.status().text());
        T.eq(0L, http.count("/tv/init"));
    }
}
