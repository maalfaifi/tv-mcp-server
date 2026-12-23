package app.androidtv.mcpserver.core;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * JSON-RPC 2.0 / MCP dispatch for one stateless message (protocol/README.md section 3). Transport-agnostic:
 * {@link McpHttpHandler} maps a {@link Reply} to HTTP.
 */
public final class McpServer {
    public static final String LATEST = "2025-06-18";
    public static final String FALLBACK = "2025-03-26";
    public static final List<String> PROTOCOL_VERSIONS = Collections.unmodifiableList(Arrays.asList(LATEST, FALLBACK));

    /** The {@code _meta} key of a tools/call that wants a success's structuredContent too. */
    static final String STRUCTURED = "tvmcp/structured";

    public static final int PARSE_ERROR = -32700;
    public static final int INVALID_REQUEST = -32600;
    public static final int METHOD_NOT_FOUND = -32601;
    public static final int INVALID_PARAMS = -32602;

    /** What to send back: HTTP status and JSON body (null body = 202 with nothing). */
    public static final class Reply {
        public final int httpStatus;
        public final Map<String, Object> body;

        Reply(int httpStatus, Map<String, Object> body) {
            this.httpStatus = httpStatus;
            this.body = body;
        }
    }

    private final Bundle bundle;
    private final String serverVersion;
    private final ToolRegistry tools;
    private final ActivityGlow glow;
    private final Log log;
    /**
     * In-flight tools/call requests by JSON-RPC id (as JSON text, so 1 and "1" differ), for
     * notifications/cancelled. There are no sessions, so ids are not scoped per client.
     */
    private final ConcurrentHashMap<String, Cancellation.Token> inFlight = new ConcurrentHashMap<>();

    public McpServer(Bundle bundle, String serverVersion, ToolRegistry tools, ActivityGlow glow, Log log) {
        this.bundle = bundle;
        this.serverVersion = serverVersion;
        this.tools = tools;
        this.glow = glow;
        this.log = log;
    }

    public void close() {
        glow.close();
    }

    /** Handles raw body bytes: parse errors and batches become HTTP 400 with a JSON-RPC error (id null). */
    public Reply handle(byte[] body) {
        Object message;
        try {
            message = Json.parse(body);
        } catch (Json.JsonException e) {
            return new Reply(400, error(null, PARSE_ERROR, "Parse error: " + e.getMessage()));
        }
        return handle(message);
    }

    @SuppressWarnings("unchecked")
    public Reply handle(Object message) {
        if (message instanceof List) {
            return new Reply(400, error(null, INVALID_REQUEST, "Batches are not supported; send one message per request"));
        }
        if (!(message instanceof Map)) {
            return new Reply(400, error(null, INVALID_REQUEST, "Invalid Request: expected a JSON-RPC object"));
        }
        Map<String, Object> m = (Map<String, Object>) message;
        boolean hasId = m.containsKey("id");
        Object id = m.get("id");
        Object method = m.get("method");

        if (method == null) {
            // A JSON-RPC response from the client (we never send requests, so it is ignorable).
            if (hasId && (m.containsKey("result") || m.containsKey("error"))) return new Reply(202, null);
            return new Reply(400, error(null, INVALID_REQUEST, "Invalid Request: missing method"));
        }
        if (!hasId) {
            // Notifications: initialized, cancelled, anything else (ignored).
            if ("notifications/cancelled".equals(method)) cancel(m.get("params"));
            return new Reply(202, null);
        }
        if (!(id instanceof String || id instanceof Number)) {
            return new Reply(400, error(null, INVALID_REQUEST, "Invalid Request: id must be a string or number"));
        }
        if (!"2.0".equals(m.get("jsonrpc")) || !(method instanceof String)) {
            return new Reply(200, error(id, INVALID_REQUEST, "Invalid Request: jsonrpc must be \"2.0\" and method a string"));
        }
        Object params = m.get("params");
        if (params != null && !(params instanceof Map)) {
            return new Reply(200, error(id, INVALID_PARAMS, "Invalid params: params must be an object"));
        }
        Map<String, Object> p = params == null ? Json.obj() : (Map<String, Object>) params;
        switch ((String) method) {
            case "initialize": return new Reply(200, initialize(id, p));
            case "ping": return new Reply(200, result(id, Json.obj()));
            case "tools/list": return new Reply(200, toolsList(id, p));
            case "tools/call": return new Reply(200, toolsCall(id, p));
            default: return new Reply(200, error(id, METHOD_NOT_FOUND, "Method not found: " + clip((String) method)));
        }
    }

