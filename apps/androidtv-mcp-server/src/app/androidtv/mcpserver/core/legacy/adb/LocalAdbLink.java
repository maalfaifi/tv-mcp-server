package app.androidtv.mcpserver.core.legacy.adb;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.security.GeneralSecurityException;
import java.security.KeyPair;

import app.androidtv.mcpserver.core.legacy.LocalAdb;
import app.androidtv.mcpserver.core.Log;

/**
 * The server's one connection to the TV's own adbd (127.0.0.1:5555), made lazily and reused by every tool.
 *
 * <p>Auth: the first time, adbd rejects our signature, we send our public key and the TV shows "Allow USB
 * debugging?". The connection then waits ({@code waiting-for-user}) for as long as adbd keeps it open; it is
 * never retried while waiting, because every new AUTH attempt can show the prompt again. After a refusal or a
 * dropped prompt, a new attempt is allowed only after {@link #PROMPT_BACKOFF_MS}. Reconnects always use the
 * same stored key, so once the user ticked "Always allow" no prompt appears again.
 */
public final class LocalAdbLink implements LocalAdb {
    public static final String HOST = "127.0.0.1";
    public static final int PORT = 5555;
    static final int CONNECT_TIMEOUT_MS = 2000;
    static final int HANDSHAKE_READ_TIMEOUT_MS = 5000;
    /** Wait for a (re)connect inside run() when the key is already authorized. */
    static final long RUN_CONNECT_WAIT_MS = 4000;
    static final long RETRY_BACKOFF_MS = 5000;
    static final long PROMPT_BACKOFF_MS = 60_000;
    /**
     * While the prompt is up, how often a silent probe (signature only, never the public key) checks whether
     * the user allowed the key. Needed on the MiTV: after "Allow", adbd logged "adb client authorized" but never
     * sent CNXN on the connection that was waiting.
     */
    static final long PROBE_INTERVAL_MS = 5000;

    /** Clock seam for tests. */
    public interface Clock {
        long nowMs();
    }

    private final String host;
    private final int port;
    private final AdbKeyStore keys;
    private final String keyName;
    private final Log log;
    private final Clock clock;

    private String state = UNAVAILABLE;
    private String reason = "not connected yet";
    private AdbConnection connection;
    private Thread connecting;
    private long nextAttemptAtMs;
    /** The key was accepted at least once by this adbd (a reconnect should not need the user). */
    private boolean everConnected;
    private Thread probing;
    private long nextProbeAtMs;

    public LocalAdbLink(String host, int port, AdbKeyStore keys, String keyName, Log log, Clock clock) {
        this.host = host;
        this.port = port;
        this.keys = keys;
        this.keyName = keyName;
        this.log = log;
        this.clock = clock;
    }

    public LocalAdbLink(AdbKeyStore keys, String keyName, Log log) {
        // Monotonic: back-offs and probe intervals must not jump when the TV sets its clock (NTP after boot).
        this(HOST, PORT, keys, keyName, log, () -> System.nanoTime() / 1_000_000);
    }

    @Override
    public synchronized Status status() {
        if (CONNECTED.equals(state) && (connection == null || !connection.isOpen())) dropped("connection closed");
        return new Status(state, reason);
    }

    @Override
    public synchronized void connectInBackground() {
        status();
        if (WAITING_FOR_USER.equals(state)) {
            probeInBackground();
            return;
        }
        if (CONNECTED.equals(state) || connecting != null) return;
        if (clock.nowMs() < nextAttemptAtMs) return;
        final boolean quiet = everConnected;
        state = CONNECTING;
        reason = quiet ? "reconnecting" : "connecting to " + host + ":" + port;
        connecting = new Thread(this::connectOnce, "tvmcp-adb-connect");
        connecting.setDaemon(true);
        connecting.start();
    }

    @Override
    public synchronized void retryNow() {
        if (!WAITING_FOR_USER.equals(state)) nextAttemptAtMs = 0;
        connectInBackground();
    }

    /** The fingerprint "Allow USB debugging?" shows for the server's key ({@link AdbKeys#fingerprint}); makes the key if none. */
    public String fingerprint() throws IOException {
        try {
            return AdbKeys.fingerprint((java.security.interfaces.RSAPublicKey) keys.load().getPublic());
        } catch (GeneralSecurityException e) {
            throw new IOException("the server's ADB key could not be read");
        }
    }

