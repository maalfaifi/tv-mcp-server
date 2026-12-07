package app.androidtv.mcpserver.core.relay;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * A minimal RFC 6455 WebSocket client for the relay link (A19: no libraries): the HTTP/1.1 upgrade with a checked
 * {@code Sec-WebSocket-Accept}, masked client frames, text messages (fragments reassembled, at most
 * {@link #MAX_MESSAGE}), ping answered with pong, and the close handshake. Binary messages are refused (1003).
 * One thread receives; any thread may send.
 */
public final class WebSocketClient implements Closeable {
    public static final int MAX_MESSAGE = 8 * 1024 * 1024;
    static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int MAX_RESPONSE_HEAD = 16 * 1024;
    private static final int OP_CONTINUATION = 0x0, OP_TEXT = 0x1, OP_BINARY = 0x2;
    private static final int OP_CLOSE = 0x8, OP_PING = 0x9, OP_PONG = 0xA;

    /** Opens the TCP (and TLS) connection, so tests can use plain sockets. */
    public interface Dialer {
        Socket dial(String host, int port, boolean tls, int timeoutMs) throws IOException;
    }

    /** The upgrade was answered with this HTTP status instead of 101 (401: the credentials are not valid). */
    public static final class UpgradeRefused extends IOException {
        private static final long serialVersionUID = 1L;
        public final int status;

        UpgradeRefused(int status) {
            super("HTTP " + status + " instead of the WebSocket upgrade");
            this.status = status;
        }
    }

    /** The peer closed the connection with this code (1005: none given). */
    public static final class Closed extends IOException {
        private static final long serialVersionUID = 1L;
        public final int code;

        Closed(int code, String reason) {
            super("closed by the peer: " + code + (reason.isEmpty() ? "" : " " + reason));
            this.code = code;
        }
    }

    /** Plain TCP for ws://; for wss:// the platform's TLS with SNI, and the host name checked by {@code verifier}. */
    public static Dialer dialer(HostnameVerifier verifier) {
        return (host, port, tls, timeoutMs) -> {
            Socket plain = new Socket();
            try {
                plain.connect(new InetSocketAddress(host, port), timeoutMs);
                if (!tls) return plain;
                plain.setSoTimeout(timeoutMs);
                SSLSocket s = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                        .createSocket(plain, host, port, true);
                s.startHandshake();
                if (!verifier.verify(host, s.getSession())) {
                    s.close();
                    throw new SSLPeerUnverifiedException("certificate does not match " + host);
                }
                return s;
            } catch (IOException | RuntimeException e) {
                plain.close();
                throw e;
            }
        };
    }

    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private final SecureRandom random;
    private final Object writeLock = new Object();
    private boolean closeSent;

    private WebSocketClient(Socket socket, InputStream in, SecureRandom random) throws IOException {
        this.socket = socket;
        this.in = in;
        this.out = socket.getOutputStream();
        this.random = random;
    }

    /**
     * Connects to a ws:// or wss:// URI and upgrades. {@code headers} are added to the upgrade request (e.g.
     * Authorization). {@code readTimeoutMs} bounds the upgrade and every later read.
     */
    public static WebSocketClient connect(URI uri, Map<String, String> headers, Dialer dialer, int connectTimeoutMs,
            int readTimeoutMs) throws IOException {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("ws") && !scheme.equals("wss")) throw new IllegalArgumentException("not a ws/wss URI");
        if (uri.getHost() == null) throw new IllegalArgumentException("no host in the URI");
        boolean tls = scheme.equals("wss");
        int port = uri.getPort() == -1 ? (tls ? 443 : 80) : uri.getPort();
        Socket socket = dialer.dial(uri.getHost(), port, tls, connectTimeoutMs);
        try {
            socket.setSoTimeout(readTimeoutMs);
            socket.setTcpNoDelay(true);
            SecureRandom random = new SecureRandom();
            byte[] nonce = new byte[16];
            random.nextBytes(nonce);
            String key = Base64.getEncoder().encodeToString(nonce);
            String target = (uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath())
                    + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
            StringBuilder req = new StringBuilder()
                    .append("GET ").append(target).append(" HTTP/1.1\r\n")
                    .append("Host: ").append(uri.getHost()).append(uri.getPort() == -1 ? "" : ":" + port).append("\r\n")
                    .append("Upgrade: websocket\r\nConnection: Upgrade\r\n")
                    .append("Sec-WebSocket-Key: ").append(key).append("\r\n")
                    .append("Sec-WebSocket-Version: 13\r\n");
            for (Map.Entry<String, String> h : headers.entrySet()) {
                if (h.getKey().matches(".*[\\r\\n:].*") || h.getValue().matches("(?s).*[\\r\\n].*")) {
                    throw new IllegalArgumentException("bad header");
                }
                req.append(h.getKey()).append(": ").append(h.getValue()).append("\r\n");
            }
            req.append("\r\n");
            OutputStream o = socket.getOutputStream();
            o.write(req.toString().getBytes(StandardCharsets.UTF_8));
            o.flush();
            InputStream in = new BufferedInputStream(socket.getInputStream());
            checkUpgrade(in, accept(key));
            return new WebSocketClient(socket, in, random);
        } catch (IOException | RuntimeException e) {
            socket.close();
            throw e;
        }
    }

    static String accept(String key) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest((key + GUID).getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void checkUpgrade(InputStream in, String expectedAccept) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int matched = 0;
        while (matched < 4) {
            int b = in.read();
            if (b < 0) throw new EOFException("connection closed during the upgrade");
            if (head.size() >= MAX_RESPONSE_HEAD) throw new IOException("upgrade response too large");
            head.write(b);
            matched = b == "\r\n\r\n".charAt(matched) ? matched + 1 : b == '\r' ? 1 : 0;
        }
        String[] lines = new String(head.toByteArray(), StandardCharsets.ISO_8859_1).split("\r\n");
        String[] status = lines[0].split(" ", 3);
        if (status.length < 2 || !status[0].startsWith("HTTP/1.")) throw new IOException("not an HTTP response");
        int code;
        try {
            code = Integer.parseInt(status[1]);
        } catch (NumberFormatException e) {
            throw new IOException("bad HTTP status line");
        }
        if (code != 101) throw new UpgradeRefused(code);
        Map<String, String> h = new HashMap<>();
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon > 0) h.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT), lines[i].substring(colon + 1).trim());
        }
        if (!"websocket".equalsIgnoreCase(h.get("upgrade"))
                || !String.valueOf(h.get("connection")).toLowerCase(Locale.ROOT).contains("upgrade")) {
            throw new IOException("101 without a WebSocket upgrade");
        }
        if (!expectedAccept.equals(h.get("sec-websocket-accept"))) throw new IOException("wrong Sec-WebSocket-Accept");
    }

    /**
     * The next text message. Pings are answered and pongs skipped on the way. Throws {@link Closed} when the peer
     * closes (after echoing its close), and closes with 1002/1003/1007/1009 on a protocol violation.
     */
    public String receive() throws IOException {
        ByteArrayOutputStream message = null;
        while (true) {
            int b0 = readByte();
            int b1 = readByte();
            boolean fin = (b0 & 0x80) != 0;
            int op = b0 & 0x0F;
            if ((b0 & 0x70) != 0) throw fail(1002, "reserved bits set");
            if ((b1 & 0x80) != 0) throw fail(1002, "masked frame from the server");
            long len = b1 & 0x7F;
            if (len == 126) {
                len = readByte() << 8 | readByte();
            } else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) len = len << 8 | readByte();
                if (len < 0) throw fail(1002, "bad frame length");
            }
            boolean control = (op & 0x8) != 0;
            if (control && (len > 125 || !fin)) throw fail(1002, "bad control frame");
            int sofar = message == null ? 0 : message.size();
            if (len > MAX_MESSAGE - sofar) throw fail(1009, "message too large");
            byte[] payload = readFully((int) len);
            switch (op) {
                case OP_PING:
                    sendFrame(OP_PONG, payload);
                    continue;
                case OP_PONG:
                    continue;
                case OP_CLOSE:
                    int code = payload.length >= 2 ? (payload[0] & 0xFF) << 8 | (payload[1] & 0xFF) : 1005;
                    String reason = payload.length > 2
                            ? new String(payload, 2, payload.length - 2, StandardCharsets.UTF_8) : "";
                    close(code == 1005 ? 1000 : code, "");
                    throw new Closed(code, reason);
                case OP_TEXT:
                    if (message != null) throw fail(1002, "new message inside a fragmented one");
                    message = new ByteArrayOutputStream();
                    break;
                case OP_CONTINUATION:
                    if (message == null) throw fail(1002, "continuation without a message");
                    break;
                case OP_BINARY:
                    throw fail(1003, "binary messages are not supported");
                default:
                    throw fail(1002, "unknown opcode " + op);
            }
            message.write(payload, 0, payload.length);
            if (fin) return utf8(message.toByteArray());
        }
    }

    /** Sends one text message in a single frame. Thread-safe. */
    public void sendText(String text) throws IOException {
        sendFrame(OP_TEXT, text.getBytes(StandardCharsets.UTF_8));
    }

    /** Sends a close frame (once) and closes the socket, which also ends a blocked {@link #receive()}. */
    public void close(int code, String reason) {
        byte[] r = reason.getBytes(StandardCharsets.UTF_8);
        byte[] payload = new byte[2 + Math.min(r.length, 123)];
        payload[0] = (byte) (code >> 8);
        payload[1] = (byte) code;
        System.arraycopy(r, 0, payload, 2, payload.length - 2);
        try {
            sendFrame(OP_CLOSE, payload);
        } catch (IOException ignored) {
            // Already closed or broken: closing the socket is all that is left.
        }
        try {
            socket.close();
        } catch (IOException ignored) {
            // Nothing to do.
        }
    }

    @Override
    public void close() {
        close(1000, "");
    }

    private void sendFrame(int op, byte[] payload) throws IOException {
        int n = payload.length;
        int ext = n < 126 ? 0 : n <= 0xFFFF ? 2 : 8;
        byte[] frame = new byte[2 + ext + 4 + n];
        frame[0] = (byte) (0x80 | op);
        if (ext == 0) {
            frame[1] = (byte) (0x80 | n);
        } else if (ext == 2) {
            frame[1] = (byte) (0x80 | 126);
            frame[2] = (byte) (n >> 8);
            frame[3] = (byte) n;
        } else {
            frame[1] = (byte) (0x80 | 127);
            for (int i = 0; i < 8; i++) frame[2 + i] = (byte) ((long) n >> (56 - 8 * i));
        }
        int maskAt = 2 + ext;
        synchronized (writeLock) {
            if (closeSent) throw new IOException("the WebSocket is closed");
            if (op == OP_CLOSE) closeSent = true;
            byte[] mask = new byte[4];
            random.nextBytes(mask);
            System.arraycopy(mask, 0, frame, maskAt, 4);
            for (int i = 0; i < n; i++) frame[maskAt + 4 + i] = (byte) (payload[i] ^ mask[i & 3]);
            out.write(frame);
            out.flush();
        }
    }

    private IOException fail(int code, String why) {
        close(code, why);
        return new IOException("WebSocket protocol error: " + why);
    }

    private String utf8(byte[] b) throws IOException {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            throw fail(1007, "invalid UTF-8 in a text message");
        }
    }

    private int readByte() throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException("connection closed");
        return b;
    }

    private byte[] readFully(int n) throws IOException {
        byte[] b = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(b, off, n - off);
            if (r < 0) throw new EOFException("connection closed");
            off += r;
        }
        return b;
    }
}
