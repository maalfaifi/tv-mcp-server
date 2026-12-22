package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import app.androidtv.mcpserver.core.legacy.LocalAdb;

/** tv_guide and tv_info against the real contract bundle. Schema checks live in test_server_contract.py. */
public class ToolsTest {
    private final McpServer server;
    private final Bundle bundle;

    public ToolsTest() throws Exception {
        bundle = RealContract.bundle();
        server = RealContract.server();
    }

    private Map<String, Object> call(String name, String args) {
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\""
                + name + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8));
        T.eq(200, r.httpStatus);
        return map(r.body.get("result"));
    }

    private static String text(Map<String, Object> result) {
        return (String) map(((List<?>) result.get("content")).get(0)).get("text");
    }

    public void testContractHasNineteenTools() {
        T.eq(19, bundle.tools.size());
        T.eq("0.3.5", bundle.contractVersion);
    }

    public void testGuideIsVerbatim() {
        Map<String, Object> r = call("guide", "{}");
        T.check(!r.containsKey("isError"), "success");
        T.eq(bundle.instructions, text(r));
        T.eq(bundle.instructions, map(r.get("structuredContent")).get("guide"));
        T.eq("0.3.5", map(r.get("structuredContent")).get("contract_version"));
    }

    static final String WORKING = "back, focus, guide, home, info, key, launch, list_apps, media, open_link, screenshot, "
            + "select, snapshot, task_end, task_heartbeat, task_start, type, volume, wait_for";
    public void testInfoReportsCapabilitiesHonestly() {
        Map<String, Object> r = call("info", "{}");
        T.check(!r.containsKey("isError"), "success");
        Map<String, Object> sc = map(r.get("structuredContent"));
        T.eq("0.3.5", sc.get("contract_version"));
        T.eq("MiTV-MOOQ0", map(sc.get("device")).get("model"));
        T.eq("{\"accessibility\":true,\"local_adb\":true,\"ime\":false,\"media_session\":true,\"screenshot\":true,\"events\":false}",
                Json.write(sc.get("capabilities")));
        T.eq("com.google.android.tvlauncher", map(sc.get("app")).get("package"));
        T.eq(".MainActivity", map(sc.get("app")).get("activity"));
        T.eq(1L, ((Number) sc.get("epoch")).longValue());
        String t = text(r);
        T.contains(t, "Xiaomi MiTV-MOOQ0, Android 10 (SDK 29), 1920x1080");
        T.contains(t, "Tools that work in this server build: " + WORKING + ".");
        T.contains(t, "Foreground app: com.google.android.tvlauncher/.MainActivity (epoch 1, tree good).");
        T.check(!t.contains("Living Room TV"), "the user-set (untrusted) device name stays out of the text");
        T.contains(t, "Local ADB (keys, screenshots): connected.");
    }

    public void testInfoConnectsLocalAdbLazilyAndSaysWhatTheUserMustDo() throws Exception {
        FakeTv tv = new FakeTv();
        McpServer server = RealContract.server(tv);
        tv.adb.status = new LocalAdb.Status(LocalAdb.WAITING_FOR_USER, "prompt");
        Map<String, Object> r = map(server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":"
                + "{\"name\":\"info\",\"arguments\":{}}}").getBytes(StandardCharsets.UTF_8)).body.get("result"));
        T.check(tv.adb.connectCalls >= 1, "info connects the link");
        T.eq(false, map(map(r.get("structuredContent")).get("capabilities")).get("local_adb"));
        T.contains(text(r), "Local ADB (keys, screenshots): waiting-for-user: the TV shows \"Allow USB debugging?\"");
    }

    public void testNeedsAdbMessages() {
        for (String state : new String[] {LocalAdb.WAITING_FOR_USER, LocalAdb.CONNECTING, LocalAdb.UNAUTHORIZED,
                LocalAdb.UNAVAILABLE}) {
            ToolResult r = Backends.needsAdb("MENU", "why", false, new LocalAdb.Status(state, "nothing listens on the "
                    + "TV's ADB port"));
            Map<String, Object> e = map(r.structured.get("error"));
            T.eq("permission-missing", e.get("code"));
            T.eq(false, e.get("committed"));
            T.eq(LocalAdb.CONNECTING.equals(state), e.get("retryable"));
            T.eq("{\"permission\":\"local_adb\"}", Json.write(e.get("details")));
            T.contains((String) e.get("message"), "MENU needs USB debugging on this TV (why). Nothing was sent.");
        }
        T.contains(Backends.needsAdb("MENU", null, false, new LocalAdb.Status(LocalAdb.WAITING_FOR_USER, "")).text,
                "Always allow");
        ToolResult r = Backends.needsAdb("CENTER", null, true, new LocalAdb.Status(LocalAdb.UNAVAILABLE, "off"));
        T.eq(true, map(r.structured.get("error")).get("committed"));
        T.contains(r.text, "Earlier steps of this call went through");
    }

    public void testInfoWithAccessibilityOff() throws Exception {
        FakeTv tv = new FakeTv();
        tv.accessibility = false;
        McpServer.Reply reply = RealContract.server(tv).handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":"
                + "\"tools/call\",\"params\":{\"name\":\"info\",\"arguments\":{}}}").getBytes(StandardCharsets.UTF_8));
        Map<String, Object> sc = map(map(reply.body.get("result")).get("structuredContent"));
        T.eq(false, map(sc.get("capabilities")).get("accessibility"));
        T.eq("", map(sc.get("app")).get("package"));
        T.eq(1L, ((Number) sc.get("epoch")).longValue());
    }

    public void testNoArgToolsRejectArguments() {
        for (String tool : new String[] {"guide", "info"}) {
            Map<String, Object> r = call(tool, "{\"x\":1}");
            T.eq(true, r.get("isError"));
            T.eq("bad-args", map(map(r.get("structuredContent")).get("error")).get("code"));
        }
    }

    public void testEveryListedToolIsImplemented() {
        for (Map<String, Object> def : bundle.tools) {
            String name = (String) def.get("name");
            T.check(WORKING.contains(name), name + " is implemented");
        }
        T.eq(19, bundle.tools.size());
    }

    public void testClipCountsCodePoints() {
        T.eq("ab", InfoTool.clip("abc", 2));
        T.eq("📺📺", InfoTool.clip("📺📺📺", 2));
        T.eq("", InfoTool.clip(null, 3));
    }

    public void testTaskLifecycle() {
        try {
            T.eq(true, call("task_start", "{\"goal\":\" \"}").get("isError"));
            String previous = "stale";
            for (String status : new String[]{"success", "failure", "cancelled"}) {
                String goal = Json.write(Json.obj("goal", "Play Lo-fi"));
                Map<String, Object> started = map(call("task_start", goal).get("structuredContent"));
                String id = (String) started.get("task_id");
                T.eq(true, call("task_start", goal).get("isError"));
                T.eq(true, call("task_end", Json.write(Json.obj("task_id", previous, "status", status))).get("isError"));
                T.eq(true, call("task_end", Json.write(Json.obj("task_id", id, "status", "unknown"))).get("isError"));
                String beat = Json.write(Json.obj("task_id", id));
                T.eq(started, map(call("task_heartbeat", beat).get("structuredContent")));
                String end = Json.write(Json.obj("task_id", id, "status", status));
                T.eq(status, map(call("task_end", end).get("structuredContent")).get("status"));
                T.eq(true, call("task_heartbeat", beat).get("isError"));
                previous = id;
            }
        } finally {
            server.close();
        }
    }

    public void testTaskDeadlineAndShutdown() {
        FakeTv tv = new FakeTv();
        TaskTools tasks = new TaskTools(tv, tv::uptimeMs);
        Map<String, Object> goal = Json.obj("goal", "Play Lo-fi");
        Map<String, Object> beat = Json.obj("task_id", tasks.start(goal).structured.get("task_id"));
        T.eq(true, tv.taskActive);
        tv.now += 100_000;
        T.eq(false, tasks.update(beat, false).isError);
        tv.now += 20_000;
        tasks.expire();
        T.eq(true, tv.taskActive);
        tv.now += 100_000;
        tasks.expire();
        T.eq(false, tv.taskActive);
        T.eq(true, tasks.update(beat, false).isError);
        tasks.start(goal);
        tv.now += 120_000;
        T.eq(false, tasks.start(goal).isError);
        tasks.close();
        T.eq(false, tv.taskActive);
        T.eq(true, tasks.start(goal).isError);
    }
}
