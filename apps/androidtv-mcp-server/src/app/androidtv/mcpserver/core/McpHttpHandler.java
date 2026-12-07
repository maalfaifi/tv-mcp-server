package app.androidtv.mcpserver.core;

/**
 * Maps HTTP to MCP per protocol/README.md sections 3 and 5. Checks run in this order:
 * <ol>
 *   <li>{@code /.well-known/*} and any path other than the endpoint: 404 (no OAuth; nothing else served).</li>
 *   <li>An {@code Origin} header: 403 (DNS-rebinding guard; no browser talks to the server).</li>
 *   <li>Missing or wrong bearer token: 401 with {@code WWW-Authenticate}, empty body.</li>
 *   <li>Any method but POST: 405 (no server-to-client stream, no sessions to DELETE in v0.1).</li>
 *   <li>Unsupported {@code MCP-Protocol-Version}: 400.</li>
 *   <li>The JSON-RPC message: 200 with a JSON body, 202 for notifications, 400 for unparseable bodies.</li>
 * </ol>
 */
public final class McpHttpHandler implements HttpServer.Handler {
    public static final String PATH = "/mcp";

    private final McpServer mcp;
    private final BearerAuth auth;

    public McpHttpHandler(McpServer mcp, BearerAuth auth) {
        this.mcp = mcp;
        this.auth = auth;
    }

    @Override
    public HttpResponse handle(HttpRequest request) {
        String path = request.path();
        if (!PATH.equals(path)) return HttpResponse.text(404, "Not found. The MCP endpoint is " + PATH);
        if (!request.headerValues("origin").isEmpty()) {
            return HttpResponse.text(403, "Requests with an Origin header are refused");
        }
        if (!auth.accepts(request.headerValues("authorization"))) {
            return HttpResponse.empty(401).header("WWW-Authenticate", "Bearer realm=\"tvmcp\"");
        }
        if (!"POST".equals(request.method)) {
            return HttpResponse.text(405, "Only POST is supported").header("Allow", "POST");
        }
        String version = request.header("mcp-protocol-version");
        if (version != null && !McpServer.PROTOCOL_VERSIONS.contains(version)) {
            return HttpResponse.json(400, McpServer.error(null, McpServer.INVALID_REQUEST,
                    "Unsupported MCP-Protocol-Version; supported: " + McpServer.PROTOCOL_VERSIONS));
        }
        McpServer.Reply reply = mcp.handle(request.body);
        if (reply.body == null) return HttpResponse.empty(reply.httpStatus);
        return HttpResponse.json(reply.httpStatus, reply.body);
    }
}
