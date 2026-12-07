package app.androidtv.mcpserver.core;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** A WebSocket server on a real loopback socket for the relay tests: raw frames, so tests can break the rules. */
final class FakeWsServer implements AutoCloseable {
    static final int TEXT = 0x1, BINARY = 0x2, CONTINUATION = 0x0, CLOSE = 0x8, PING = 0x9, PONG = 0xA;

    /** One frame as the client sent it, unmasked. */
    static final class Frame {
        final boolean fin;
        final int op;
        final boolean masked;
        final byte[] payload;

        Frame(boolean fin, int op, boolean masked, byte[] payload) {
            this.fin = fin;
            this.op = op;
            this.masked = masked;
            this.payload = payload;
        }

        String text() {
            return new String(payload, StandardCharsets.UTF_8);
        }

        int closeCode() {
            return (payload[0] & 0xFF) << 8 | (payload[1] & 0xFF);
        }
    }

    /** One accepted connection: its upgrade request, then frames both ways. */
    static final class Conn implements AutoCloseable {
        final Socket socket;
        final InputStream in;
        final OutputStream out;
        final String requestLine;
        /** Lower-case names. */
        final Map<String, String> headers = new LinkedHashMap<>();

        Conn(Socket socket) throws IOException {
            this.socket = socket;
            socket.setSoTimeout(5000);
            this.in = new BufferedInputStream(socket.getInputStream());
            this.out = socket.getOutputStream();
            String[] lines = readHead().split("\r\n");
            requestLine = lines[0];
            for (int i = 1; i < lines.length; i++) {
                int c = lines[i].indexOf(':');
                headers.put(lines[i].substring(0, c).trim().toLowerCase(Locale.ROOT), lines[i].substring(c + 1).trim());
            }
        }

        private String readHead() throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            while (!b.toString("ISO-8859-1").endsWith("\r\n\r\n")) {
                int c = in.read();
                if (c < 0) throw new EOFException();
                b.write(c);
            }
            return b.toString("ISO-8859-1");
        }

        void upgrade() throws Exception {
            upgradeWithAccept(accept(headers.get("sec-websocket-key")));
        }

        void upgradeWithAccept(String accept) throws IOException {
            raw("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n");
        }

        void refuse(int status) throws IOException {
            raw("HTTP/1.1 " + status + " No\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
            socket.close();
        }

        void raw(String s) throws IOException {
            out.write(s.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
        }

        synchronized void send(int op, boolean fin, byte[] payload) throws IOException {
            ByteArrayOutputStream f = new ByteArrayOutputStream();
            f.write((fin ? 0x80 : 0) | op);
            int n = payload.length;
            if (n < 126) {
                f.write(n);
            } else if (n <= 0xFFFF) {
                f.write(126);
                f.write(n >> 8);
                f.write(n);
            } else {
                f.write(127);
                for (int i = 7; i >= 0; i--) f.write((int) ((long) n >> (8 * i)));
            }
            f.write(payload);
            out.write(f.toByteArray());
            out.flush();
        }

        void sendText(String s) throws IOException {
            send(TEXT, true, s.getBytes(StandardCharsets.UTF_8));
        }

        void sendClose(int code) throws IOException {
            send(CLOSE, true, new byte[] {(byte) (code >> 8), (byte) code});
        }

        Frame read() throws IOException {
            int b0 = readByte();
            int b1 = readByte();
            long len = b1 & 0x7F;
            if (len == 126) len = readByte() << 8 | readByte();
            else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) len = len << 8 | readByte();
            }
            boolean masked = (b1 & 0x80) != 0;
            byte[] mask = new byte[4];
            if (masked) for (int i = 0; i < 4; i++) mask[i] = (byte) readByte();
            byte[] p = new byte[(int) len];
            for (int i = 0; i < p.length; i++) p[i] = (byte) (readByte() ^ (masked ? mask[i & 3] : 0));
            return new Frame((b0 & 0x80) != 0, b0 & 0x0F, masked, p);
        }

        /** The next text message, answering nothing and skipping nothing. */
        String readText() throws IOException {
            Frame f = read();
            if (f.op != TEXT) throw new AssertionError("expected a text frame, got op " + f.op);
            return f.text();
        }

        private int readByte() throws IOException {
            int b = in.read();
            if (b < 0) throw new EOFException("client closed");
            return b;
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    final ServerSocket server;

    FakeWsServer() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        server.setSoTimeout(10_000);
    }

    String url(String scheme) {
        return scheme + "://127.0.0.1:" + server.getLocalPort();
    }

    Conn accept() throws IOException {
        return new Conn(server.accept());
    }

    static String accept(String key) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-1")
                .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII));
        return Base64.getEncoder().encodeToString(d);
    }

    @Override
    public void close() throws IOException {
        server.close();
    }
}
