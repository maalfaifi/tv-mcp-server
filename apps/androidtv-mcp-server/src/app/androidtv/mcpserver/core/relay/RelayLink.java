package app.androidtv.mcpserver.core.relay;

import java.io.IOException;
import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.function.LongSupplier;

import app.androidtv.mcpserver.core.Json;
import app.androidtv.mcpserver.core.Log;

/**
 * The TV's link to the relay (decision A25, protocol/relay.md). Two separate jobs:
 * <ul>
 * <li><b>Pairing</b> ({@link #pair}): an action the owner takes on the server's screen, never state. One code
 * ({@link RelayPairing}), polled until approved, refused or expired; never stored, resumed or retried by itself.
 * Approval stores the credentials and turns remote control on.</li>
 * <li><b>Remote control</b> ({@link #enable}, {@link #disable}): turned on for a paired TV only. While on (a stored flag,
 * so it survives restarts), keeps one WebSocket to {@code <relay>/tv/connect} open, reconnecting with backoff 1, 2, 4 … 60
 * s (±25% jitter). Incoming JSON-RPC goes to the same {@link Dispatcher} as the LAN {@code /mcp}, so the safety
 * floor is the same. The relay owns the TV's name: the one it sends replaces the stored one. A 401 at connect, close
 * code 4401 or {@code {"type":"unpaired"}} deletes the credentials and
 * turns remote control off ("Not paired").</li>
 * </ul>
 *
 * <p>One background thread at a time does the work; a stopped thread may still be blocked in I/O, so every state
 * change checks that it is still the current one.
 */
public final class RelayLink {
    public static final int RELAY_VERSION = 1;

    /** One JSON-RPC message in, the JSON-RPC response out (null for notifications). */
    public interface Dispatcher {
        Map<String, Object> handle(Object rpc);
    }

    /** Timings and seams; the defaults are the contract's. */
    public static final class Options {
        public long pingMs = 30_000;
        public long pongTimeoutMs = 60_000;
        public long backoffMinMs = 1000;
        public long backoffMaxMs = 60_000;
        public int connectTimeoutMs = 15_000;
        public WebSocketClient.Dialer dialer;
        public RelayPairing.Sleeper sleeper = Thread::sleep;
        /** Monotonic, for the pairing code's expiry. */
        public LongSupplier clockMs = () -> System.nanoTime() / 1_000_000;
        public Random random = new Random();
    }

    private final String url;
    private final RelayStore store;
    private final RelayHttp http;
    private final Dispatcher dispatcher;
    private final Map<String, Object> device;
    private final Options o;
    private final Log log;

    private volatile RelayStatus status = RelayStatus.idle(null);
    private Thread thread;
    private RelaySession session;

    /**
     * {@code url}: the relay base URL ({@link RelayStore#checkUrl}); {@code device}: {@code model}, {@code contract}
     * and {@code server}, sent in {@code /tv/init} and the hello.
     */
    public RelayLink(String url, RelayStore store, RelayHttp http, Dispatcher dispatcher,
            Map<String, Object> device, Options options, Log log) {
        this.url = url;
        this.store = store;
        this.http = http;
        this.dispatcher = dispatcher;
        this.device = Collections.unmodifiableMap(new LinkedHashMap<>(device));
        this.o = options;
        this.log = log;
    }

    public RelayStatus status() {
        return status;
    }

    /** At service start: connects if paired and remote control was left on, else shows the idle state. */
    public synchronized void startIfEnabled() throws IOException {
        RelayStore.Credentials c = store.credentials();
        if (c != null && store.enabled()) start(this::connect);
        else status = RelayStatus.idle(c);
    }

    /**
     * "New code": shows one fresh code (replacing one on screen) and waits for its approval. Not for a paired TV:
     * unpair first.
     */
    public synchronized void pair() throws IOException {
        if (store.credentials() != null) throw new IllegalStateException("already paired");
        halt();
        status = RelayStatus.pairing(null);
        start(this::pairThenConnect);
    }

    /** "Turn on" for a paired TV: persists the flag and connects. */
    public synchronized void enable() throws IOException {
        if (store.credentials() == null) throw new IllegalStateException("not paired");
        store.setEnabled(true);
        start(this::connect);
    }

    /** "Turn off": persists the flag and disconnects, whatever the state; the credentials stay. */
    public synchronized void disable() throws IOException {
        store.setEnabled(false);
        stop();
    }

    /** Starts over from what is stored, when the status turned out not to match it. */
    public synchronized void resync() throws IOException {
        stop();
        startIfEnabled();
    }

    /** Disconnects without changing the flag (the service stops). */
    public synchronized void stop() {
        halt();
        try {
            status = RelayStatus.idle(store.credentials());
        } catch (IOException e) {
            status = RelayStatus.idle(null);
        }
    }

    /** Deletes the credentials here and tells the relay ({@code /tv/unpair}). Blocks on the network: not on the UI thread. */
    public void unpair() throws IOException {
        RelayStore.Credentials c;
        synchronized (this) {
            c = store.credentials();
            halt();
            store.setEnabled(false);
            store.deleteCredentials();
            status = RelayStatus.notPaired(null);
        }
        if (c == null) return;
        try {
            RelayHttp.Response r = http.post("/tv/unpair", Json.obj(), c.bearer());
            log.info("relay: unpaired (HTTP " + r.status + ")");
        } catch (IOException e) {
            log.info("relay: unpaired here; the relay was not reached (" + e.getClass().getSimpleName() + ")");
        }
    }

