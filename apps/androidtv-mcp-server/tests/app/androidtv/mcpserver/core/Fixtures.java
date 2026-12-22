package app.androidtv.mcpserver.core;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/** A tiny fake contract: tv_echo (implemented), tv_boom (throws), tv_later (listed, not implemented). */
public final class Fixtures {
    static final String TOKEN = "test-token-0123456789abcdefghijklmnopqrstuv";
    static final String GUIDE = "# Guide\nRefs: [1]. Arabic: مرحبا";

    private Fixtures() {}

    static Bundle bundle() throws Exception {
        String json = "{\"contract_version\":\"0.3.1\",\"instructions\":" + Json.write(GUIDE) + ",\"tools\":["
                + "{\"name\":\"tv_echo\",\"inputSchema\":{\"type\":\"object\"}},"
                + "{\"name\":\"tv_boom\",\"inputSchema\":{\"type\":\"object\"}},"
                + "{\"name\":\"tv_later\",\"inputSchema\":{\"type\":\"object\"}}]}";
        return Bundle.parse(json.getBytes(StandardCharsets.UTF_8));
    }

    static McpServer server() throws Exception {
        return server(new ActivityGlow(new FakeTv()));
    }

    static McpServer server(ActivityGlow glow) throws Exception {
        Bundle b = bundle();
        ToolRegistry registry = new ToolRegistry(b.tools)
                .implement("tv_echo", args -> ToolResult.ok("echo", Json.obj("args", args)))
                .implement("tv_boom", args -> {
                    throw new IllegalStateException("secret detail that must not leak");
                });
        return new McpServer(b, "9.9.9", registry, glow, Log.NONE);
    }

    static McpHttpHandler handler() throws Exception {
        return new McpHttpHandler(server(), new BearerAuth(() -> TOKEN));
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }
}