    private Map<String, Object> initialize(Object id, Map<String, Object> p) {
        Object requested = p.get("protocolVersion");
        if (!(requested instanceof String)) {
            return error(id, INVALID_PARAMS, "Invalid params: protocolVersion (string) is required");
        }
        String version = PROTOCOL_VERSIONS.contains(requested) ? (String) requested : LATEST;
        log.info("initialize: client asked " + clip((String) requested) + ", answering " + version);
        return result(id, Json.obj(
                "protocolVersion", version,
                "capabilities", Json.obj("tools", Json.obj("listChanged", false)),
                "serverInfo", Json.obj("name", "androidtv-mcp-server", "title", "Android TV MCP server", "version", serverVersion),
                "instructions", bundle.instructions,
                "_meta", Json.obj("tvmcp/contract_version", bundle.contractVersion)));
    }

    private Map<String, Object> toolsList(Object id, Map<String, Object> p) {
        if (p.get("cursor") != null) {
            return error(id, INVALID_PARAMS, "Invalid params: this server returns every tool in one page; no cursor is valid");
        }
        return result(id, Json.obj("tools", tools.definitions()));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toolsCall(Object id, Map<String, Object> p) {
        Object name = p.get("name");
        if (!(name instanceof String)) return error(id, INVALID_PARAMS, "Invalid params: name (string) is required");
        if (!tools.isListed((String) name)) {
            return error(id, INVALID_PARAMS, "Unknown tool: " + clip((String) name));
        }
        Object args = p.get("arguments");
        ToolResult r;
        if (args != null && !(args instanceof Map)) {
            r = ToolResult.error(ErrorCode.BAD_ARGS, "arguments must be a JSON object.");
        } else {
            Map<String, Object> a = args == null ? Json.obj() : (Map<String, Object>) args;
            String key = Json.write(id);
            Cancellation.Token token = new Cancellation.Token();
            inFlight.put(key, token);
            Cancellation.bind(token);
            glow.callStarted();
            try {
                r = tools.get((String) name).call(a);
            } catch (ToolFailure f) {
                r = f.result;
            } catch (Exception | LinkageError e) {
                log.warn("tool " + name + " failed", e);
                r = ToolResult.error(ErrorCode.INTERNAL, "The server failed internally (" + e.getClass().getSimpleName()
                        + "). Call tv_snapshot or tv_info to see the current state before trying again.");
            } finally {
                glow.callEnded();
                Cancellation.unbind();
                inFlight.remove(key, token);
            }
        }
        log.info("tools/call " + name + (r.isError ? " -> error" : " -> ok"));
        return result(id, r.toJson(wantsData(p)));
    }

    /** True when a program asked for a success's structuredContent (protocol/README.md section 7.2). */
    private static boolean wantsData(Map<String, Object> params) {
        Object meta = params.get("_meta");
        return meta instanceof Map && Boolean.TRUE.equals(((Map<?, ?>) meta).get(STRUCTURED));
    }

    /** notifications/cancelled: flags the named in-flight tools/call; unknown or finished ids are ignored. */
    @SuppressWarnings("unchecked")
    private void cancel(Object params) {
        if (!(params instanceof Map)) return;
        Object requestId = ((Map<String, Object>) params).get("requestId");
        if (!(requestId instanceof String || requestId instanceof Number)) return;
        Cancellation.Token token = inFlight.get(Json.write(requestId));
        if (token == null) return;
        token.cancel();
        log.info("cancel requested for tools/call " + clip(Json.write(requestId)));
    }

    // ------------------------------------------------------------------------------------- envelopes

    static Map<String, Object> result(Object id, Map<String, Object> result) {
        return Json.obj("jsonrpc", "2.0", "id", id, "result", result);
    }

    static Map<String, Object> error(Object id, int code, String message) {
        return Json.obj("jsonrpc", "2.0", "id", id, "error", Json.obj("code", code, "message", message));
    }

    private static String clip(String s) {
        return s.length() <= 100 ? s : s.substring(0, 100) + "...";
    }
}