    /** The link's one job at a time; it stops when interrupted ({@link #halt}) or replaced. */
    private interface Job {
        void run() throws InterruptedException, IOException;
    }

    private synchronized void start(Job job) {
        if (thread != null) return;
        Thread t = new Thread(() -> {
            try {
                job.run();
            } catch (InterruptedException e) {
                // Stopped.
            } catch (IOException e) {
                log.warn("relay: storage failed", e);
                finish(RelayStatus.offline(null, "cannot read the relay settings"));
            }
        }, "tvmcp-relay");
        t.setDaemon(true);
        thread = t;
        t.start();
    }

    private void halt() {
        Thread t = thread;
        thread = null;
        if (t != null) t.interrupt();
        if (session != null) session.stop();
        session = null;
    }

    /** One code; approved: stores the credentials, turns remote control on and connects. */
    private void pairThenConnect() throws InterruptedException, IOException {
        RelayStore.Credentials c;
        try {
            c = new RelayPairing(http, device, code -> publish(RelayStatus.pairing(code)), o.sleeper, o.clockMs, log)
                    .run();
        } catch (RelayPairing.Ended e) {
            finish(RelayStatus.notPaired(e.why.text));
            return;
        }
        synchronized (this) {
            if (!current()) return;
            store.saveCredentials(c);
            store.setEnabled(true);
        }
        log.info("relay: paired");
        connect();
    }

    /** Keeps the paired TV connected until stopped or unpaired. */
    private void connect() throws InterruptedException, IOException {
        long backoff = o.backoffMinMs;
        while (current()) {
            RelayStore.Credentials c = store.credentials();
            if (c == null) return;
            if (!publish(RelayStatus.connecting(c))) return;
            String reason;
            WebSocketClient ws = null;
            try {
                ws = WebSocketClient.connect(URI.create(url.replaceFirst("^http", "ws") + "/tv/connect"),
                        Collections.singletonMap("Authorization", "Bearer " + c.bearer()), o.dialer,
                        o.connectTimeoutMs, (int) (o.pingMs + o.pongTimeoutMs));
                reason = null;
            } catch (WebSocketClient.UpgradeRefused e) {
                if (e.status == 401) {
                    unpaired();
                    return;
                }
                reason = "HTTP " + e.status;
            } catch (IOException | IllegalArgumentException e) {
                reason = "cannot reach the relay (" + e.getClass().getSimpleName() + ")";
            }
            if (ws != null) {
                RelaySession s = new RelaySession(ws, dispatcher, this::renamed, o.pingMs, o.pongTimeoutMs, log);
                if (!attach(s, c)) {
                    ws.close(1001, "");
                    return;
                }
                backoff = o.backoffMinMs;
                RelaySession.End end = s.run(hello());
                detach(s);
                if (end.unpaired) {
                    unpaired();
                    return;
                }
                reason = end.reason;
                c = c.named(status.name == null ? c.name : status.name); // may have been renamed meanwhile
            }
            if (!publish(RelayStatus.offline(c, reason))) return;
            o.sleeper.sleep((long) (backoff * (0.75 + 0.5 * o.random.nextDouble())));
            backoff = Math.min(backoff * 2, o.backoffMaxMs);
        }
    }

    /** Ends this thread's job with a last status (if it is still the link's). */
    private synchronized void finish(RelayStatus s) {
        if (!publish(s)) return;
        thread = null;
    }

    private synchronized void unpaired() throws IOException {
        if (!current()) return;
        thread = null;
        session = null;
        store.deleteCredentials();
        store.setEnabled(false);
        status = RelayStatus.notPaired("unpaired on the relay");
        log.info("relay: " + status.text());
    }

    private synchronized boolean attach(RelaySession s, RelayStore.Credentials c) {
        if (!current()) return false;
        session = s;
        return publish(RelayStatus.connected(c));
    }

    /** The relay sent the TV's name: shows it, and stores it if it is new. The rest of the pairing stays as it is. */
    private synchronized void renamed(String name) {
        if (!current()) return;
        try {
            RelayStore.Credentials old = store.credentials();
            if (old == null) return;
            RelayStore.Credentials c = old.named(name);
            publish(RelayStatus.connected(c));
            if (!c.name.equals(old.name)) store.saveCredentials(c);
        } catch (IOException e) {
            log.warn("relay: cannot store the TV's new name", e); // the relay sends it again at the next connection
        }
    }

    private synchronized void detach(RelaySession s) {
        if (session == s) session = null;
    }

    private Map<String, Object> hello() {
        Map<String, Object> h = Json.obj("type", "hello", "relay_version", RELAY_VERSION);
        h.putAll(device);
        return h;
    }

    private synchronized boolean current() {
        return thread == Thread.currentThread();
    }

    /** Sets the status if this thread is still the link's; logs state changes (never the pairing code). */
    private synchronized boolean publish(RelayStatus s) {
        if (!current()) return false;
        RelayStatus before = status;
        status = s;
        if (before.state != s.state || s.state == RelayStatus.State.OFFLINE) log.info("relay: " + s.text());
        return true;
    }
}
