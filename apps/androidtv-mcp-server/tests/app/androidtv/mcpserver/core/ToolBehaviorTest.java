package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import app.androidtv.mcpserver.core.legacy.LocalAdb;

/** What a client sees must not depend on the path: every case runs with the ADB link up and down. */
public class ToolBehaviorTest {
    /** One fresh TV per path, with a purchase button focused on the "rent" screen. */
    private static final class Run {
        final FakeTv tv = new FakeTv();
        final FakeInput input = new FakeInput();
        final McpServer server;

        Run(boolean adb) throws Exception {
            if (!adb) tv.adb.status = new LocalAdb.Status(LocalAdb.UNAVAILABLE, "off");
            tv.acceptNodeActions = true;
            UiNode rent = SnapshotTest.button("rent", "Rent HD $3.99", 100, 100, 600, 160);
            rent.focused = true;
            tv.cache.put("rent", SnapshotTest.screen("com.google.android.videos",
                    "com.google.android.videos.Details", rent));
            server = RealContract.server(tv, Platforms.legacy(input, Platforms.parts(tv.adb, tv.codec)));
        }

        Map<String, Object> call(String tool, String args) {
            McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":"
                    + "{" + T.DATA + "\"name\":\"" + tool + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8));
            T.eq(200, r.httpStatus);
            return map(r.body.get("result"));
        }

        int sent() {
            return tv.adb.ran.size() + input.calls.size() + tv.nodeActions.size();
        }
    }

    /** Calls tool on screen (null: the launcher) on both paths; the results must be equal and send `sends` times. */
    private static Map<String, Object> same(String screen, String tool, String args, int sends) throws Exception {
        Map<String, Object> first = null;
        for (boolean adb : new boolean[] {true, false}) {
            Run run = new Run(adb);
            if (screen != null) run.tv.show(screen);
            Map<String, Object> r = run.call(tool, args);
            String path = tool + " " + args + (adb ? " with ADB" : " without ADB");
            T.check(run.sent() == sends, path + ": sent " + run.sent() + ", not " + sends + ": " + r);
            T.eq(true, adb ? run.input.calls.isEmpty() && run.tv.nodeActions.isEmpty() : run.tv.adb.ran.isEmpty());
            if (first == null) first = r;
            else T.eq(wire(first), wire(r));
        }
        return first;
    }

    /**
     * The structured result without its bookkeeping (time taken, the number of snapshots read on the way) and without
     * the perception hint, which names what works on the path ({@link PlatformPathTest}).
     */
    private static String wire(Map<String, Object> r) {
        return Json.write(r.get("structuredContent")).replaceAll("\"(elapsed_ms|snapshot_id)\":\\d+", "\"$1\":0")
                .replaceAll("(\"unlabeled_focusables\":\\d+),\"hint\":\"[^\"]*\"", "$1");
    }

    private static void succeeds(String screen, String tool, String args, int sends) throws Exception {
        Map<String, Object> r = same(screen, tool, args, sends);
        T.check(!r.containsKey("isError"), tool + " " + args + ": " + r);
    }

    private static void refuses(String code, String screen, String tool, String args) throws Exception {
        Map<String, Object> r = same(screen, tool, args, 0);
        T.eq(true, r.get("isError"));
        T.eq(code, map(map(r.get("structuredContent")).get("error")).get("code"));
    }

    public void testReading() throws Exception {
        succeeds(null, "snapshot", "{}", 0);
        succeeds("youtube", "snapshot", "{}", 0);
        succeeds(null, "list_apps", "{}", 0);
        succeeds("settings", "wait_for", "{\"condition\":\"app\",\"value\":\"com.android.tv.settings\"}", 0);
    }

    public void testKeys() throws Exception {
        succeeds(null, "key", "{\"key\":\"BACK\"}", 1);
        succeeds(null, "key", "{\"key\":\"HOME\"}", 1);
        succeeds(null, "key", "{\"keys\":[\"BACK\",\"HOME\"]}", 2);
        succeeds(null, "key", "{\"key\":\"PLAY_PAUSE\"}", 1);
        succeeds(null, "key", "{\"key\":\"CENTER\"}", 1);
    }

    public void testMedia() throws Exception {
        succeeds(null, "media", "{\"action\":\"pause\"}", 1);
        succeeds(null, "media", "{\"action\":\"next\"}", 1);
    }

    public void testSafetyFloorSendsNothing() throws Exception {
        refuses("needs-confirmation", "rent", "key", "{\"key\":\"CENTER\"}");
        refuses("needs-confirmation", "rent", "select", "{}");
    }

    public void testBadCallsSendNothing() throws Exception {
        refuses("target-not-found", null, "select", "{\"ref\":9999}");
        refuses("timeout", null, "wait_for", "{\"condition\":\"app\",\"value\":\"com.x.y\",\"timeout_s\":1}");
    }
}
