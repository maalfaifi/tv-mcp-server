package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

public class McpServerTest {
    private final McpServer server;

    public McpServerTest() throws Exception {
        server = Fixtures.server();
    }

    private McpServer.Reply send(String json) {
        return server.handle(json.getBytes(StandardCharsets.UTF_8));
    }

    private Map<String, Object> ok(String json) {
        McpServer.Reply r = send(json);
        T.eq(200, r.httpStatus);
        T.check(!r.body.containsKey("error"), "unexpected error: " + Json.write(r.body));
        T.eq("2.0", r.body.get("jsonrpc"));
        return map(r.body.get("result"));
    }

    private Map<String, Object> rpcError(String json, int httpStatus, long code) {
        McpServer.Reply r = send(json);
        T.eq(httpStatus, r.httpStatus);
        Map<String, Object> e = map(r.body.get("error"));
        T.eq(code, ((Number) e.get("code")).longValue());
        return r.body;
    }

    private Map<String, Object> call(String name, String args) {
        return ok("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":\"" + name + "\""
                + (args == null ? "" : ",\"arguments\":" + args) + "}}");
    }

    public void testInitializeLatest() {
        Map<String, Object> r = ok("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{"
                + "\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},\"clientInfo\":{\"name\":\"t\",\"version\":\"1\"}}}");
        T.eq("2025-06-18", r.get("protocolVersion"));
        T.eq("{\"tools\":{\"listChanged\":false}}", Json.write(r.get("capabilities")));
        T.eq("{\"name\":\"androidtv-mcp-server\",\"title\":\"Android TV MCP server\",\"version\":\"9.9.9\"}", Json.write(r.get("serverInfo")));
        T.eq(Fixtures.GUIDE, r.get("instructions"));
        T.eq("0.3.1", map(r.get("_meta")).get("tvmcp/contract_version"));
    }

    public void testInitializeNegotiation() {
        String tpl = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"%s\"}}";
        T.eq("2025-03-26", ok(String.format(tpl, "2025-03-26")).get("protocolVersion"));
        T.eq("2025-06-18", ok(String.format(tpl, "2024-11-05")).get("protocolVersion"));
        T.eq("2025-06-18", ok(String.format(tpl, "2099-01-01")).get("protocolVersion"));
        rpcError("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}", 200, -32602);
        rpcError("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}", 200, -32602);
    }

    public void testPingAndIdEcho() {
        McpServer.Reply r = send("{\"jsonrpc\":\"2.0\",\"id\":\"abc\",\"method\":\"ping\"}");
        T.eq("{\"jsonrpc\":\"2.0\",\"id\":\"abc\",\"result\":{}}", Json.write(r.body));
        r = send("{\"jsonrpc\":\"2.0\",\"id\":0,\"method\":\"ping\",\"params\":{}}");
        T.eq(0L, r.body.get("id"));
    }

    public void testToolsList() {
        Map<String, Object> r = ok("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}");
        List<?> tools = (List<?>) r.get("tools");
        T.eq(3, tools.size());
        T.eq("tv_echo", map(tools.get(0)).get("name"));
        T.check(!r.containsKey("nextCursor"), "single page");
        rpcError("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{\"cursor\":\"x\"}}", 200, -32602);
    }

    public void testToolsCallImplemented() {
        Map<String, Object> r = call("tv_echo", "{\"q\":\"بحث\",\"n\":3}");
        T.check(!r.containsKey("isError"), "success has no isError");
        T.eq("[{\"type\":\"text\",\"text\":\"echo\"}]", Json.write(r.get("content")));
        T.eq("{\"args\":{\"q\":\"بحث\",\"n\":3}}", Json.write(r.get("structuredContent")));
        // Absent and null arguments both mean {}.
        T.eq("{\"args\":{}}", Json.write(call("tv_echo", null).get("structuredContent")));
        T.eq("{\"args\":{}}", Json.write(call("tv_echo", "null").get("structuredContent")));
    }

