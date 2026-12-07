package app.androidtv.mcpserver.core;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A minimal HTTP/1.1 server on {@link ServerSocket}, enough for MCP Streamable HTTP with plain JSON responses.
 *
 * <ul>
 *   <li>Bodies need {@code Content-Length}. Chunked request bodies are not supported: any
 *       {@code Transfer-Encoding} gets 411 (MCP clients send small JSON bodies with a length).</li>
 *   <li>Limits: body {@link Config#maxBodyBytes} (413), request line 8 KiB, headers 100 lines / 32 KiB (431),
 *       per-read timeout and a whole-request deadline (408), a fixed thread pool (503 when all busy), at most
 *       {@link Config#maxConnectionsPerIp} connections per client address (503 beyond).</li>
 *   <li>Slow clients cannot hold a thread for long: the first byte of each request must arrive within
 *       {@link Config#idleTimeoutMs} (also the idle keep-alive timeout, announced in {@code Keep-Alive}), and
 *       discarding an unread body before closing stops after {@link Config#drainMaxMs}.</li>
 *   <li>Keep-alive is supported (HTTP/1.1 default) up to {@link Config#maxRequestsPerConnection}.</li>
 *   <li>{@code Expect: 100-continue} is honoured so curl does not stall on bodies over 1 KiB.</li>
 * </ul>
 */
public final class HttpServer {
    public interface Handler {
        HttpResponse handle(HttpRequest request);
    }

    public static final class Config {
        public String bindHost = "0.0.0.0";
        public int port = 8765;
        public int threads = 8;
        public int maxBodyBytes = 1 << 20;
        public int readTimeoutMs = 5_000;
        public int requestDeadlineMs = 10_000;
        /** First byte of a request (new or keep-alive connection) within this, else the connection closes. */
        public int idleTimeoutMs = 5_000;
        public int maxConnectionsPerIp = 4;
        /** Total time spent discarding an unread body before closing. */
        public int drainMaxMs = 2_000;
        public int maxRequestsPerConnection = 1000;
    }

    static final int MAX_LINE_BYTES = 8192;
    static final int MAX_HEADER_LINES = 100;
    static final int MAX_HEADER_BYTES = 32 * 1024;

    private final Config config;
    private final Handler handler;
    private final Log log;
    private ServerSocket serverSocket;
    private ThreadPoolExecutor pool;
    private Thread acceptThread;
    private volatile boolean running;
    /** Open connections per client address. */
    private final ConcurrentHashMap<InetAddress, Integer> perIp = new ConcurrentHashMap<>();

    public HttpServer(Config config, Handler handler, Log log) {
        this.config = config;
        this.handler = handler;
        this.log = log;
    }

    /** Binds and starts accepting. Throws if the port cannot be bound. */
    public synchronized void start() throws IOException {
        if (running) return;
        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress(config.bindHost, config.port), 50);
        serverSocket = ss;
        final AtomicInteger n = new AtomicInteger();
        pool = new ThreadPoolExecutor(config.threads, config.threads, 60, TimeUnit.SECONDS,
                new SynchronousQueue<Runnable>(), r -> {
                    Thread t = new Thread(r, "tvmcp-http-" + n.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                });
        running = true;
        acceptThread = new Thread(this::acceptLoop, "tvmcp-http-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        log.info("HTTP server listening on " + config.bindHost + ":" + getPort());
    }

    public synchronized void stop() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
                // closing anyway
            }
        }
        if (pool != null) pool.shutdownNow();
        log.info("HTTP server stopped");
    }

    public boolean isRunning() {
        return running;
    }

    /** The bound port (useful with port 0 in tests), or -1 if not started. */
    public int getPort() {
        ServerSocket ss = serverSocket;
        return ss == null ? -1 : ss.getLocalPort();
    }

    private void acceptLoop() {
        while (running) {
            final Socket socket;
            try {
                socket = serverSocket.accept();
            } catch (IOException e) {
                if (running) log.warn("accept failed", e);
                continue;
            }
            final InetAddress addr = socket.getInetAddress();
            int open = perIp.merge(addr, 1, Integer::sum);
            if (open > config.maxConnectionsPerIp) {
                release(addr);
                refuse(socket, "Too many connections from this address");
                continue;
            }
            try {
                pool.execute(() -> {
                    try {
                        serve(socket);
                    } finally {
                        release(addr);
                    }
                });
            } catch (RejectedExecutionException busy) {
                release(addr);
                refuse(socket, "Server busy");
            }
        }
    }

    private void release(InetAddress addr) {
        perIp.computeIfPresent(addr, (k, v) -> v <= 1 ? null : v - 1);
    }

    private static void refuse(Socket socket, String why) {
        try {
            socket.setSoTimeout(1000);
            writeResponse(socket.getOutputStream(), HttpResponse.text(503, why), -1, false);
        } catch (IOException ignored) {
            // client gone
        }
        closeQuietly(socket);
    }

    private void serve(Socket socket) {
        try {
            socket.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = new BufferedOutputStream(socket.getOutputStream());
            for (int served = 0; served < config.maxRequestsPerConnection; served++) {
                // A new or kept-alive connection that sends nothing is closed soon (slowloris, idle clients).
                socket.setSoTimeout(config.idleTimeoutMs);
                in.mark(1);
                if (in.read() < 0) return; // clean close between requests
                in.reset();
                socket.setSoTimeout(config.readTimeoutMs);
                HttpRequest request;
                try {
                    request = readRequest(in, out);
                } catch (HttpException e) {
                    writeResponse(out, HttpResponse.text(e.status, e.getMessage()), -1, false);
                    drainBeforeClose(socket, in, config.drainMaxMs);
                    return;
                }
                if (request == null) return;
                HttpResponse response;
                try {
                    response = handler.handle(request);
                } catch (RuntimeException e) {
                    log.warn("handler failed", e);
                    response = HttpResponse.text(500, "Internal error").closing();
                }
                boolean keepAlive = request.keepAlive() && !response.close
                        && served + 1 < config.maxRequestsPerConnection;
                writeResponse(out, response, keepAlive ? config.idleTimeoutMs : -1, "HEAD".equals(request.method));
                if (!keepAlive) return;
            }
        } catch (SocketTimeoutException | SocketException e) {
            // idle keep-alive connection timed out, or the client went away
        } catch (IOException e) {
            log.warn("connection failed", e);
        } finally {
            closeQuietly(socket);
        }
    }

    // --------------------------------------------------------------------------------------- reading

    /** Reads one request; returns null on EOF before the first byte. */
    HttpRequest readRequest(InputStream in, OutputStream out) throws IOException, HttpException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.requestDeadlineMs);
        String requestLine = readLine(in, deadline, MAX_LINE_BYTES, true);
        if (requestLine == null) return null;
        String[] parts = requestLine.split(" ", -1);
        if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty()) {
            throw new HttpException(400, "Malformed request line");
        }
        String method = parts[0];
        for (int i = 0; i < method.length(); i++) {
            char c = method.charAt(i);
            if (c < 'A' || c > 'Z') throw new HttpException(400, "Malformed method");
        }
        String version = parts[2];
        if (!version.equals("HTTP/1.1") && !version.equals("HTTP/1.0")) {
            throw new HttpException(505, "Only HTTP/1.0 and HTTP/1.1 are supported");
        }

        Map<String, List<String>> headers = new LinkedHashMap<>();
        int headerBytes = 0;
        for (int lines = 0; ; lines++) {
            String line = readLine(in, deadline, MAX_HEADER_BYTES, false);
            if (line == null) throw new HttpException(400, "Connection closed inside headers");
            if (line.isEmpty()) break;
            headerBytes += line.length() + 2;
            if (lines >= MAX_HEADER_LINES || headerBytes > MAX_HEADER_BYTES) {
                throw new HttpException(431, "Request headers too large");
            }
            if (line.charAt(0) == ' ' || line.charAt(0) == '\t') throw new HttpException(400, "Header folding is not supported");
            int colon = line.indexOf(':');
            if (colon <= 0) throw new HttpException(400, "Malformed header");
            String name = line.substring(0, colon);
            for (int i = 0; i < name.length(); i++) {
                char c = name.charAt(i);
                if (c <= ' ' || c >= 0x7f) throw new HttpException(400, "Malformed header name");
            }
            String value = line.substring(colon + 1).trim();
            List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
            if (values == null) {
                values = new ArrayList<>(1);
                headers.put(name.toLowerCase(Locale.ROOT), values);
            }
            values.add(value);
        }

        if (headers.containsKey("transfer-encoding")) {
            throw new HttpException(411, "Chunked or encoded request bodies are not supported; send Content-Length");
        }
        long length = contentLength(headers.get("content-length"));
        if (length < 0) {
            if ("POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method)) {
                throw new HttpException(411, "Content-Length required");
            }
            length = 0;
        }
        if (length > config.maxBodyBytes) {
            throw new HttpException(413, "Request body over " + config.maxBodyBytes + " bytes");
        }
        byte[] body = new byte[(int) length];
        if (length > 0) {
            List<String> expect = headers.get("expect");
            if (expect != null && expect.get(0).equalsIgnoreCase("100-continue") && !"HTTP/1.0".equals(version)) {
                out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
            }
            readFully(in, body, deadline);
        }
        return new HttpRequest(method, parts[1], version, headers, body);
    }

    /** -1 when absent; 400 for malformed or conflicting values. */
    private static long contentLength(List<String> values) throws HttpException {
        if (values == null) return -1;
        long result = -1;
        for (String v : values) {
            if (v.isEmpty() || v.length() > 12) throw new HttpException(400, "Bad Content-Length");
            for (int i = 0; i < v.length(); i++) {
                if (v.charAt(i) < '0' || v.charAt(i) > '9') throw new HttpException(400, "Bad Content-Length");
            }
            long n = Long.parseLong(v);
            if (result >= 0 && n != result) throw new HttpException(400, "Conflicting Content-Length");
            result = n;
        }
        return result;
    }

    /** Reads a CRLF (or LF) terminated ISO-8859-1 line without the terminator; null on EOF at line start. */
    private static String readLine(InputStream in, long deadline, int max, boolean eofOk) throws IOException, HttpException {
        StringBuilder sb = new StringBuilder();
        while (true) {
            checkDeadline(deadline);
            int b = in.read();
            if (b < 0) {
                if (sb.length() == 0 && eofOk) return null;
                throw new HttpException(400, "Unexpected end of request");
            }
            if (b == '\n') {
                int n = sb.length();
                if (n > 0 && sb.charAt(n - 1) == '\r') sb.setLength(n - 1);
                return sb.toString();
            }
            if (sb.length() >= max) {
                throw new HttpException(eofOk ? 400 : 431, eofOk ? "Request line too long" : "Header line too long");
            }
            sb.append((char) b);
        }
    }

    private static void readFully(InputStream in, byte[] buf, long deadline) throws IOException, HttpException {
        int off = 0;
        while (off < buf.length) {
            checkDeadline(deadline);
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) throw new HttpException(400, "Body shorter than Content-Length");
            off += n;
        }
    }

    private static void checkDeadline(long deadline) throws HttpException {
        if (System.nanoTime() - deadline > 0) throw new HttpException(408, "Request took too long");
    }

    // --------------------------------------------------------------------------------------- writing

    /** keepAliveMs: the idle timeout to announce on a kept-alive connection, or negative to close it. */
    static void writeResponse(OutputStream out, HttpResponse r, int keepAliveMs, boolean headOnly) throws IOException {
        boolean keepAlive = keepAliveMs >= 0;
        StringBuilder sb = new StringBuilder(256);
        sb.append("HTTP/1.1 ").append(r.status).append(' ').append(HttpResponse.reason(r.status)).append("\r\n");
        for (Map.Entry<String, String> h : r.headers.entrySet()) {
            sb.append(h.getKey()).append(": ").append(h.getValue()).append("\r\n");
        }
        sb.append("Content-Length: ").append(r.body.length).append("\r\n");
        sb.append("Cache-Control: no-store\r\n");
        if (keepAlive) sb.append("Keep-Alive: timeout=").append(Math.max(1, keepAliveMs / 1000)).append("\r\n");
        sb.append("Connection: ").append(keepAlive ? "keep-alive" : "close").append("\r\n\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
        if (!headOnly) out.write(r.body);
        out.flush();
    }

    /**
     * After rejecting a request whose body we did not read, half-close and discard what the client still
     * sends (briefly), so closing does not reset the connection and destroy the error response in flight.
     */
    private static void drainBeforeClose(Socket socket, InputStream in, int maxMs) {
        try {
            socket.shutdownOutput();
            socket.setSoTimeout(Math.max(1, Math.min(500, maxMs)));
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(maxMs);
            byte[] sink = new byte[8192];
            long budget = 2L << 20;
            int n;
            while (budget > 0 && System.nanoTime() - deadline < 0 && (n = in.read(sink)) >= 0) budget -= n;
        } catch (IOException ignored) {
            // timed out or reset: we tried
        }
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException ignored) {
            // already closed
        }
    }
}
