package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** End-to-end over a real socket: HttpServer + McpHttpHandler + McpServer with the fake contract. */
public class HttpServerTest {
    private static final String AUTH = "Authorization: Bearer " + Fixtures.TOKEN + "\r\n";
    private static final String PING = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";

    static final class Response {
        int status;
        final Map<String, String> headers = new LinkedHashMap<>();
        String body;
    }

    private HttpServer start(int maxBody) throws Exception {
        HttpServer.Config c = new HttpServer.Config();
        c.bindHost = "127.0.0.1";
        c.port = 0;
        c.threads = 2;
        c.maxBodyBytes = maxBody;
        c.readTimeoutMs = 3000;
        HttpServer s = new HttpServer(c, Fixtures.handler(), Log.NONE);
        s.start();
        return s;
    }

    private interface WithServer {
        void run(HttpServer server) throws Exception;
    }

    private void withServer(WithServer body) throws Exception {
        HttpServer s = start(1 << 20);
        try {
            body.run(s);
        } finally {
            s.stop();
        }
    }

    private static String post(String path, String extraHeaders, String body) {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        return "POST " + path + " HTTP/1.1\r\nHost: tv\r\nContent-Type: application/json\r\n"
                + "Accept: application/json, text/event-stream\r\nContent-Length: " + b.length + "\r\n"
                + extraHeaders + "\r\n" + body;
    }

