package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.Function;

import app.androidtv.mcpserver.core.legacy.LocalAdb;
import app.androidtv.mcpserver.core.legacy.MediaDumpTest;

/** tv_volume on the fake TV: a fake AudioService that answers volume keys and media volume --set. */
public class VolumeToolTest {
    private final FakeTv tv = new FakeTv();
    private final McpServer server;
    int index = 5;
    boolean muted;

    public VolumeToolTest() throws Exception {
        server = RealContract.server(tv);
        Function<String, byte[]> base = tv.adb.output;
        tv.adb.output = s -> {
            if (s.equals("shell:input keyevent 24")) index = Math.min(100, index + 1);
            if (s.equals("shell:input keyevent 25")) index = Math.max(0, index - 1);
            if (s.equals("shell:input keyevent 164")) muted = !muted;
            if (s.startsWith("shell:media volume --stream 3 --set ")) index = Integer.parseInt(s.substring(36));
            tv.audioDump = MediaDumpTest.dump("audio.speaker").replace("streamVolume:5", "streamVolume:" + index)
                    .replaceFirst("(STREAM_MUSIC:\n   Muted: )false", "$1" + muted);
            return base.apply(s);
        };
        tv.adb.output.apply("init");
    }

    private Map<String, Object> call(String args) {
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":"
                + "\"volume\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8));
        T.eq(200, r.httpStatus);
        return map(r.body.get("result"));
    }

    private static Map<String, Object> volume(Map<String, Object> r) {
        T.check(!r.containsKey("isError"), "success: " + r);
        return map(map(r.get("structuredContent")).get("volume"));
    }

    private static String code(Map<String, Object> r) {
        return (String) map(map(map(r.get("structuredContent")).get("error"))).get("code");
    }

    public void testLegacyCommand() {
        T.check(!call("{\"cmd\":\"up\"}").containsKey("isError"), "legacy cmd");
        T.eq("bad-args", code(call("{\"cmd\":\"up\",\"action\":\"down\"}")));
        T.eq("bad-args", code(call("{\"cmd\":\"invalid\"}")));
    }

    public void testUpDownWithKeys() {
        T.eq(Json.obj("level", 6, "muted", false, "controllable", true), volume(call("{\"action\":\"up\"}")));
        T.eq("shell:input keyevent 24", tv.adb.last());
        T.eq(5, volume(call("{\"action\":\"down\"}")).get("level"));
        T.eq("shell:input keyevent 25", tv.adb.last());
    }

    public void testSetUsesTheMusicStream() {
        Map<String, Object> r = call("{\"action\":\"set\",\"level\":37}");
        T.eq(37, volume(r).get("level"));
        T.contains((String) map(((java.util.List<?>) r.get("content")).get(0)).get("text"), "\nVolume: 37.\n");
        T.eq("shell:media volume --stream 3 --set 37", tv.adb.last());
        T.eq("Volume set to 37", map(map(r.get("structuredContent")).get("change")).get("action"));
    }

    public void testMuteIsIdempotent() {
        T.eq(true, volume(call("{\"action\":\"mute\"}")).get("muted"));
        int sent = tv.adb.ran.size();
        T.eq(true, volume(call("{\"action\":\"mute\"}")).get("muted"));
        T.eq(sent, tv.adb.ran.size()); // already muted: no key, which would toggle it back
        T.eq(false, volume(call("{\"action\":\"unmute\"}")).get("muted"));
    }

    public void testBadArgsAndNoLink() {
        T.eq("bad-args", code(call("{\"action\":\"set\"}")));
        T.eq("bad-args", code(call("{\"action\":\"up\",\"level\":3}")));
        T.eq("bad-args", code(call("{\"action\":\"set\",\"level\":101}")));
        T.eq(0, tv.adb.ran.size());
        tv.adb.status = new LocalAdb.Status(LocalAdb.UNAVAILABLE, "off");
        T.eq("permission-missing", code(call("{\"action\":\"up\"}")));
    }

    public void testUnknownRangeCannotSet() {
        tv.adb.output = s -> new byte[0];
        T.eq("action-unsupported", code(call("{\"action\":\"set\",\"level\":10}")));
    }
}
