package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.Function;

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
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":"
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

    public void testUpDownWithKeys() {
        T.eq(Json.obj("level", 6, "muted", false, "controllable", true), volume(call("{\"cmd\":\"up\"}")));
        T.eq("shell:input keyevent 24", tv.adb.last());
        T.eq(5, volume(call("{\"cmd\":\"down\"}")).get("level"));
        T.eq("shell:input keyevent 25", tv.adb.last());
    }

    public void testSetUsesTheMusicStream() {
        Map<String, Object> r = call("{\"cmd\":\"set\",\"level\":37}");
        T.eq(37, volume(r).get("level"));
        T.eq("shell:media volume --stream 3 --set 37", tv.adb.last());
        T.eq("Volume set to 37", map(map(r.get("structuredContent")).get("change")).get("action"));
    }

    public void testMuteIsIdempotent() {
        T.eq(true, volume(call("{\"cmd\":\"mute\"}")).get("muted"));
        int sent = tv.adb.ran.size();
        T.eq(true, volume(call("{\"cmd\":\"mute\"}")).get("muted"));
        T.eq(sent, tv.adb.ran.size()); // already muted: no key, which would toggle it back
        T.eq(false, volume(call("{\"cmd\":\"unmute\"}")).get("muted"));
    }

    public void testBadArgsAndNoLink() {
        T.eq("bad-args", code(call("{\"cmd\":\"set\"}")));
        T.eq("bad-args", code(call("{\"cmd\":\"up\",\"level\":3}")));
        T.eq("bad-args", code(call("{\"cmd\":\"set\",\"level\":101}")));
        T.eq(0, tv.adb.ran.size());
        tv.adb.status = new LocalAdb.Status(LocalAdb.UNAVAILABLE, "off");
        T.eq("permission-missing", code(call("{\"cmd\":\"up\"}")));
    }

    public void testUnknownRangeCannotSet() {
        tv.adb.output = s -> new byte[0];
        T.eq("action-unsupported", code(call("{\"cmd\":\"set\",\"level\":10}")));
    }
}