    /** Sends raw bytes on a new connection and reads one response. */
    private static Response exchange(HttpServer s, String raw) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", s.getPort())) {
            socket.setSoTimeout(5000);
            socket.getOutputStream().write(raw.getBytes(StandardCharsets.UTF_8));
            socket.getOutputStream().flush();
            return read(socket.getInputStream());
        }
    }

    static Response read(InputStream in) throws IOException {
        Response r = new Response();
        String status = line(in);
        r.status = Integer.parseInt(status.split(" ")[1]);
        String h;
        while (!(h = line(in)).isEmpty()) {
            int colon = h.indexOf(':');
            r.headers.put(h.substring(0, colon).toLowerCase(Locale.ROOT), h.substring(colon + 1).trim());
        }
        int len = Integer.parseInt(r.headers.get("content-length"));
        byte[] body = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(body, off, len - off);
            if (n < 0) throw new IOException("short body");
            off += n;
        }
        r.body = new String(body, StandardCharsets.UTF_8);
        return r;
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != '\n') {
            if (c < 0) throw new IOException("EOF");
            if (c != '\r') b.write(c);
        }
        return new String(b.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    public void testPostReturnsJson() throws Exception {
        withServer(s -> {
            Response r = exchange(s, post("/mcp", AUTH + "MCP-Protocol-Version: 2025-06-18\r\n", PING));
            T.eq(200, r.status);
            T.eq("application/json", r.headers.get("content-type"));
            T.eq("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}", r.body);
        });
    }

    public void testKeepAliveServesSeveralRequests() throws Exception {
        withServer(s -> {
            try (Socket socket = new Socket("127.0.0.1", s.getPort())) {
                socket.setSoTimeout(5000);
                OutputStream out = socket.getOutputStream();
                InputStream in = socket.getInputStream();
                for (int i = 0; i < 3; i++) {
                    out.write(post("/mcp", AUTH, PING).getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    Response r = read(in);
                    T.eq(200, r.status);
                    T.eq("keep-alive", r.headers.get("connection"));
                }
            }
        });
    }

    public void testUtf8BodiesRoundTrip() throws Exception {
        withServer(s -> {
            String body = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":\"tv_echo\","
                    + "\"arguments\":{\"text\":\"أغاني هادئة\"}}}";
            Response r = exchange(s, post("/mcp", AUTH, body));
            T.eq(200, r.status);
            Map<String, Object> sc = map(map(map(Json.parse(r.body)).get("result")).get("structuredContent"));
            T.eq("أغاني هادئة", map(sc.get("args")).get("text"));
        });
    }

    public void testNotificationIs202WithEmptyBody() throws Exception {
        withServer(s -> {
            Response r = exchange(s, post("/mcp", AUTH, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"));
            T.eq(202, r.status);
            T.eq("", r.body);
        });
    }

    public void testAuthRequired() throws Exception {
        withServer(s -> {
            Response missing = exchange(s, post("/mcp", "", PING));
            T.eq(401, missing.status);
            T.eq("Bearer realm=\"tvmcp\"", missing.headers.get("www-authenticate"));
            T.eq("", missing.body);
            T.eq(401, exchange(s, post("/mcp", "Authorization: Bearer nope\r\n", PING)).status);
            T.eq(401, exchange(s, post("/mcp", "Authorization: Basic " + Fixtures.TOKEN + "\r\n", PING)).status);
            T.eq(401, exchange(s, "GET /mcp HTTP/1.1\r\nHost: tv\r\n\r\n").status);
        });
    }

    public void testOriginIsForbidden() throws Exception {
        withServer(s -> {
            T.eq(403, exchange(s, post("/mcp", AUTH + "Origin: http://evil.example\r\n", PING)).status);
            T.eq(403, exchange(s, post("/mcp", "Origin: null\r\n", PING)).status);
        });
    }

    public void testMethodsOtherThanPostAre405() throws Exception {
        withServer(s -> {
            Response get = exchange(s, "GET /mcp HTTP/1.1\r\nHost: tv\r\nAccept: text/event-stream\r\n" + AUTH + "\r\n");
            T.eq(405, get.status);
            T.eq("POST", get.headers.get("allow"));
            T.eq(405, exchange(s, "DELETE /mcp HTTP/1.1\r\nHost: tv\r\n" + AUTH + "\r\n").status);
            T.eq(405, exchange(s, "PUT /mcp HTTP/1.1\r\nHost: tv\r\nContent-Length: 0\r\n" + AUTH + "\r\n").status);
        });
    }

    public void testUnknownPathsAndWellKnownAre404WithoutAuth() throws Exception {
        withServer(s -> {
            T.eq(404, exchange(s, "GET /.well-known/oauth-protected-resource HTTP/1.1\r\nHost: tv\r\n\r\n").status);
            T.eq(404, exchange(s, "GET /.well-known/oauth-authorization-server HTTP/1.1\r\nHost: tv\r\n\r\n").status);
            T.eq(404, exchange(s, post("/", AUTH, PING)).status);
            T.eq(404, exchange(s, post("/mcp/", AUTH, PING)).status);
            T.eq(200, exchange(s, post("/mcp?x=1", AUTH, PING)).status);
        });
    }

    public void testProtocolVersionHeader() throws Exception {
        withServer(s -> {
            T.eq(200, exchange(s, post("/mcp", AUTH + "MCP-Protocol-Version: 2025-03-26\r\n", PING)).status);
            Response bad = exchange(s, post("/mcp", AUTH + "MCP-Protocol-Version: 2024-11-05\r\n", PING));
            T.eq(400, bad.status);
            T.contains(bad.body, "-32600");
        });
    }

    public void testMalformedJsonIs400() throws Exception {
        withServer(s -> {
            Response r = exchange(s, post("/mcp", AUTH, "{oops"));
            T.eq(400, r.status);
            T.contains(r.body, "-32700");
            T.eq(400, exchange(s, post("/mcp", AUTH, "[" + PING + "]")).status);
        });
    }

    public void testBodyLimitIs413() throws Exception {
        HttpServer s = start(64);
        try {
            StringBuilder big = new StringBuilder("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\",\"pad\":\"");
            for (int i = 0; i < 100; i++) big.append('x');
            big.append("\"}");
            T.eq(413, exchange(s, post("/mcp", AUTH, big.toString())).status);
            T.eq(200, exchange(s, post("/mcp", AUTH, PING)).status);
        } finally {
            s.stop();
        }
    }

    public void testChunkedAndMissingLengthAre411() throws Exception {
        withServer(s -> {
            T.eq(411, exchange(s, "POST /mcp HTTP/1.1\r\nHost: tv\r\n" + AUTH
                    + "Transfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n0\r\n\r\n").status);
            Response r = exchange(s, "POST /mcp HTTP/1.1\r\nHost: tv\r\n" + AUTH + "Connection: close\r\n\r\n");
            T.eq(411, r.status);
            T.eq("close", r.headers.get("connection"));
        });
    }

    public void testMalformedRequestsAre400() throws Exception {
        withServer(s -> {
            T.eq(400, exchange(s, "GARBAGE\r\n\r\n").status);
            T.eq(400, exchange(s, "post /mcp HTTP/1.1\r\n\r\n").status);
            T.eq(505, exchange(s, "POST /mcp HTTP/2.0\r\n\r\n").status);
            T.eq(400, exchange(s, "POST /mcp HTTP/1.1\r\nContent-Length: abc\r\n\r\n").status);
            T.eq(400, exchange(s, "POST /mcp HTTP/1.1\r\nContent-Length: 2\r\nContent-Length: 3\r\n\r\n{}").status);
            T.eq(400, exchange(s, "POST /mcp HTTP/1.1\r\nBad Header\r\n\r\n").status);
        });
    }

    public void testExpectContinue() throws Exception {
        withServer(s -> {
            try (Socket socket = new Socket("127.0.0.1", s.getPort())) {
                socket.setSoTimeout(5000);
                OutputStream out = socket.getOutputStream();
                InputStream in = socket.getInputStream();
                byte[] body = PING.getBytes(StandardCharsets.UTF_8);
                out.write(("POST /mcp HTTP/1.1\r\nHost: tv\r\n" + AUTH + "Expect: 100-continue\r\nContent-Length: "
                        + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.flush();
                T.eq("HTTP/1.1 100 Continue", line(in));
                T.eq("", line(in));
                out.write(body);
                out.flush();
                T.eq(200, read(in).status);
            }
        });
    }

    private static HttpServer startWith(java.util.function.Consumer<HttpServer.Config> tune) throws Exception {
        HttpServer.Config c = new HttpServer.Config();
        c.bindHost = "127.0.0.1";
        c.port = 0;
        c.threads = 4;
        tune.accept(c);
        HttpServer s = new HttpServer(c, Fixtures.handler(), Log.NONE);
        s.start();
        return s;
    }

    /** Milliseconds until the server closes this connection (read returns -1), failing after 3 s. */
    private static long closedAfter(Socket socket) throws IOException {
        long t0 = System.nanoTime();
        socket.setSoTimeout(3000);
        T.eq(-1, socket.getInputStream().read());
        return (System.nanoTime() - t0) / 1_000_000;
    }

    public void testSilentConnectionsAreClosedSoon() throws Exception {
        HttpServer s = startWith(c -> c.idleTimeoutMs = 300);
        try (Socket socket = new Socket("127.0.0.1", s.getPort())) {
            long ms = closedAfter(socket);
            T.check(ms < 2000, "closed after " + ms + " ms");
        } finally {
            s.stop();
        }
    }

    public void testIdleKeepAliveIsClosedAndAnnounced() throws Exception {
        HttpServer s = startWith(c -> c.idleTimeoutMs = 300);
        try (Socket socket = new Socket("127.0.0.1", s.getPort())) {
            socket.setSoTimeout(3000);
            socket.getOutputStream().write(post("/mcp", AUTH, PING).getBytes(StandardCharsets.UTF_8));
            Response r = read(socket.getInputStream());
            T.eq(200, r.status);
            T.eq("keep-alive", r.headers.get("connection"));
            T.eq("timeout=1", r.headers.get("keep-alive"));
            long ms = closedAfter(socket);
            T.check(ms < 2000, "closed after " + ms + " ms");
        } finally {
            s.stop();
        }
    }

    public void testConnectionsPerAddressAreCapped() throws Exception {
        HttpServer s = startWith(c -> {
            c.maxConnectionsPerIp = 2;
            c.idleTimeoutMs = 3000;
        });
        Socket a = new Socket("127.0.0.1", s.getPort());
        Socket b = new Socket("127.0.0.1", s.getPort());
        try {
            Thread.sleep(100); // both accepted
            Response r = exchange(s, post("/mcp", AUTH, PING));
            T.eq(503, r.status);
            T.contains(r.body, "Too many connections");
            a.close();
            Response ok = null;
            for (int i = 0; i < 40 && (ok == null || ok.status != 200); i++) {
                Thread.sleep(50);
                ok = exchange(s, post("/mcp", AUTH, PING));
            }
            T.eq(200, ok.status); // a slot came back when a closed
        } finally {
            a.close();
            b.close();
            s.stop();
        }
    }

    public void testDrainingAnUnreadBodyIsTimeBoxed() throws Exception {
        HttpServer s = startWith(c -> {
            c.threads = 1;
            c.maxBodyBytes = 1000;
            c.drainMaxMs = 300;
        });
        try (Socket slow = new Socket("127.0.0.1", s.getPort())) {
            OutputStream out = slow.getOutputStream();
            out.write(("POST /mcp HTTP/1.1\r\nHost: tv\r\n" + AUTH + "Content-Length: 100000\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush();
            slow.setSoTimeout(3000);
            T.eq(413, read(slow.getInputStream()).status);
            // Keep trickling the body: the one server thread must not stay on this connection.
            Thread trickle = new Thread(() -> {
                try {
                    for (int i = 0; i < 40; i++) {
                        out.write('x');
                        out.flush();
                        Thread.sleep(50);
                    }
                } catch (Exception gone) {
                    // the server closed the connection
                }
            });
            trickle.setDaemon(true);
            trickle.start();
            Thread.sleep(900);
            T.eq(200, exchange(s, post("/mcp", AUTH, PING)).status);
            trickle.join(5000);
        } finally {
            s.stop();
        }
    }

    public void testHttp10ClosesByDefault() throws Exception {
        withServer(s -> {
            Response r = exchange(s, post("/mcp", AUTH, PING).replace("HTTP/1.1", "HTTP/1.0"));
            T.eq(200, r.status);
            T.eq("close", r.headers.get("connection"));
        });
    }
}