    public void testASuccessSendsItsDataOnlyWhenAsked() {
        String call = "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\",\"params\":{%s\"name\":\"%s\"}}";
        T.eq("{\"content\":[{\"type\":\"text\",\"text\":\"echo\"}]}", Json.write(ok(String.format(call, "", "tv_echo"))));
        String no = "\"_meta\":{\"tvmcp/structured\":false},";
        T.check(!ok(String.format(call, no, "tv_echo")).containsKey("structuredContent"), "false is no");
        T.check(ok(String.format(call, T.DATA, "tv_echo")).containsKey("structuredContent"), "asked");
        T.check(ok(String.format(call, "", "tv_boom")).containsKey("structuredContent"), "an error always does");
    }

    public void testToolsCallNotImplemented() {
        Map<String, Object> r = call("tv_later", "{}");
        T.eq(true, r.get("isError"));
        Map<String, Object> err = map(map(r.get("structuredContent")).get("error"));
        T.eq("action-unsupported", err.get("code"));
        T.eq(false, err.get("retryable"));
        T.eq(false, err.get("committed"));
        T.contains((String) err.get("message"), "not implemented in this server build");
        T.contains((String) err.get("message"), "(tools that work: tv_boom, tv_echo)");
        T.eq(err.get("message"), map(((List<?>) r.get("content")).get(0)).get("text"));
    }

    public void testToolsCallBadArgumentsIsAToolResult() {
        Map<String, Object> r = call("tv_echo", "[1]");
        T.eq(true, r.get("isError"));
        T.eq("bad-args", map(map(r.get("structuredContent")).get("error")).get("code"));
    }

    public void testToolsCallExceptionIsInternalWithoutDetails() {
        Map<String, Object> r = call("tv_boom", "{}");
        T.eq(true, r.get("isError"));
        Map<String, Object> err = map(map(r.get("structuredContent")).get("error"));
        T.eq("internal", err.get("code"));
        T.check(!((String) err.get("message")).contains("secret"), "exception message must not leak");
    }

    public void testToolsCallUnknownOrMalformed() {
        Map<String, Object> body = rpcError("{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":\"tv_nope\"}}", 200, -32602);
        T.eq(9L, body.get("id"));
        T.contains(Json.write(body), "Unknown tool: tv_nope");
        rpcError("{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/call\",\"params\":{}}", 200, -32602);
        rpcError("{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":5}}", 200, -32602);
        rpcError("{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/call\",\"params\":[]}", 200, -32602);
    }

    public void testUnknownMethod() {
        rpcError("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"resources/list\"}", 200, -32601);
    }

    public void testNotificationsAndClientResponsesAre202() {
        T.eq(202, send("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}").httpStatus);
        T.eq(202, send("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\",\"params\":{\"requestId\":1}}").httpStatus);
        T.eq(202, send("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/whatever\"}").httpStatus);
        T.eq(202, send("{\"jsonrpc\":\"2.0\",\"id\":5,\"result\":{}}").httpStatus);
        T.eq(null, send("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}").body);
    }

    public void testInvalidMessages() {
        rpcError("{not json", 400, -32700);
        rpcError("[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}]", 400, -32600);
        rpcError("42", 400, -32600);
        rpcError("{\"jsonrpc\":\"2.0\",\"id\":true,\"method\":\"ping\"}", 400, -32600);
        rpcError("{\"jsonrpc\":\"2.0\",\"id\":null,\"method\":\"ping\"}", 400, -32600);
        rpcError("{\"jsonrpc\":\"2.0\",\"id\":1}", 400, -32600);
        Map<String, Object> body = rpcError("{\"jsonrpc\":\"1.0\",\"id\":4,\"method\":\"ping\"}", 200, -32600);
        T.eq(4L, body.get("id"));
        rpcError("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":7}", 200, -32600);
        rpcError("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"ping\",\"params\":\"x\"}", 200, -32602);
    }
}
