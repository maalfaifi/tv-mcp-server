package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import app.androidtv.mcpserver.core.relay.WebSocketClient;

public class WebSocketClientTest {
    private static final WebSocketClient.Dialer PLAIN = WebSocketClient.dialer((host, session) -> false);

    private static <V> FutureTask<V> background(Callable<V> c) {
        FutureTask<V> t = new FutureTask<>(c);
        Thread th = new Thread(t, "ws-test");
        th.setDaemon(true);
        th.start();
        return t;
    }

    private static FutureTask<WebSocketClient> connect(FakeWsServer s, int readTimeoutMs) {
        return background(() -> WebSocketClient.connect(URI.create(s.url("ws") + "/tv/connect?x=1"),
                Collections.singletonMap("Authorization", "Bearer tv_x.secret"), PLAIN, 2000, readTimeoutMs));
    }

    private static Throwable failure(FutureTask<?> t) throws Exception {
        try {
            t.get(5, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            return e.getCause();
        }
        throw new AssertionError("expected a failure");
    }

    public void testHandshakeSendsTheUpgradeAndHeaders() throws Exception {
        try (FakeWsServer s = new FakeWsServer()) {
            FutureTask<WebSocketClient> f = connect(s, 2000);
            try (FakeWsServer.Conn c = s.accept()) {
                T.eq("GET /tv/connect?x=1 HTTP/1.1", c.requestLine);
                T.eq("127.0.0.1:" + s.server.getLocalPort(), c.headers.get("host"));
                T.eq("websocket", c.headers.get("upgrade"));
                T.eq("Upgrade", c.headers.get("connection"));
                T.eq("13", c.headers.get("sec-websocket-version"));
                T.eq(16, Base64.getDecoder().decode(c.headers.get("sec-websocket-key")).length);
                T.eq("Bearer tv_x.secret", c.headers.get("authorization"));
                c.upgrade();
                f.get(5, TimeUnit.SECONDS).close();
            }
        }
    }

    public void testWrongAcceptIsRefused() throws Exception {
        try (FakeWsServer s = new FakeWsServer()) {
            FutureTask<WebSocketClient> f = connect(s, 2000);
            try (FakeWsServer.Conn c = s.accept()) {
                c.upgradeWithAccept(FakeWsServer.accept("dGhlIHNhbXBsZSBub25jZQ=="));
                T.contains(failure(f).getMessage(), "Sec-WebSocket-Accept");
            }
        }
    }

    public void test401BeforeTheUpgradeIsDistinct() throws Exception {
        try (FakeWsServer s = new FakeWsServer()) {
            FutureTask<WebSocketClient> f = connect(s, 2000);
            s.accept().refuse(401);
            Throwable e = failure(f);
            T.check(e instanceof WebSocketClient.UpgradeRefused, "UpgradeRefused: " + e);
            T.eq(401, ((WebSocketClient.UpgradeRefused) e).status);
        }
    }

    public void testClientFramesAreMaskedTextOfAnySize() throws Exception {
        try (FakeWsServer s = new FakeWsServer()) {
            FutureTask<WebSocketClient> f = connect(s, 2000);
            try (FakeWsServer.Conn c = s.accept()) {
                c.upgrade();
                WebSocketClient ws = f.get(5, TimeUnit.SECONDS);
                char[] big = new char[70_000];
                Arrays.fill(big, 'é');
                for (String text : new String[] {"hello", new String(big, 0, 100), new String(big)}) {
                    ws.sendText(text);
                    FakeWsServer.Frame fr = c.read();
                    T.check(fr.masked, "client frames are masked");
                    T.check(fr.fin, "one frame");
                    T.eq(FakeWsServer.TEXT, fr.op);
                    T.eq(text, fr.text());
                }
                ws.close();
            }
        }
    }

    public void testFragmentsAreReassembledAndPingsAnswered() throws Exception {
        try (FakeWsServer s = new FakeWsServer()) {
            FutureTask<WebSocketClient> f = connect(s, 2000);
            try (FakeWsServer.Conn c = s.accept()) {
                c.upgrade();
                WebSocketClient ws = f.get(5, TimeUnit.SECONDS);
                byte[] arabic = "مرحبا".getBytes(StandardCharsets.UTF_8);
                c.send(FakeWsServer.TEXT, false, "{\"a\":\"".getBytes(StandardCharsets.UTF_8));
                c.send(FakeWsServer.PING, true, new byte[] {1, 2, 3});
                // A UTF-8 sequence split across frames.
                c.send(FakeWsServer.CONTINUATION, false, Arrays.copyOfRange(arabic, 0, 3));
                c.send(FakeWsServer.PONG, true, new byte[0]);
                c.send(FakeWsServer.CONTINUATION, true, concat(Arrays.copyOfRange(arabic, 3, arabic.length),
                        "\"}".getBytes(StandardCharsets.UTF_8)));
                c.sendText("second");
                T.eq("{\"a\":\"مرحبا\"}", ws.receive());
                FakeWsServer.Frame pong = c.read();
                T.eq(FakeWsServer.PONG, pong.op);
                T.check(pong.masked, "masked pong");
                T.eq("[1, 2, 3]", Arrays.toString(pong.payload));
                T.eq("second", ws.receive());
                ws.close();
            }
        }
    }

    public void testServerCloseIsEchoedWithItsCode() throws Exception {
        try (FakeWsServer s = new FakeWsServer()) {
            FutureTask<WebSocketClient> f = connect(s, 2000);
            try (FakeWsServer.Conn c = s.accept()) {
                c.upgrade();
                WebSocketClient ws = f.get(5, TimeUnit.SECONDS);
                c.sendClose(4401);
                WebSocketClient.Closed e = T.throwsA(WebSocketClient.Closed.class, ws::receive);
                T.eq(4401, e.code);
                FakeWsServer.Frame echo = c.read();
                T.eq(FakeWsServer.CLOSE, echo.op);
                T.eq(4401, echo.closeCode());
                T.throwsA(IOException.class, () -> ws.sendText("late"));
            }
        }
    }

    public void testClientCloseSendsItsCode() throws Exception {
        try (FakeWsServer s = new FakeWsServer()) {
            FutureTask<WebSocketClient> f = connect(s, 2000);
            try (FakeWsServer.Conn c = s.accept()) {
                c.upgrade();
                f.get(5, TimeUnit.SECONDS).close(1001, "bye");
                FakeWsServer.Frame fr = c.read();
                T.eq(FakeWsServer.CLOSE, fr.op);
                T.eq(1001, fr.closeCode());
                T.eq("bye", new String(fr.payload, 2, fr.payload.length - 2, StandardCharsets.UTF_8));
            }
        }
    }

    public void testOversizeAndBinaryMessagesCloseWithTheirCodes() throws Exception {
        try (FakeWsServer s = new FakeWsServer()) {
            FutureTask<WebSocketClient> f = connect(s, 2000);
            try (FakeWsServer.Conn c = s.accept()) {
                c.upgrade();
                WebSocketClient ws = f.get(5, TimeUnit.SECONDS);
                // Header only: 8 MiB + 1 announced, nothing sent after it.
                c.out.write(new byte[] {(byte) 0x81, 127, 0, 0, 0, 0, 0, (byte) 0x80, 0, 1});
                c.out.flush();
                T.contains(T.throwsA(IOException.class, ws::receive).getMessage(), "too large");
                T.eq(1009, c.read().closeCode());
            }
            f = connect(s, 2000);
            try (FakeWsServer.Conn c = s.accept()) {
                c.upgrade();
                WebSocketClient ws = f.get(5, TimeUnit.SECONDS);
                c.send(FakeWsServer.BINARY, true, new byte[] {1});
                T.throwsA(IOException.class, ws::receive);
                T.eq(1003, c.read().closeCode());
            }
        }
    }

    public void testExactlyMaxMessageIsAccepted() throws Exception {
        try (FakeWsServer s = new FakeWsServer()) {
            FutureTask<WebSocketClient> f = connect(s, 5000);
            try (FakeWsServer.Conn c = s.accept()) {
                c.upgrade();
                WebSocketClient ws = f.get(5, TimeUnit.SECONDS);
                byte[] half = new byte[WebSocketClient.MAX_MESSAGE / 2];
                Arrays.fill(half, (byte) 'x');
                FutureTask<String> got = background(ws::receive);
                c.send(FakeWsServer.TEXT, false, half);
                c.send(FakeWsServer.CONTINUATION, true, half);
                T.eq(WebSocketClient.MAX_MESSAGE, got.get(10, TimeUnit.SECONDS).length());
                ws.close();
            }
        }
    }

    public void testReadTimeout() throws Exception {
        try (FakeWsServer s = new FakeWsServer()) {
            FutureTask<WebSocketClient> f = connect(s, 200);
            try (FakeWsServer.Conn c = s.accept()) {
                c.upgrade();
                WebSocketClient ws = f.get(5, TimeUnit.SECONDS);
                T.throwsA(SocketTimeoutException.class, ws::receive);
                ws.close();
            }
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }
}
