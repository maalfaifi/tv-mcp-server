package app.androidtv.mcpserver.core.relay;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import app.androidtv.mcpserver.core.Json;
import app.androidtv.mcpserver.core.Log;

/**
 * One open WebSocket to the relay (protocol/relay.md section 2): sends hello, runs each {@code rpc} on a small
 * worker pool and answers {@code rpc_result} in any order, sends {@code ping} every {@code pingMs} and gives up
 * when a ping stays unanswered for {@code pongTimeoutMs}. Hands the TV's name, when the relay sends it, to
 * {@code onName} on the thread of {@link #run}.
 */
final class RelaySession {
    static final int WORKERS = 4;
    static final int QUEUE = 32;
    static final int SERVER_ERROR = -32603;
    private static final int MAX_ID = 200;

    /** How the session ended. */
    static final class End {
        final boolean unpaired;
        final String reason;

        End(boolean unpaired, String reason) {
            this.unpaired = unpaired;
            this.reason = reason;
        }
    }

    private final WebSocketClient ws;
    private final RelayLink.Dispatcher dispatcher;
    private final Consumer<String> onName;
    private final long pingMs;
    private final long pongTimeoutMs;
    private final Log log;
    private final ThreadPoolExecutor workers;
    private final ScheduledExecutorService keepalive;
    /** Monotonic ms when the oldest unanswered ping was sent; 0 when none is pending. */
    private final AtomicLong pingPendingSince = new AtomicLong();
    private volatile String failure;

    RelaySession(WebSocketClient ws, RelayLink.Dispatcher dispatcher, Consumer<String> onName, long pingMs,
            long pongTimeoutMs, Log log) {
        this.ws = ws;
        this.dispatcher = dispatcher;
        this.onName = onName;
        this.pingMs = pingMs;
        this.pongTimeoutMs = pongTimeoutMs;
        this.log = log;
        this.workers = new ThreadPoolExecutor(WORKERS, WORKERS, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(QUEUE),
                r -> daemon(r, "tvmcp-relay-rpc"));
        this.workers.allowCoreThreadTimeOut(true);
        this.keepalive = Executors.newSingleThreadScheduledExecutor(r -> daemon(r, "tvmcp-relay-ping"));
    }

    /** Runs on the caller's thread until the connection ends. */
    End run(Map<String, Object> hello) {
        try {
            ws.sendText(Json.write(hello));
            keepalive.scheduleAtFixedRate(this::keepalive, pingMs, pingMs, TimeUnit.MILLISECONDS);
            while (true) {
                String text = ws.receive();
                if ("pong".equals(text)) {
                    pingPendingSince.set(0);
                } else if (onMessage(text)) {
                    return new End(true, "unpaired on the relay");
                }
            }
        } catch (WebSocketClient.Closed e) {
            return new End(e.code == 4401, failure != null ? failure : "closed by the relay (" + e.code + ")");
        } catch (IOException e) {
            return new End(false, failure != null ? failure : "connection lost (" + e.getClass().getSimpleName() + ")");
        } finally {
            keepalive.shutdownNow();
            workers.shutdown(); // running calls finish; their answers go nowhere
            ws.close(1001, "");
        }
    }

    /** Ends {@link #run} from any thread, the UI thread too: closing writes to the network, so it gets its own. */
    void stop() {
        failure = "stopped";
        daemon(() -> ws.close(1001, ""), "tvmcp-relay-stop").start();
    }

    /** Handles one JSON frame; true for {@code {"type":"unpaired"}}. */
    @SuppressWarnings("unchecked")
    private boolean onMessage(String text) {
        Object o;
        try {
            o = Json.parse(text);
        } catch (Json.JsonException e) {
            log.info("relay: ignored a frame that is not JSON");
            return false;
        }
        if (!(o instanceof Map)) return false;
        Map<String, Object> m = (Map<String, Object>) o;
        Object type = m.get("type");
        if ("unpaired".equals(type)) return true;
        if ("name".equals(type)) {
            Object name = m.get("name");
            if (name instanceof String && !((String) name).trim().isEmpty()) onName.accept((String) name);
            return false;
        }
        Object id = m.get("id");
        if (!"rpc".equals(type) || !(id instanceof String) || ((String) id).length() > MAX_ID) {
            log.info("relay: ignored a frame of type " + (type instanceof String ? clip((String) type) : "?"));
            return false;
        }
        Object rpc = m.get("rpc");
        try {
            workers.execute(() -> answer((String) id, dispatch(rpc)));
        } catch (RejectedExecutionException e) {
            answer((String) id, error(rpc, "The TV is busy with other calls; try again"));
        }
        return false;
    }

    private Map<String, Object> dispatch(Object rpc) {
        try {
            return dispatcher.handle(rpc);
        } catch (RuntimeException e) {
            log.warn("relay: dispatch failed", e);
            return error(rpc, "The server failed internally (" + e.getClass().getSimpleName() + ")");
        }
    }

    private void answer(String id, Map<String, Object> reply) {
        try {
            ws.sendText(Json.write(Json.obj("type", "rpc_result", "id", id, "rpc", reply)));
        } catch (IOException e) {
            // The connection is gone; the relay times the request out.
        }
    }

    /** A JSON-RPC error for requests (null for notifications, which get {@code "rpc": null}). */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> error(Object rpc, String message) {
        if (!(rpc instanceof Map) || !((Map<String, Object>) rpc).containsKey("id")) return null;
        return Json.obj("jsonrpc", "2.0", "id", ((Map<String, Object>) rpc).get("id"),
                "error", Json.obj("code", SERVER_ERROR, "message", message));
    }

    private void keepalive() {
        long now = System.nanoTime() / 1_000_000;
        long since = pingPendingSince.get();
        if (since != 0 && now - since >= pongTimeoutMs) {
            failure = "no pong from the relay";
            ws.close(1001, "");
            return;
        }
        try {
            ws.sendText("ping");
            pingPendingSince.compareAndSet(0, now);
        } catch (IOException e) {
            ws.close(1001, "");
        }
    }

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    private static String clip(String s) {
        return s.length() <= 40 ? s : s.substring(0, 40);
    }
}
