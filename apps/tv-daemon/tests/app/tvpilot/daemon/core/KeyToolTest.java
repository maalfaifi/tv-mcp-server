package app.tvpilot.daemon.core;

import static app.tvpilot.daemon.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import app.tvpilot.daemon.core.adb.AdbException;

/** tv_key over the fake TV and a fake local ADB link. */
public class KeyToolTest {
    private final FakeTv tv = new FakeTv();
    private final McpServer server;

    public KeyToolTest() throws Exception {
        server = RealContract.server(tv);
    }

    private Map<String, Object> call(String args) {
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":"
                + "\"tv_key\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8));
        T.eq(200, r.httpStatus);
        return map(r.body.get("result"));
    }

    private static Map<String, Object> error(Map<String, Object> result) {
        T.eq(true, result.get("isError"));
        return map(map(result.get("structuredContent")).get("error"));
    }

    private static String text(Map<String, Object> result) {
        return (String) map(((List<?>) result.get("content")).get(0)).get("text");
    }

    public void testTimesAreBatchedIntoOneCommand() {
        Map<String, Object> r = call("{\"key\":\"DOWN\",\"times\":2}");
        T.check(!r.containsKey("isError"), "success: " + r);
        T.eq(1, tv.adb.ran.size());
        T.eq("shell:input keyevent 20 20", tv.adb.last());
        Map<String, Object> change = map(map(r.get("structuredContent")).get("change"));
        T.eq("Pressed DOWN x2", change.get("action"));
        T.eq(false, change.get("epoch_changed"));
        T.contains(text(r), "Pressed DOWN x2. Settled after ");
    }

    public void testKeycodes() {
        String[][] cases = {{"UP", "19"}, {"RIGHT", "22"}, {"CENTER", "23"}, {"BACK", "4"}, {"HOME", "3"},
                {"MUTE", "164"}, {"PLAY_PAUSE", "85"}, {"DEL", "67"}, {"SETTINGS", "176"}};
        for (String[] c : cases) {
            call("{\"key\":\"" + c[0] + "\"}");
            T.eq("shell:input keyevent " + c[1], tv.adb.last());
        }
        T.eq(27, KeyTool.KEYCODES.size());
        T.check(!KeyTool.KEYCODES.containsKey("POWER") && !KeyTool.KEYCODES.containsKey("SLEEP"), "never power/sleep");
    }

    public void testLongPress() {
        Map<String, Object> r = call("{\"key\":\"CENTER\",\"long_press\":true}");
        T.eq("shell:input keyevent --longpress 23", tv.adb.last());
        T.eq("Long-pressed CENTER", map(map(r.get("structuredContent")).get("change")).get("action"));
    }

    public void testBadArgsSendNothing() {
        T.eq("bad-args", error(call("{\"key\":\"POWER\"}")).get("code"));
        T.eq("bad-args", error(call("{\"key\":\"SLEEP\"}")).get("code"));
        T.eq("bad-args", error(call("{}")).get("code"));
        T.eq("bad-args", error(call("{\"key\":\"UP\",\"times\":11}")).get("code"));
        T.eq("bad-args", error(call("{\"key\":\"UP\",\"times\":0}")).get("code"));
        T.contains((String) error(call("{\"key\":\"CENTER\",\"times\":2,\"long_press\":true}")).get("message"), "times 1");
        T.contains((String) error(call("{\"key\":\"CENTER\",\"times\":2,\"confirmed\":true}")).get("message"), "times 1");
        T.eq(0, tv.adb.ran.size());
    }

    public void testLinkNotConnectedIsPermissionMissing() {
        tv.adb.status = new LocalAdb.Status(LocalAdb.WAITING_FOR_USER, "prompt");
        Map<String, Object> e = error(call("{\"key\":\"DOWN\"}"));
        T.eq("permission-missing", e.get("code"));
        T.eq(false, e.get("committed"));
        T.eq("local_adb", map(e.get("details")).get("permission"));
        T.contains((String) e.get("message"), "Allow USB debugging?");
        T.eq(0, tv.adb.ran.size());
    }

    public void testFailuresSayWhetherAKeyMayHaveBeenSent() {
        tv.adb.failure = new AdbException("timed out", true, true);
        Map<String, Object> e = error(call("{\"key\":\"DOWN\"}"));
        T.eq("timeout", e.get("code"));
        T.eq(true, e.get("committed"));
        tv.adb.failure = new AdbException("refused", false, false);
        e = error(call("{\"key\":\"DOWN\"}"));
        T.eq("internal", e.get("code"));
        T.eq(false, e.get("committed"));
        tv.adb.failure = new AdbException("lost", true, false);
        T.eq(true, error(call("{\"key\":\"DOWN\"}")).get("committed"));
        tv.adb.failure = null;
        tv.adb.output = s -> FakeLocalAdb.utf8("java.lang.SecurityException: Injecting to another application");
        T.eq(true, error(call("{\"key\":\"DOWN\"}")).get("committed"));
    }

    public void testCenterGoesThroughTheCommitGuardWhenInstalled() throws Exception {
        TvState state = new TvState(tv, tv.adb);
        int[] checks = {0};
        state.commitGuard = (tool, args, confirmed) -> {
            checks[0]++;
            return confirmed ? null : ToolResult.error(ErrorCode.NEEDS_CONFIRMATION, "Ask the user first.");
        };
        KeyTool k = new KeyTool(state, new KeyTool.InputCommand(tv.adb));
        T.check(k.call(Fixtures.map(Json.parse("{\"key\":\"DOWN\"}"))).isError == false, "arrows are never checked");
        T.eq(0, checks[0]);
        ToolResult r = k.call(Fixtures.map(Json.parse("{\"key\":\"CENTER\"}")));
        T.eq("needs-confirmation", map(r.structured.get("error")).get("code"));
        T.eq(1, checks[0]);
        T.eq("shell:input keyevent 20", tv.adb.last());
        T.check(!k.call(Fixtures.map(Json.parse("{\"key\":\"CENTER\",\"confirmed\":true}"))).isError, "confirmed goes ahead");
        T.eq("shell:input keyevent 23", tv.adb.last());
    }

    public void testOpaqueHintNowSuggestsTvKey() {
        call("{\"key\":\"DOWN\"}");
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":"
                + "\"tv_launch\",\"arguments\":{\"app\":\"YouTube\"}}}").getBytes(StandardCharsets.UTF_8));
        Map<String, Object> snap = map(map(map(r.body.get("result")).get("structuredContent")).get("snapshot"));
        T.contains((String) map(snap.get("perception")).get("hint"), "navigate with tv_key");
    }
}
