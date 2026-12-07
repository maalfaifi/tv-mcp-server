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
        dump(handler, out, "call.tv_guide.bad-args", "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"tv_guide\",\"arguments\":{\"x\":1}}}");

        // Stage-2 scenarios on the fake TV replaying real dumps, in order (each starts where the last ended).
        String[][] calls = {
            {"tv_snapshot.screenshot", "tv_snapshot", "{\"screenshot\":true}"},
            {"tv_snapshot.focus", "tv_snapshot", "{\"region\":\"focus\"}"},
            {"tv_snapshot.dialog", "tv_snapshot", "{\"region\":\"dialog\"}"},
            {"tv_snapshot.small", "tv_snapshot", "{\"max_elements\":10}"},
            {"tv_launch.youtube", "tv_launch", "{\"app\":\"YouTube\"}"},
            {"tv_snapshot.youtube", "tv_snapshot", "{}"},
            {"tv_back.to-launcher", "tv_back", "{}"},
            {"tv_launch.netflix", "tv_launch", "{\"app\":\"com.netflix.ninja\",\"screenshot\":true}"},
            {"tv_snapshot.netflix", "tv_snapshot", "{}"},
            {"tv_home.from-netflix", "tv_home", "{}"},
            {"tv_home.again", "tv_home", "{}"},
            {"tv_launch.not-installed", "tv_launch", "{\"app\":\"Tube\"}"},
            {"tv_open_link.youtube-search", "tv_open_link", "{\"uri\":\"https://www.youtube.com/results?search_query=lofi\"}"},
            {"tv_open_link.needs-confirmation", "tv_open_link", "{\"uri\":\"settings:wifi\"}"},
            {"tv_open_link.confirmed", "tv_open_link", "{\"uri\":\"settings:wifi\",\"confirmed\":true}"},
            {"tv_snapshot.settings", "tv_snapshot", "{}"},
            {"tv_launch.tvplus", "tv_launch", "{\"app\":\"Xiaomi TV+\"}"},
            {"tv_wait_for.app", "tv_wait_for", "{\"condition\":\"app\",\"value\":\"com.mitv.tvhome.mitvplus\"}"},
            {"tv_wait_for.text", "tv_wait_for", "{\"condition\":\"text\",\"value\":\"channel list\"}"},
            {"tv_wait_for.timeout", "tv_wait_for", "{\"condition\":\"ime_shown\",\"timeout_s\":1}"},
            {"tv_wait_for.playing", "tv_wait_for", "{\"condition\":\"playing\"}"},
            {"tv_open_link.no-handler", "tv_open_link", "{\"uri\":\"https://example.com/\"}"},
            {"tv_home.before-keys", "tv_home", "{}"},
            {"tv_key.down", "tv_key", "{\"key\":\"DOWN\"}"},
            {"tv_key.right-x2", "tv_key", "{\"key\":\"RIGHT\",\"times\":2}"},
            {"tv_key.long-press", "tv_key", "{\"key\":\"CENTER\",\"long_press\":true}"},
            {"tv_key.power", "tv_key", "{\"key\":\"POWER\"}"},
            {"tv_key.long-press-times", "tv_key", "{\"key\":\"CENTER\",\"long_press\":true,\"times\":3}"},
            {"tv_screenshot.launcher", "tv_screenshot", "{}"},
            {"tv_screenshot.png", "tv_screenshot", "{\"format\":\"png\",\"max_side\":640}"},
            {"tv_key.down-screenshot", "tv_key", "{\"key\":\"DOWN\",\"screenshot\":true}"},
            {"tv_launch.netflix-again", "tv_launch", "{\"app\":\"com.netflix.ninja\"}"},
            {"tv_screenshot.netflix", "tv_screenshot", "{}"},
            {"tv_launch.tvplus-again", "tv_launch", "{\"app\":\"Xiaomi TV+\"}"},
            {"tv_screenshot.tvplus", "tv_screenshot", "{}"},
        };
        for (String[] c : calls) {
            // YouTube playing, from a real dump, for the playback wait and the snapshots around it.
            tv.mediaDump = c[0].equals("tv_wait_for.playing") ? MediaDumpTest.dump("media_session.playing") : "";
            dump(handler, out, "call." + c[0], "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"" + c[1] + "\",\"arguments\":" + c[2] + "}}");
        }
        // A player without a MediaSession (the real MovieBoxPro player list), read from the audio players.
        tv.show("prime");
        tv.uids.put("com.amazon.amazonvideo.livingroom", 10091);
        tv.audioDump = MediaDumpTest.dump("audio.players");
        dump(handler, out, "call.tv_wait_for.playing-audio", "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"tv_wait_for\",\"arguments\":{\"condition\":\"playing\"}}}");
        tv.audioDump = "";
        tv.adb.status = new LocalAdb.Status(LocalAdb.WAITING_FOR_USER, "prompt");
        dump(handler, out, "call.tv_key.waiting-for-user", "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"tv_key\",\"arguments\":{\"key\":\"UP\"}}}");
        dump(handler, out, "call.tv_screenshot.waiting-for-user", "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":"
                + "\"tools/call\",\"params\":{\"name\":\"tv_screenshot\",\"arguments\":{}}}");
        tv.adb.status = new LocalAdb.Status(LocalAdb.CONNECTED, "connected");
        tv.adb.failure = new app.tvpilot.daemon.core.adb.AdbException("timed out", true, true);
        dump(handler, out, "call.tv_key.timeout", "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"tv_key\",\"arguments\":{\"key\":\"UP\"}}}");
        tv.adb.failure = null;
        tv.accessibility = false;
        for (String name : new String[] {"tv_snapshot", "tv_info", "tv_back", "tv_list_apps"}) {
            dump(handler, out, "call." + name + ".accessibility-off", "{\"jsonrpc\":\"2.0\",\"id\":6,"
                    + "\"method\":\"tools/call\",\"params\":{\"name\":\"" + name + "\",\"arguments\":{}}}");
        }

        // Stage 3b: tv_focus / tv_select and the safety floor on the fake Google TV home screen (epoch 1: tabs
        // [1]-[3], Favorite Apps [4]-[8] with "Buy Movie" [7], Recently Added [9]-[14], Trending [15]-[18]).
        GridTv g = new GridTv();
        McpHttpHandler gh = new McpHttpHandler(RealContract.server(g, g.adb), new BearerAuth(() -> Fixtures.TOKEN));
        String[][] grid = {
            {"tv_snapshot.grid", "tv_snapshot", "{}"},
            {"tv_focus.predicted", "tv_focus", "{\"ref\":7,\"epoch\":1}"},
            {"tv_focus.target-stale", "tv_focus", "{\"ref\":4,\"epoch\":99}"},
            {"tv_focus.target-not-found", "tv_focus", "{\"ref\":999}"},
            {"tv_select.needs-confirmation", "tv_select", "{\"ref\":7,\"epoch\":1}"},
            {"tv_select.confirmed", "tv_select", "{\"ref\":7,\"epoch\":1,\"confirmed\":true}"},
            {"tv_select.reused-confirmation", "tv_select", "{\"ref\":7,\"epoch\":1,\"confirmed\":true}"},
            {"tv_key.needs-confirmation", "tv_key", "{\"key\":\"CENTER\"}"},
            {"tv_key.confirmed", "tv_key", "{\"key\":\"CENTER\",\"confirmed\":true}"},
            {"tv_select.shahid", "tv_select", "{\"ref\":6,\"epoch\":1,\"screenshot\":true}"},
            {"tv_select.focused", "tv_select", "{}"},
            {"tv_focus.apps-tab", "tv_focus", "{\"ref\":3}"},
            {"tv_focus.home-tab", "tv_focus", "{\"ref\":1}"},
            {"tv_select.ask-again", "tv_select", "{\"ref\":7,\"epoch\":1}"},
        };
        for (String[] c : grid) {
            dump(gh, out, "call." + c[0], "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"" + c[1] + "\",\"arguments\":" + c[2] + "}}");
        }
        g.rows().get(0).labels[3] = "Buy Movie HD"; // the approved element was replaced
        dump(gh, out, "call.tv_select.target-stale", "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"tv_select\",\"arguments\":{\"ref\":7,\"confirmed\":true}}}");
        g.focusOn("Netflix");
        g.walls.add("DOWN@1");
        dump(gh, out, "call.tv_focus.focus-failed", "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"tv_focus\",\"arguments\":{\"ref\":10}}}");
        // Contract 0.2.0: tv_key sequences on a fresh home screen (focus on the Home tab).
        GridTv sq = new GridTv();
        McpHttpHandler sh = new McpHttpHandler(RealContract.server(sq, sq.adb), new BearerAuth(() -> Fixtures.TOKEN));
        String[][] seq = {
            {"tv_key.sequence", "tv_key", "{\"keys\":[\"DOWN\",\"RIGHT\"]}"},
            {"tv_key.sequence-needs-confirmation", "tv_key", "{\"keys\":[\"RIGHT\",\"RIGHT\",\"CENTER\"]}"},
            {"tv_key.sequence-confirmed", "tv_key", "{\"key\":\"CENTER\",\"confirmed\":true}"},
            {"tv_key.sequence-center-first", "tv_key", "{\"keys\":[\"CENTER\",\"DOWN\"]}"},
            {"tv_key.sequence-with-times", "tv_key", "{\"keys\":[\"DOWN\"],\"times\":2}"},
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
        Daemon.Local ml = new Daemon.Local();
        ml.adb = mt.adb;
        ml.keyServerApk = "/data/app/app.tvpilot.daemon/base.apk";
        McpHttpHandler mh = new McpHttpHandler(Daemon.mcpServer(bundle, "0.2.0", RealContract::mitv, mt, ml, Log.NONE),
                new BearerAuth(() -> Fixtures.TOKEN));
        mt.mediaDump = MediaDumpTest.dump("media_session.playing");
        String[][] media = {
            {"tv_media.pause-session", "tv_media", "{\"cmd\":\"pause\"}"},
            {"tv_media.play-session", "tv_media", "{\"cmd\":\"play\"}"},
            {"tv_media.seek-session", "tv_media", "{\"cmd\":\"seek_relative\",\"seconds\":-30}"},
            {"tv_media.seek-without-seconds", "tv_media", "{\"cmd\":\"seek_to\"}"},
        };
        for (String[] c : media) {
            dump(mh, out, "call." + c[0], "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"" + c[1] + "\",\"arguments\":" + c[2] + "}}");
        }
        mt.mediaDump = MediaDumpTest.dump("media_session.idle");
        dump(mh, out, "call.tv_media.seek-no-session", "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"tv_media\",\"arguments\":{\"cmd\":\"seek_to\",\"seconds\":60}}}");
        tv.accessibility = true; // no session and no helper: a media key
        dump(handler, out, "call.tv_media.play-key", "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"tv_media\",\"arguments\":{\"cmd\":\"play\"}}}");

        tv.audioDump = MediaDumpTest.dump("audio.speaker");
        String[][] vol = {
            {"tv_volume.up", "{\"cmd\":\"up\"}"},
            {"tv_volume.set", "{\"cmd\":\"set\",\"level\":20}"},
            {"tv_volume.set-without-level", "{\"cmd\":\"set\"}"},
        };
        for (String[] c : vol) {
            dump(handler, out, "call." + c[0], "{\"jsonrpc\":\"2.0\",\"id\":12,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"tv_volume\",\"arguments\":" + c[1] + "}}");
        }

        // tv_type on a fake search screen (FieldTv): set_text, append, the IME rung with Arabic, password/PIN
        // refusal, and a risky submit.
        FieldTv ft = new FieldTv();
        ft.nameHint = "Promo code to subscribe";
        McpHttpHandler th = new McpHttpHandler(RealContract.server(ft, ft.adb), new BearerAuth(() -> Fixtures.TOKEN));
        String[][] typing = {
            {"tv_snapshot.fields", "tv_snapshot", "{}"},
            {"tv_type.set-text", "tv_type", "{\"text\":\"lofi\",\"ref\":1,\"epoch\":1}"},
            {"tv_type.append", "tv_type", "{\"text\":\" beats\",\"ref\":1,\"epoch\":1,\"mode\":\"append\"}"},
            {"tv_type.policy-blocked", "tv_type", "{\"text\":\"hunter2\",\"ref\":3,\"epoch\":1}"},
            {"tv_type.not-a-field", "tv_type", "{\"text\":\"x\",\"ref\":4,\"epoch\":1}"},
            {"tv_type.submit-needs-confirmation", "tv_type", "{\"text\":\"ABC\",\"ref\":2,\"epoch\":1,\"submit\":true}"},
            {"tv_type.submit-confirmed", "tv_type", "{\"text\":\"ABC\",\"ref\":2,\"epoch\":1,\"submit\":true,\"confirmed\":true}"},
            {"tv_info.with-ime", "tv_info", "{}"},
        };
        for (String[] c : typing) {
            dump(th, out, "call." + c[0], "{\"jsonrpc\":\"2.0\",\"id\":13,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"" + c[1] + "\",\"arguments\":" + c[2] + "}}");
        }
        ft.ignoreSetText = true;
        dump(th, out, "call.tv_type.ime-arabic", "{\"jsonrpc\":\"2.0\",\"id\":13,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"tv_type\",\"arguments\":{\"text\":\"موسيقى هادئة\",\"ref\":1,\"epoch\":1}}}");
        if (!FieldTv.LATIN.equals(ft.defaultIme)) throw new IllegalStateException("IME not restored");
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
