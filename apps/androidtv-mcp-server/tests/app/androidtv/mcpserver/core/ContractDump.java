package app.androidtv.mcpserver.core;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.androidtv.mcpserver.core.legacy.FakeLocalAdb;
import app.androidtv.mcpserver.core.legacy.LegacyPlatform;
import app.androidtv.mcpserver.core.legacy.LocalAdb;
import app.androidtv.mcpserver.core.legacy.MediaDumpTest;

/**
 * Writes the server's real HTTP response bodies (initialize, tools/list, a tools/call of every tool) into a
 * directory, so tests/test_server_contract.py can check them against protocol/ with the contract's own
 * validator. Usage: ContractDump <out-dir> (with -Dtvmcp.bundle).
 */
public final class ContractDump {
    public static void main(String[] args) throws Exception {
        File out = new File(args[0]);
        if (!out.isDirectory() && !out.mkdirs()) throw new IllegalStateException("cannot create " + out);
        Bundle bundle = RealContract.bundle();
        FakeTv tv = new FakeTv();
        McpHttpHandler handler = new McpHttpHandler(RealContract.server(tv), new BearerAuth(() -> Fixtures.TOKEN));

        dump(handler, out, "initialize", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":"
                + "{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},\"clientInfo\":{\"name\":\"dump\",\"version\":\"1\"}}}");
        dump(handler, out, "tools_list", "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}");
        for (Map<String, Object> tool : bundle.tools) {
            String name = (String) tool.get("name");
            dump(handler, out, "call." + name, "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":"
                    + "{\"name\":\"" + name + "\",\"arguments\":{}}}");
        }
        dump(handler, out, "call.guide.bad-args", "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"guide\",\"arguments\":{\"x\":1}}}");

        String taskId = null;
        for (String scenario : Arrays.asList("task_start.goal", "task_heartbeat.renew", "task_end.success")) {
            String name = scenario.substring(0, scenario.indexOf('.'));
            Map<String, Object> argsMap = taskId == null ? Json.obj("goal", "Play Lo-fi") : Json.obj("task_id", taskId);
            if (name.equals("task_end")) argsMap.put("status", "success");
            byte[] result = dump(handler, out, "call." + scenario, Json.write(Json.obj("jsonrpc", "2.0", "id", 5,
                    "method", "tools/call", "params", Json.obj("name", name, "arguments", argsMap))));
            Map<String, Object> response = Fixtures.map(Fixtures.map(Json.parse(result)).get("result"));
            taskId = (String) Fixtures.map(response.get("structuredContent")).get("task_id");
        }

        // Stage-2 scenarios on the fake TV replaying real dumps, in order (each starts where the last ended).
        String[][] calls = {
            {"snapshot.screenshot", "snapshot", "{\"screenshot\":true}"},
            {"snapshot.focus", "snapshot", "{\"region\":\"focus\"}"},
            {"snapshot.dialog", "snapshot", "{\"region\":\"dialog\"}"},
            {"snapshot.small", "snapshot", "{\"max_elements\":10}"},
            {"launch.youtube", "launch", "{\"app\":\"YouTube\"}"},
            {"snapshot.youtube", "snapshot", "{}"},
            {"back.to-launcher", "back", "{}"},
            {"launch.netflix", "launch", "{\"app\":\"com.netflix.ninja\",\"screenshot\":true}"},
            {"snapshot.netflix", "snapshot", "{}"},
            {"home.from-netflix", "home", "{}"},
            {"home.again", "home", "{}"},
            {"launch.not-installed", "launch", "{\"app\":\"Tube\"}"},
            {"open_link.youtube-search", "open_link", "{\"uri\":\"https://www.youtube.com/results?search_query=lofi\"}"},
            {"open_link.needs-confirmation", "open_link", "{\"uri\":\"settings:wifi\"}"},
            {"open_link.confirmed", "open_link", "{\"uri\":\"settings:wifi\",\"confirmed\":true}"},
            {"snapshot.settings", "snapshot", "{}"},
            {"launch.tvplus", "launch", "{\"app\":\"Xiaomi TV+\"}"},
            {"wait_for.app", "wait_for", "{\"condition\":\"app\",\"value\":\"com.mitv.tvhome.mitvplus\"}"},
            {"wait_for.text", "wait_for", "{\"condition\":\"text\",\"value\":\"channel list\"}"},
            {"wait_for.timeout", "wait_for", "{\"condition\":\"ime_shown\",\"timeout_s\":1}"},
            {"wait_for.playing", "wait_for", "{\"condition\":\"playing\"}"},
            {"open_link.no-handler", "open_link", "{\"uri\":\"https://example.com/\"}"},
            {"home.before-keys", "home", "{}"},
            {"key.down", "key", "{\"key\":\"DOWN\"}"},
            {"key.right-x2", "key", "{\"key\":\"RIGHT\",\"times\":2}"},
            {"key.long-press", "key", "{\"key\":\"CENTER\",\"long_press\":true}"},
            {"key.power", "key", "{\"key\":\"POWER\"}"},
            {"key.long-press-times", "key", "{\"key\":\"CENTER\",\"long_press\":true,\"times\":3}"},
            {"screenshot.launcher", "screenshot", "{}"},
            {"screenshot.png", "screenshot", "{\"format\":\"png\",\"max_side\":640}"},
            {"key.down-screenshot", "key", "{\"key\":\"DOWN\",\"screenshot\":true}"},
            {"launch.netflix-again", "launch", "{\"app\":\"com.netflix.ninja\"}"},
            {"screenshot.netflix", "screenshot", "{}"},
            {"launch.tvplus-again", "launch", "{\"app\":\"Xiaomi TV+\"}"},
            {"screenshot.tvplus", "screenshot", "{}"},
        };
        for (String[] c : calls) {
            // YouTube playing, from a real dump, for the playback wait and the snapshots around it.
            tv.mediaDump = c[0].equals("wait_for.playing") ? MediaDumpTest.dump("media_session.playing") : "";
            dump(handler, out, "call." + c[0], "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"" + c[1] + "\",\"arguments\":" + c[2] + "}}");
        }
        // A player without a MediaSession (the real MovieBoxPro player list), read from the audio players.
        tv.show("prime");
        tv.uids.put("com.amazon.amazonvideo.livingroom", 10091);
        tv.audioDump = MediaDumpTest.dump("audio.players");
        dump(handler, out, "call.wait_for.playing-audio", "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"wait_for\",\"arguments\":{\"condition\":\"playing\"}}}");
        tv.audioDump = "";
        // The server's own screen in front: named, nothing of it listed or captured, actions on it refused.
        tv.ownScreen = "app.androidtv.mcpserver";
        String[][] own = {
            {"snapshot", "{\"screenshot\":true}"},
            {"screenshot", "{}"},
            {"key", "{\"key\":\"CENTER\"}"},
        };
        for (String[] c : own) {
            dump(handler, out, "call." + c[0] + ".own-screen", "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":"
                    + "\"tools/call\",\"params\":{\"name\":\"" + c[0] + "\",\"arguments\":" + c[1] + "}}");
        }
        tv.ownScreen = null;
        tv.adb.status =new LocalAdb.Status(LocalAdb.WAITING_FOR_USER, "prompt");
        dump(handler, out, "call.key.waiting-for-user", "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"key\",\"arguments\":{\"key\":\"UP\"}}}");
        dump(handler, out, "call.screenshot.waiting-for-user", "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":"
                + "\"tools/call\",\"params\":{\"name\":\"screenshot\",\"arguments\":{}}}");
        tv.adb.status = new LocalAdb.Status(LocalAdb.CONNECTED, "connected");
        tv.adb.failure = new app.androidtv.mcpserver.core.legacy.adb.AdbException("timed out", true, true);
        dump(handler, out, "call.key.timeout", "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"key\",\"arguments\":{\"key\":\"UP\"}}}");
        tv.adb.failure = null;
        tv.accessibility = false;
        for (String name : new String[] {"snapshot", "info", "back", "list_apps"}) {
            dump(handler, out, "call." + name + ".accessibility-off", "{\"jsonrpc\":\"2.0\",\"id\":6,"
                    + "\"method\":\"tools/call\",\"params\":{\"name\":\"" + name + "\",\"arguments\":{}}}");
        }

        // Stage 3b: tv_focus / tv_select and the safety floor on the fake Google TV home screen (epoch 1: tabs
        // [1]-[3], Favorite Apps [4]-[8] with "Buy Movie" [7], Recently Added [9]-[14], Trending [15]-[18]).
        GridTv g = new GridTv();
        McpHttpHandler gh = new McpHttpHandler(RealContract.server(g, g.adb), new BearerAuth(() -> Fixtures.TOKEN));
        String[][] grid = {
            {"snapshot.grid", "snapshot", "{}"},
            {"focus.predicted", "focus", "{\"ref\":7,\"epoch\":1}"},
            {"focus.target-stale", "focus", "{\"ref\":4,\"epoch\":99}"},
            {"focus.target-not-found", "focus", "{\"ref\":999}"},
            {"select.needs-confirmation", "select", "{\"ref\":7,\"epoch\":1}"},
            {"select.confirmed", "select", "{\"ref\":7,\"epoch\":1,\"confirmed\":true}"},
            {"select.reused-confirmation", "select", "{\"ref\":7,\"epoch\":1,\"confirmed\":true}"},
            {"key.needs-confirmation", "key", "{\"key\":\"CENTER\"}"},
            {"key.confirmed", "key", "{\"key\":\"CENTER\",\"confirmed\":true}"},
            {"select.shahid", "select", "{\"ref\":6,\"epoch\":1,\"screenshot\":true}"},
            {"select.focused", "select", "{}"},
            {"focus.apps-tab", "focus", "{\"ref\":3}"},
            {"focus.home-tab", "focus", "{\"ref\":1}"},
            {"select.ask-again", "select", "{\"ref\":7,\"epoch\":1}"},
        };
        for (String[] c : grid) {
            dump(gh, out, "call." + c[0], "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"" + c[1] + "\",\"arguments\":" + c[2] + "}}");
        }
        g.rows().get(0).labels[3] = "Buy Movie HD"; // the approved element was replaced
        dump(gh, out, "call.select.target-stale", "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"select\",\"arguments\":{\"ref\":7,\"confirmed\":true}}}");
        g.focusOn("Netflix");
        g.walls.add("DOWN@1");
        dump(gh, out, "call.focus.focus-failed", "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"focus\",\"arguments\":{\"ref\":10}}}");
        // Contract 0.2.0: tv_key sequences on a fresh home screen (focus on the Home tab).
        GridTv sq = new GridTv();
        McpHttpHandler sh = new McpHttpHandler(RealContract.server(sq, sq.adb), new BearerAuth(() -> Fixtures.TOKEN));
        String[][] seq = {
            {"key.sequence", "key", "{\"keys\":[\"DOWN\",\"RIGHT\"]}"},
            {"key.sequence-needs-confirmation", "key", "{\"keys\":[\"RIGHT\",\"RIGHT\",\"CENTER\"]}"},
            {"key.sequence-confirmed", "key", "{\"key\":\"CENTER\",\"confirmed\":true}"},
            {"key.sequence-center-first", "key", "{\"keys\":[\"CENTER\",\"DOWN\"]}"},
            {"key.sequence-with-times", "key", "{\"keys\":[\"DOWN\"],\"times\":2}"},
        };
        for (String[] c : seq) {
            dump(sh, out, "call." + c[0], "{\"jsonrpc\":\"2.0\",\"id\":10,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"" + c[1] + "\",\"arguments\":" + c[2] + "}}");
        }
        // Stage 4: tv_media on the fake TV with the shell helper, replaying real YouTube media_session dumps.
        FakeTv mt = new FakeTv();
        FakeLocalAdb.FakePipe helper = new FakeLocalAdb.FakePipe("ready\n");
        helper.reply = line -> {
            if (line.contains(" pause ")) mt.mediaDump = MediaDumpTest.dump("media_session.paused");
            if (line.contains(" play ")) mt.mediaDump = MediaDumpTest.dump("media_session.playing");
            return "ok\n";
        };
        mt.adb.pipes = sv -> helper;
        LegacyPlatform.Parts ml = Platforms.parts(mt.adb, null);
        ml.keyServerApk = "/data/app/app.androidtv.mcpserver/base.apk";
        McpHttpHandler mh = new McpHttpHandler(RealContract.server(mt, Platforms.legacy(null, ml)),
                new BearerAuth(() -> Fixtures.TOKEN));
        mt.mediaDump = MediaDumpTest.dump("media_session.playing");
        String[][] media = {
            {"media.pause-session", "media", "{\"action\":\"pause\"}"},
            {"media.play-session", "media", "{\"action\":\"play\"}"},
            {"media.seek-session", "media", "{\"action\":\"seek_relative\",\"seconds\":-30}"},
            {"media.seek-without-seconds", "media", "{\"action\":\"seek_to\"}"},
        };
        for (String[] c : media) {
            dump(mh, out, "call." + c[0], "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"" + c[1] + "\",\"arguments\":" + c[2] + "}}");
        }
        mt.mediaDump = MediaDumpTest.dump("media_session.idle");
        dump(mh, out, "call.media.seek-no-session", "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"media\",\"arguments\":{\"action\":\"seek_to\",\"seconds\":60}}}");
        tv.accessibility = true; // no session and no helper: a media key
        dump(handler, out, "call.media.play-key", "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"media\",\"arguments\":{\"action\":\"play\"}}}");

        tv.audioDump = MediaDumpTest.dump("audio.speaker");
        String[][] vol = {
            {"volume.up", "{\"action\":\"up\"}"},
            {"volume.set", "{\"action\":\"set\",\"level\":20}"},
            {"volume.set-without-level", "{\"action\":\"set\"}"},
        };
        for (String[] c : vol) {
            dump(handler, out, "call." + c[0], "{\"jsonrpc\":\"2.0\",\"id\":12,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"volume\",\"arguments\":" + c[1] + "}}");
        }

        // tv_type on a fake search screen (FieldTv): set_text, append, the IME rung with Arabic, password/PIN
        // refusal, and a risky submit.
        FieldTv ft = new FieldTv();
        ft.nameHint = "Promo code to subscribe";
        McpHttpHandler th = new McpHttpHandler(RealContract.server(ft, ft.adb), new BearerAuth(() -> Fixtures.TOKEN));
        String[][] typing = {
            {"snapshot.fields", "snapshot", "{}"},
            {"type.set-text", "type", "{\"text\":\"lofi\",\"ref\":1,\"epoch\":1}"},
            {"type.append", "type", "{\"text\":\" beats\",\"ref\":1,\"epoch\":1,\"mode\":\"append\"}"},
            {"type.policy-blocked", "type", "{\"text\":\"hunter2\",\"ref\":3,\"epoch\":1}"},
            {"type.not-a-field", "type", "{\"text\":\"x\",\"ref\":4,\"epoch\":1}"},
            {"type.submit-needs-confirmation", "type", "{\"text\":\"ABC\",\"ref\":2,\"epoch\":1,\"submit\":true}"},
            {"type.submit-confirmed", "type", "{\"text\":\"ABC\",\"ref\":2,\"epoch\":1,\"submit\":true,\"confirmed\":true}"},
            {"info.with-ime", "info", "{}"},
        };
        for (String[] c : typing) {
            dump(th, out, "call." + c[0], "{\"jsonrpc\":\"2.0\",\"id\":13,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"" + c[1] + "\",\"arguments\":" + c[2] + "}}");
        }
        ft.ignoreSetText = true;
        dump(th, out, "call.type.ime-arabic", "{\"jsonrpc\":\"2.0\",\"id\":13,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"type\",\"arguments\":{\"text\":\"موسيقى هادئة\",\"ref\":1,\"epoch\":1}}}");
        if (!FieldTv.LATIN.equals(ft.defaultIme)) throw new IllegalStateException("IME not restored");
        System.out.println("ContractDump: wrote " + out.list().length + " responses to " + out);
    }

    private static byte[] dump(McpHttpHandler handler, File dir, String name, String body) throws Exception {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        headers.put("authorization", new ArrayList<>(Arrays.asList("Bearer " + Fixtures.TOKEN)));
        headers.put("mcp-protocol-version", new ArrayList<>(Arrays.asList("2025-06-18")));
        HttpResponse r = handler.handle(new HttpRequest("POST", "/mcp", "HTTP/1.1", headers,
                body.getBytes(StandardCharsets.UTF_8)));
        if (r.status != 200) throw new IllegalStateException(name + ": HTTP " + r.status);
        Files.write(new File(dir, name + ".json").toPath(), r.body);
        return r.body;
    }
}
