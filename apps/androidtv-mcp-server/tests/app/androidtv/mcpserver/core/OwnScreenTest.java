package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** The server's own screen in front: agents may leave it, change volume or playback, and read; nothing else. */
public class OwnScreenTest {
    private static final String OWN = "app.androidtv.mcpserver";
    private final FakeTv tv = new FakeTv();
    private final McpServer server;

    public OwnScreenTest() throws Exception {
        server = RealContract.server(tv);
        tv.acceptNodeActions = true;
        tv.ownScreen = OWN;
    }

    private Map<String, Object> call(String tool, String args) {
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":"
                + "\"" + tool + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8));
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

    private void refused(String tool, String args) {
        Map<String, Object> e = error(call(tool, args));
        T.eq("policy-blocked", e.get("code"));
        T.eq(false, e.get("committed"));
        T.eq(OwnScreen.MESSAGE, e.get("message"));
    }

    private void allowed(String tool, String args) {
        Map<String, Object> r = call(tool, args);
        T.check(!r.containsKey("isError"), tool + " " + args + " allowed: " + r);
    }

    public void testActionsThatCouldPressOrTypeThereAreRefusedBeforeAnything() {
        refused("select", "{\"ref\":1}");
        refused("select", "{}");
        refused("select", "{\"ref\":1,\"confirmed\":true}");
        refused("focus", "{\"ref\":1}");
        refused("type", "{\"text\":\"x\"}");
        refused("type", "{\"text\":\"x\",\"submit\":true,\"confirmed\":true}");
        for (String key : new String[] {"CENTER", "UP", "DOWN", "LEFT", "RIGHT", "MENU", "SETTINGS", "DEL", "SEARCH",
                "INFO", "GUIDE", "CAPTIONS", "CHANNEL_UP"}) {
            refused("key", "{\"key\":\"" + key + "\"}");
        }
        refused("key", "{\"key\":\"CENTER\",\"long_press\":true,\"confirmed\":true}");
        T.eq(0, tv.adb.ran.size());
        T.eq(0, tv.nodeActions.size());
        T.eq("launcher", tv.current);
    }

    public void testAKeySequenceWithAnyRefusedKeyIsRefusedWhole() {
        refused("key", "{\"keys\":[\"DOWN\",\"BACK\"]}");
        refused("key", "{\"keys\":[\"BACK\",\"DOWN\"]}");
        refused("key", "{\"keys\":[\"VOLUME_UP\",\"CENTER\"]}");
        T.eq(0, tv.adb.ran.size());
    }

    public void testLeavingItAndVolumeAndMediaKeysAreAllowed() {
        String[][] keys = {{"BACK", "4"}, {"HOME", "3"}, {"VOLUME_UP", "24"}, {"VOLUME_DOWN", "25"}, {"MUTE", "164"},
                {"PLAY_PAUSE", "85"}, {"PLAY", "126"}, {"PAUSE", "127"}, {"STOP", "86"}, {"NEXT", "87"},
                {"PREVIOUS", "88"}, {"FAST_FORWARD", "90"}, {"REWIND", "89"}};
        for (String[] k : keys) {
            allowed("key", "{\"key\":\"" + k[0] + "\"}");
            T.check(tv.adb.ran.contains("shell:input keyevent " + k[1]), k[0] + " sent: " + tv.adb.ran);
        }
        allowed("key", "{\"keys\":[\"VOLUME_UP\",\"BACK\"]}");
        allowed("back", "{}");
        allowed("home", "{}");
        allowed("launch", "{\"app\":\"com.google.android.youtube.tv\"}");
        T.eq("youtube", tv.current);
        allowed("open_link", "{\"uri\":\"https://www.youtube.com/watch?v=dQw4w9WgXcQ\"}");
        notBlocked(call("volume", "{\"cmd\":\"up\"}"));
        notBlocked(call("media", "{\"cmd\":\"pause\"}"));
    }

    /** Passed the own-screen check (it may still fail for its own reasons on the fake TV). */
    private static void notBlocked(Map<String, Object> r) {
        T.check(!r.containsKey("isError") || !"policy-blocked".equals(error(r).get("code")), "not refused: " + r);
    }

    public void testSnapshotNamesTheServerAndShowsNothingOfIt() {
        Map<String, Object> r = call("snapshot", "{}");
        T.check(!r.containsKey("isError"), "snapshot: " + r);
        Map<String, Object> s = map(map(r.get("structuredContent")).get("snapshot"));
        T.eq(OWN, map(s.get("app")).get("package"));
        T.eq(null, map(s.get("app")).get("activity"));
        T.eq(0, ((List<?>) s.get("elements")).size());
        T.eq(0, ((List<?>) s.get("texts")).size());
        T.eq(0, ((List<?>) s.get("windows")).size());
        T.eq(null, s.get("focus"));
        Map<String, Object> p = map(s.get("perception"));
        T.eq("none", p.get("tree"));
        T.eq(OwnScreen.MESSAGE, p.get("hint"));
        T.contains(text(r), OwnScreen.MESSAGE);
        T.check(!text(r).contains(FakeTv.LAUNCHER), "no stale foreground: " + text(r));
    }

    public void testScreenshotsAreNotTaken() {
        Map<String, Object> e = error(call("screenshot", "{}"));
        T.eq("capture-blocked", e.get("code"));
        T.contains((String) e.get("message"), OwnScreen.MESSAGE);
        Map<String, Object> s = map(call("snapshot", "{\"screenshot\":true}").get("structuredContent"));
        T.eq("blocked", map(s.get("capture")).get("status"));
        T.eq("blocked", map(map(s.get("snapshot")).get("perception")).get("capture"));
        for (String ran : tv.adb.ran) T.check(!ran.contains("screencap"), "no screencap: " + ran);
    }

    public void testNothingChangesWhileItIsNotInFront() {
        tv.ownScreen = null;
        allowed("key", "{\"key\":\"DOWN\"}");
        T.eq("shell:input keyevent 20", tv.adb.last());
        allowed("key", "{\"keys\":[\"DOWN\",\"BACK\"]}");
        Map<String, Object> s = map(map(call("snapshot", "{}").get("structuredContent")).get("snapshot"));
        T.check(!OWN.equals(map(s.get("app")).get("package")), "the real foreground");
        T.check(((List<?>) s.get("elements")).size() > 0, "elements listed");
        T.check(!OwnScreen.MESSAGE.equals(map(s.get("perception")).get("hint")), "no own-screen hint");
        allowed("screenshot", "{}");
    }
}
