package app.androidtv.mcpserver.core.legacy.adb;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * An ADB client connection (the host side of system/core/adb/protocol.txt) over TCP. One connection carries any
 * number of concurrent streams: writes are serialized, one reader thread dispatches incoming messages by local
 * stream id. Thread-safe after {@link #handshake}.
 */
public final class AdbConnection implements Closeable {
    /** Told when the device needs the user to accept our key on screen. */
    public interface AuthListener {
        void waitingForUser();
    }

    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private final Map<Integer, Stream> streams = new ConcurrentHashMap<>();
    private final AtomicInteger nextId = new AtomicInteger(1);
    private volatile int version = AdbMessage.VERSION;
    private volatile int peerMaxPayload = 4096;
    private volatile String banner = "";
    private volatile boolean connected;
    private volatile boolean closed;
    private volatile String closeReason;
    private volatile Runnable onClose;

    private AdbConnection(Socket socket) throws IOException {
        this.socket = socket;
        this.in = new java.io.BufferedInputStream(socket.getInputStream(), 64 * 1024);
        this.out = socket.getOutputStream();
    }

    public static AdbConnection open(String host, int port, int connectTimeoutMs) throws IOException {
        Socket s = new Socket();
        try {
            s.setTcpNoDelay(true);
            s.connect(new InetSocketAddress(host, port), connectTimeoutMs);
            return new AdbConnection(s);
        } catch (IOException e) {
            s.close();
            throw e;
        }
    }

    /**
     * CNXN, then AUTH: sign the device's token with our key; if the device rejects the signature, send our
     * public key, tell the listener, and wait (without a read timeout) until the user answers the prompt on the
     * TV, the device closes the connection, or {@link #close()} is called. Every read before that point is
     * bounded by readTimeoutMs. Returns once the device sent CNXN; throws otherwise.
     */
    public void handshake(KeyPair key, String keyName, int readTimeoutMs, AuthListener listener)
            throws IOException, GeneralSecurityException {
        handshake(key, keyName, readTimeoutMs, listener, true);
    }

    /**
     * sendPublicKey false: a silent probe. If the device rejects the signature, close and throw an
     * {@link AdbException} instead of sending the key, so the TV never shows a prompt for it.
     */
    public void handshake(KeyPair key, String keyName, int readTimeoutMs, AuthListener listener, boolean sendPublicKey)
            throws IOException, GeneralSecurityException {
        send(AdbMessage.CNXN, AdbMessage.VERSION, AdbMessage.MAX_PAYLOAD, AdbMessage.cstring("host::"));
        boolean signed = false;
        boolean keySent = false;
        while (true) {
            socket.setSoTimeout(keySent ? 0 : readTimeoutMs);
            AdbMessage m;
            try {
                m = AdbMessage.read(in, AdbMessage.MAX_PAYLOAD_LIMIT, false);
            } catch (IOException e) {
                close();
                throw e;
            }
            if (m.command == AdbMessage.CNXN) {
                version = m.arg0;
                peerMaxPayload = Math.max(256, Math.min(m.arg1, AdbMessage.MAX_PAYLOAD));
                banner = new String(m.data, StandardCharsets.UTF_8).replace("\0", "");
                break;
            }
            if (m.command != AdbMessage.AUTH || m.arg0 != AdbMessage.AUTH_TOKEN) continue;
            if (!signed) {
                send(AdbMessage.AUTH, AdbMessage.AUTH_SIGNATURE, 0, AdbKeys.sign(key.getPrivate(), m.data));
                signed = true;
            } else if (!sendPublicKey) {
                close();
                throw new AdbException("the device does not accept the key yet", false, false);
            } else if (!keySent) {
                send(AdbMessage.AUTH, AdbMessage.AUTH_RSAPUBLICKEY, 0,
                        AdbKeys.publicKeyPayload((RSAPublicKey) key.getPublic(), keyName));
                keySent = true;
                if (listener != null) listener.waitingForUser();
            }
        }
        socket.setSoTimeout(0);
        connected = true;
        Thread reader = new Thread(this::readLoop, "tvmcp-adb-reader");
        reader.setDaemon(true);
        reader.start();
    }

    /** The device's CNXN banner, e.g. "device::ro.product.name=...;features=...". */
    public String banner() {
        return banner;
    }

    public int peerMaxPayload() {
        return peerMaxPayload;
    }

    public boolean isOpen() {
        return connected && !closed;
    }

    /** Runs once when the connection closes for any reason (set before or after it happens). */
    public void onClose(Runnable r) {
        onClose = r;
        if (closed) fireClose();
    }

    private synchronized void fireClose() {
        Runnable r = onClose;
        onClose = null;
        if (r != null) r.run();
    }

    public String closeReason() {
        return closeReason;
    }

    void send(int command, int arg0, int arg1, byte[] data) throws IOException {
        byte[] wire = new AdbMessage(command, arg0, arg1, data).encode();
        synchronized (out) {
            if (closed) throw new IOException("ADB connection closed");
            out.write(wire);
            out.flush();
        }
    }

    private void readLoop() {
        try {
            while (!closed) {
                AdbMessage m = AdbMessage.read(in, AdbMessage.MAX_PAYLOAD_LIMIT,
                        version < AdbMessage.VERSION_SKIP_CHECKSUM);
                Stream s = streams.get(m.arg1);
                switch (m.command) {
                    case AdbMessage.OKAY:
                        if (s != null) s.okay(m.arg0);
                        break;
                    case AdbMessage.WRTE:
                        if (s != null) {
                            s.data(m.data);
                            send(AdbMessage.OKAY, m.arg1, m.arg0, null);
                        } else {
                            send(AdbMessage.CLSE, 0, m.arg0, null);
                        }
                        break;
                    case AdbMessage.CLSE:
                        if (s != null && (s.remoteId == 0 || s.remoteId == m.arg0)) {
                            streams.remove(m.arg1);
                            s.closedByPeer();
                        }
                        break;
                    default:
                        break; // a stray AUTH or CNXN: nothing to do
                }
            }
        } catch (IOException e) {
            if (!closed) closeReason = e.getMessage();
        } finally {
            close();
        }
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
        }
        if (closeReason == null) closeReason = "closed";
        try {
            socket.close();
        } catch (IOException ignored) {
            // closing anyway
        }
        List<Stream> all = new ArrayList<>(streams.values());
        streams.clear();
        for (Stream s : all) s.connectionLost();
        fireClose();
    }

    /** Opens a stream to a device service ("shell:...", "exec:..."); waits for the device to accept it. */
    public Stream open(String service, long timeoutMs) throws IOException {
        if (!isOpen()) throw new AdbException("ADB connection is not open", false, false);
        int id = nextId.getAndIncrement();
        if (id <= 0) throw new AdbException("out of stream ids", false, false);
        Stream s = new Stream(id);
        streams.put(id, s);
        try {
            send(AdbMessage.OPEN, id, 0, AdbMessage.cstring(service));
            s.awaitOpen(System.nanoTime() + timeoutMs * 1_000_000L);
            return s;
        } catch (IOException e) {
            s.close();
            if (e instanceof AdbException) throw e;
            throw new AdbException(e.getMessage(), false, false);
        }
    }

    /** Runs a service to completion and returns everything it wrote (at most maxBytes). */
    public byte[] exec(String service, long timeoutMs, int maxBytes) throws IOException {
        long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
        Stream s = open(service, timeoutMs);
        try {
            return s.readAll(deadline, maxBytes);
        } finally {
            s.close();
        }
    }

    /** One ADB stream. Reads and writes may come from different threads. */
    public final class Stream implements Closeable {
        final int localId;
        volatile int remoteId;
        private final ArrayDeque<byte[]> chunks = new ArrayDeque<>();
        private byte[] current;
        private int pos;
        private boolean eof;
        private boolean lost;
        private boolean writable;
        private boolean closedLocally;

        Stream(int localId) {
            this.localId = localId;
        }

        synchronized void okay(int remote) {
            if (remoteId == 0) remoteId = remote;
            writable = true;
            notifyAll();
        }

        synchronized void data(byte[] d) {
            if (d.length > 0) chunks.add(d);
            notifyAll();
        }

        synchronized void closedByPeer() {
            eof = true;
            notifyAll();
        }

        synchronized void connectionLost() {
            eof = true;
            lost = true;
            notifyAll();
        }

        private long waitNanos(long deadline) throws AdbException {
            long left = deadline - System.nanoTime();
            if (left <= 0) throw new AdbException("ADB stream timed out", remoteId != 0, true);
            return left;
        }

        private void await(long deadline) throws IOException {
            long left = waitNanos(deadline);
            try {
                wait(Math.max(1, left / 1_000_000L));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AdbException("interrupted", remoteId != 0, false);
            }
        }

        synchronized void awaitOpen(long deadline) throws IOException {
            while (remoteId == 0) {
                if (lost) throw new AdbException("ADB connection lost: " + closeReason, false, false);
                if (eof) throw new AdbException("the device refused the ADB service", false, false);
                await(deadline);
            }
        }

        /** Reads until the device closes the stream. */
        public synchronized byte[] readAll(long deadline, int maxBytes) throws IOException {
            // Keep the chunks and copy once at the end: screenshots are 8 MB.
            List<byte[]> parts = new ArrayList<>();
            int size = 0;
            if (current != null) {
                byte[] rest = java.util.Arrays.copyOfRange(current, pos, current.length);
                parts.add(rest);
                size += rest.length;
                current = null;
                pos = 0;
            }
            while (true) {
                byte[] c;
                while ((c = chunks.poll()) != null) {
                    if (size + c.length > maxBytes) throw new AdbException("ADB output too large", true, false);
                    parts.add(c);
                    size += c.length;
                }
                if (eof) {
                    if (lost) throw new AdbException("ADB connection lost: " + closeReason, true, false);
                    byte[] out = new byte[size];
                    int off = 0;
                    for (byte[] p : parts) {
                        System.arraycopy(p, 0, out, off, p.length);
                        off += p.length;
                    }
                    return out;
                }
                await(deadline);
            }
        }

        /** Reads up to len bytes; -1 at end of stream. Blocks until data, the end, or the deadline. */
        public synchronized int read(byte[] b, int off, int len, long deadline) throws IOException {
            while (true) {
                if (current == null) current = chunks.poll();
                if (current != null) {
                    int n = Math.min(len, current.length - pos);
                    System.arraycopy(current, pos, b, off, n);
                    pos += n;
                    if (pos == current.length) {
                        current = null;
                        pos = 0;
                    }
                    return n;
                }
                if (eof) {
                    if (lost) throw new AdbException("ADB connection lost: " + closeReason, true, false);
                    return -1;
                }
                await(deadline);
            }
        }

        /** Writes data in chunks of the peer's max payload, waiting for the device's OKAY after each. */
        public void write(byte[] data, long deadline) throws IOException {
            int max = peerMaxPayload;
            for (int off = 0; off < data.length; off += max) {
                int n = Math.min(max, data.length - off);
                byte[] chunk = new byte[n];
                System.arraycopy(data, off, chunk, 0, n);
                synchronized (this) {
                    while (!writable) {
                        if (eof) throw new AdbException("ADB stream closed", true, false);
                        await(deadline);
                    }
                    writable = false;
                }
                send(AdbMessage.WRTE, localId, remoteId, chunk);
            }
        }

        public synchronized boolean isClosed() {
            return eof || closedLocally;
        }

        @Override
        public void close() {
            boolean tell;
            synchronized (this) {
                if (closedLocally) return;
                closedLocally = true;
                tell = !eof && remoteId != 0;
                eof = true;
                notifyAll();
            }
            streams.remove(localId);
            if (tell) {
                try {
                    send(AdbMessage.CLSE, localId, remoteId, null);
                } catch (IOException ignored) {
                    // the connection is gone; nothing left to close
                }
            }
        }
    }
}