    private void connectOnce() {
        AdbConnection c = null;
        boolean[] asked = {false};
        try {
            KeyPair key = keys.load();
            c = AdbConnection.open(host, port, CONNECT_TIMEOUT_MS);
            synchronized (this) {
                connection = c; // so close() can abort a handshake that waits for the user
            }
            c.handshake(key, keyName, HANDSHAKE_READ_TIMEOUT_MS, () -> {
                asked[0] = true;
                synchronized (LocalAdbLink.this) {
                    state = WAITING_FOR_USER;
                    reason = "the TV shows \"Allow USB debugging?\" for the MCP server's key";
                    notifyAll();
                }
                log.info("local adb: waiting for the user to allow the server's key on the TV");
            });
            final AdbConnection live = c;
            synchronized (this) {
                connecting = null;
                if (CONNECTED.equals(state) && connection != null && connection != live) {
                    live.close(); // a probe connected first
                    return;
                }
                connection = live;
                state = CONNECTED;
                reason = "connected to " + host + ":" + port;
                everConnected = true;
                nextAttemptAtMs = 0;
                notifyAll();
            }
            log.info("local adb: connected");
            live.onClose(() -> {
                synchronized (LocalAdbLink.this) {
                    if (connection == live) dropped("connection closed: " + live.closeReason());
                }
            });
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            if (c != null) c.close();
            synchronized (this) {
                connecting = null;
                if (CONNECTED.equals(state) && connection != c) return; // a probe took over
                connection = null;
                if (asked[0]) {
                    state = UNAUTHORIZED;
                    reason = "the TV closed the connection without allowing the key (the prompt was denied, "
                            + "dismissed or timed out)";
                    nextAttemptAtMs = clock.nowMs() + PROMPT_BACKOFF_MS;
                } else {
                    state = UNAVAILABLE;
                    reason = describe(e);
                    nextAttemptAtMs = clock.nowMs() + RETRY_BACKOFF_MS;
                }
                notifyAll();
            }
            log.info("local adb: " + state + " (" + e.getClass().getSimpleName() + ")");
        }
    }

    /** Starts a silent probe if none runs and the interval passed. Caller holds the monitor. */
    private void probeInBackground() {
        if (probing != null || clock.nowMs() < nextProbeAtMs) return;
        nextProbeAtMs = clock.nowMs() + PROBE_INTERVAL_MS;
        probing = new Thread(this::probeOnce, "tvmcp-adb-probe");
        probing.setDaemon(true);
        probing.start();
    }

    private void probeOnce() {
        AdbConnection c = null;
        try {
            KeyPair key = keys.load();
            c = AdbConnection.open(host, port, CONNECT_TIMEOUT_MS);
            c.handshake(key, keyName, HANDSHAKE_READ_TIMEOUT_MS, null, false);
            final AdbConnection live = c;
            AdbConnection waiting;
            synchronized (this) {
                probing = null;
                if (!WAITING_FOR_USER.equals(state)) { // the waiting connection got there first
                    live.close();
                    return;
                }
                waiting = connection;
                connection = live;
                state = CONNECTED;
                reason = "connected to " + host + ":" + port;
                everConnected = true;
                nextAttemptAtMs = 0;
                notifyAll();
            }
            log.info("local adb: connected (the key was allowed)");
            live.onClose(() -> {
                synchronized (LocalAdbLink.this) {
                    if (connection == live) dropped("connection closed: " + live.closeReason());
                }
            });
            if (waiting != null) waiting.close(); // its handshake thread ends; see connectOnce
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            if (c != null) c.close();
            synchronized (this) {
                probing = null;
            }
        }
    }

    private void dropped(String why) {
        connection = null;
        state = UNAVAILABLE;
        reason = why;
        nextAttemptAtMs = 0; // reconnect at once: the key is already authorized
        notifyAll();
    }

    static String describe(Exception e) {
        if (e instanceof ConnectException) {
            return "nothing listens on the TV's ADB port (network debugging is off)";
        }
        if (e instanceof SocketTimeoutException) return "the TV's ADB did not answer in time";
        if (e instanceof GeneralSecurityException) return "the server's ADB key could not be used";
        return "connection failed (" + e.getClass().getSimpleName() + ")";
    }

    /** Waits up to timeoutMs for a connected link, starting a connect if allowed. Null if not connected. */
    private synchronized AdbConnection connected(long timeoutMs) throws IOException {
        long deadline = clock.nowMs() + timeoutMs;
        connectInBackground();
        while (true) {
            status();
            if (CONNECTED.equals(state)) return connection;
            // Never block on the user: report waiting-for-user (and unauthorized) at once.
            if (!CONNECTING.equals(state)) return null;
            long left = deadline - clock.nowMs();
            if (left <= 0) return null;
            try {
                wait(left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            }
        }
    }

    @Override
    public byte[] run(String service, long timeoutMs, int maxBytes) throws IOException {
        AdbConnection c = connected(RUN_CONNECT_WAIT_MS);
        if (c == null) throw new NotConnected(status());
        return c.exec(service, timeoutMs, maxBytes);
    }

    /** Opens a long-lived stream (e.g. a helper process reading commands on stdin). */
    public AdbConnection.Stream openStream(String service, long timeoutMs) throws IOException {
        AdbConnection c = connected(RUN_CONNECT_WAIT_MS);
        if (c == null) throw new NotConnected(status());
        return c.open(service, timeoutMs);
    }

    @Override
    public Pipe open(String service, long timeoutMs) throws IOException {
        final AdbConnection.Stream s = openStream(service, timeoutMs);
        return new Pipe() {
            @Override
            public void write(byte[] data, long ms) throws IOException {
                s.write(data, System.nanoTime() + ms * 1_000_000L);
            }

            @Override
            public int read(byte[] b, int off, int len, long ms) throws IOException {
                return s.read(b, off, len, System.nanoTime() + ms * 1_000_000L);
            }

            @Override
            public boolean isClosed() {
                return s.isClosed();
            }

            @Override
            public void close() {
                s.close();
            }
        };
    }

    /** Closes the link (also aborts a handshake waiting for the user). */
    public void close() {
        AdbConnection c;
        synchronized (this) {
            c = connection;
        }
        if (c != null) c.close();
    }
}
