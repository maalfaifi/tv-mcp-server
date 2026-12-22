package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import app.androidtv.mcpserver.core.legacy.FakeLocalAdb;
import app.androidtv.mcpserver.core.legacy.LegacyPlatform;
import app.androidtv.mcpserver.core.legacy.LocalAdb;
import app.androidtv.mcpserver.core.legacy.MediaDumpTest;

/** tv_media on the fake TV: session transport controls through the helper, media keys, seeking rules. */
public class MediaToolTest {
    private final FakeTv tv = new FakeTv();
    private final FakeLocalAdb.FakePipe pipe = new FakeLocalAdb.FakePipe("ready\n");
    private final McpServer server;
    private final McpServer noHelper;

    public MediaToolTest() throws Exception {
        tv.adb.pipes = s -> pipe;
        LegacyPlatform.Parts parts = Platforms.parts(tv.adb, null);
        parts.keyServerApk = "/data/app/x/base.apk";
        server = RealContract.server(tv, Platforms.legacy(null, parts));
        noHelper = RealContract.server(tv);
    }

    private static Map<String, Object> call(McpServer s, String tool, String args) {
        McpServer.Reply r = s.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":\""
                + tool + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8));
        T.eq(200, r.httpStatus);
        return map(r.body.get("result"));
    }

    private Map<String, Object> media(String args) {
        return call(server, "media", args);
    }

    private static Map<String, Object> sc(Map<String, Object> r) {
        return map(r.get("structuredContent"));
    }

    private static String code(Map<String, Object> r) {
        T.eq(true, r.get("isError"));
        return (String) map(sc(r).get("error")).get("code");
    }

    public void testLegacyCommand() {
        T.check(!media("{\"cmd\":\"play\"}").containsKey("isError"), "legacy cmd");
        T.eq("bad-args", code(media("{\"cmd\":\"play\",\"action\":\"pause\"}")));
        T.eq("bad-args", code(media("{\"cmd\":\"invalid\"}")));
    }

    public void testPauseGoesToTheSessionAndReportsTheNewState() {
        tv.mediaDump = MediaDumpTest.dump("media_session.playing");
        pipe.reply = line -> {
            if (line.startsWith("media ")) tv.mediaDump = MediaDumpTest.dump("media_session.paused");
            return "ok\n";
        };
        Map<String, Object> r = media("{\"action\":\"pause\"}");
        T.check(!r.containsKey("isError"), "success: " + r);
        T.eq("[media com.google.android.youtube.tv pause 0]", pipe.written.toString());
        T.eq("session", sc(r).get("via"));
        T.eq("paused", map(sc(r).get("playback")).get("state"));
        Map<String, Object> change = map(sc(r).get("change"));
        T.eq(true, change.get("playback_changed"));
        T.eq("Media pause (media session of com.google.android.youtube.tv)", change.get("action"));
        T.contains((String) map(((java.util.List<?>) r.get("content")).get(0)).get("text"), "Playback changed.");
    }

    public void testWithoutASessionPlayIsAMediaKey() {
        Map<String, Object> r = call(noHelper, "media", "{\"action\":\"play\"}");
        T.check(!r.containsKey("isError"), "success: " + r);
        T.eq("key", sc(r).get("via"));
        T.eq("shell:input keyevent 126", tv.adb.last());
        T.eq(null, sc(r).get("playback"));
        T.eq("Media play (media key)", map(sc(r).get("change")).get("action"));
        call(noHelper, "media", "{\"action\":\"toggle\"}");
        T.eq("shell:input keyevent 85", tv.adb.last());
    }

    public void testAHelperRefusalFallsBackToTheKey() {
        tv.mediaDump = MediaDumpTest.dump("media_session.playing");
        pipe.reply = line -> line.startsWith("media ") ? "error no-session\n" : "ok\n";
        Map<String, Object> r = media("{\"action\":\"next\"}");
        T.eq("key", sc(r).get("via"));
        T.eq("[media com.google.android.youtube.tv next 0, key 87 1 0 257]", pipe.written.toString());
    }

    public void testSeekNeedsASessionThatSeeks() {
        T.eq("action-unsupported", code(media("{\"action\":\"seek_relative\",\"seconds\":30}")));
        T.eq(0, pipe.written.size());
        tv.mediaDump = MediaDumpTest.dump("media_session.playing").replace("actions=379", "actions=6");
        T.eq("action-unsupported", code(media("{\"action\":\"seek_to\",\"seconds\":30}")));
        T.eq(0, pipe.written.size());
        tv.mediaDump = MediaDumpTest.dump("media_session.playing");
        Map<String, Object> r = media("{\"action\":\"seek_relative\",\"seconds\":-10}");
        T.eq("session", sc(r).get("via"));
        T.eq("[media com.google.android.youtube.tv seek_relative -10000]", pipe.written.toString());
        T.eq("Media seek_relative -10 s (media session of com.google.android.youtube.tv)",
                map(sc(r).get("change")).get("action"));
        pipe.reply = line -> "error no-seek\n";
        T.eq("action-unsupported", code(media("{\"action\":\"seek_to\",\"seconds\":0}")));
    }

    public void testBadArgs() {
        T.eq("bad-args", code(media("{}")));
        T.eq("bad-args", code(media("{\"action\":\"seek_relative\"}")));
        T.eq("bad-args", code(media("{\"action\":\"seek_to\",\"seconds\":-1}")));
        T.eq("bad-args", code(media("{\"action\":\"play\",\"seconds\":5}")));
        T.eq("bad-args", code(media("{\"action\":\"record\"}")));
        T.eq(0, pipe.written.size());
    }

    public void testNoLink() {
        tv.adb.status = new LocalAdb.Status(LocalAdb.WAITING_FOR_USER, "prompt");
        Map<String, Object> r = media("{\"action\":\"pause\"}");
        T.eq("permission-missing", code(r));
        T.eq("local_adb", map(map(sc(r).get("error")).get("details")).get("permission"));
    }
}
