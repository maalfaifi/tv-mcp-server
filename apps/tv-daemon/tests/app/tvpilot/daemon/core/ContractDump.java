package app.tvpilot.daemon.core;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes the daemon's real HTTP response bodies (initialize, tools/list, a tools/call of every tool) into a
 * directory, so tests/test_daemon_contract.py can check them against protocol/ with the contract's own
 * validator. Usage: ContractDump <out-dir> (with -Dtvpilot.bundle).
 */
public final class ContractDump {
    public static void main(String[] args) throws Exception {
        File out = new File(args[0]);
        if (!out.isDirectory() && !out.mkdirs()) throw new IllegalStateException("cannot create " + out);
        Bundle bundle = RealContract.bundle();
        McpHttpHandler handler = new McpHttpHandler(RealContract.server(), new BearerAuth(() -> Fixtures.TOKEN));

        dump(handler, out, "initialize", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":"
                + "{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},\"clientInfo\":{\"name\":\"dump\",\"version\":\"1\"}}}");
        dump(handler, out, "tools_list", "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}");
        for (Map<String, Object> tool : bundle.tools) {
            String name = (String) tool.get("name");
            dump(handler, out, "call." + name, "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":"
                    + "{\"name\":\"" + name + "\",\"arguments\":{}}}");
        }
        dump(handler, out, "call.tv_guide.bad-args", "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"tv_guide\",\"arguments\":{\"x\":1}}}");
        System.out.println("ContractDump: wrote " + out.list().length + " responses to " + out);
    }

    private static void dump(McpHttpHandler handler, File dir, String name, String body) throws Exception {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        headers.put("authorization", new ArrayList<>(Arrays.asList("Bearer " + Fixtures.TOKEN)));
        headers.put("mcp-protocol-version", new ArrayList<>(Arrays.asList("2025-06-18")));
        HttpResponse r = handler.handle(new HttpRequest("POST", "/mcp", "HTTP/1.1", headers,
                body.getBytes(StandardCharsets.UTF_8)));
        if (r.status != 200) throw new IllegalStateException(name + ": HTTP " + r.status);
        Files.write(new File(dir, name + ".json").toPath(), r.body);
    }
}
