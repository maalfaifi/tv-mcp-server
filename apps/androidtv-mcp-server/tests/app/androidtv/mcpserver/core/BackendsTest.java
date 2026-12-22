package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import app.androidtv.mcpserver.core.legacy.ImeSwitch;
import app.androidtv.mcpserver.core.legacy.LocalAdb;
import app.androidtv.mcpserver.core.legacy.MediaDumpTest;

/**
 * The path resolver ({@link Backends}): ADB when the link is connected, else the accessibility path (global
 * actions, focus moves, AudioManager); debug overrides; tools reach each capability only through its interface.
 */
public class BackendsTest {
    /** A fake accessibility/AudioManager backend that logs what it was asked. */
    static final class FakeInput implements InputBackend {
        int sdk = 29;
        boolean accept = true;
        final List<String> calls = new ArrayList<>();
        int index = 5;
        boolean muted;

        @Override public int sdk() { return sdk; }

        @Override
        public boolean globalAction(int action) {
            calls.add("global " + action);
            return accept;
        }

        @Override
        public boolean mediaKey(int keycode) {
            calls.add("media " + keycode);
            return accept;
        }

        @Override
        public AudioDump.Music volume() {
            AudioDump.Music m = new AudioDump.Music();
            m.index = index;
            m.min = 0;
            m.max = 15;
            m.muted = muted;
            return m;
        }

        @Override
        public boolean adjustVolume(int direction) {
            calls.add("adjust " + direction);
            if (direction == ADJUST_RAISE) index = Math.min(15, index + 1);
            if (direction == ADJUST_LOWER) index = Math.max(0, index - 1);
            if (direction == ADJUST_MUTE) muted = true;
            if (direction == ADJUST_UNMUTE) muted = false;
            return accept;
        }

        @Override
        public boolean setVolume(int i) {
            calls.add("set " + i);
            index = i;
            return accept;
        }
    }

    private final FakeTv tv = new FakeTv();
    private final FakeInput input = new FakeInput();
    private final McpServer server;

    public BackendsTest() throws Exception {
        server = ServerFactory.mcpServer(RealContract.bundle(), "0.3.0", RealContract::mitv, tv, local(), Log.NONE);
        Backends.override(Backends.AUTO);
    }

    private ServerFactory.Local local() {
        ServerFactory.Local local = new ServerFactory.Local();
        local.adb = tv.adb;
        local.codec = tv.codec;
        local.input = input;
        return local;
    }

    /** The resolver over the same fakes, with a server keyboard. */
    private Backends paths() {
        return new TvState(tv, local(), new ImeSwitch(tv.adb, "app.androidtv.mcpserver/.android.TvmcpIme")).paths;
    }

    private Map<String, Object> call(String tool, String args) {
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":"
                + "\"" + tool + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8));
        T.eq(200, r.httpStatus);
        return map(r.body.get("result"));
    }

    private static Map<String, Object> ok(Map<String, Object> r) {
        T.check(!r.containsKey("isError"), "success: " + r);
        return map(r.get("structuredContent"));
    }

    private static Map<String, Object> error(Map<String, Object> r) {
        T.eq(true, r.get("isError"));
        return map(map(r.get("structuredContent")).get("error"));
    }

    private static void needsUsbDebugging(Map<String, Object> e) {
        T.eq("permission-missing", e.get("code"));
        T.eq("local_adb", map(e.get("details")).get("permission"));
        T.contains((String) e.get("message"), "needs USB debugging");
    }

    private void adbOff() {
        tv.adb.status = new LocalAdb.Status(LocalAdb.UNAVAILABLE, "nothing listens on the TV's ADB port");
    }

    /** Left, Mid (focused), Right in a row; Below under Mid. */
    private void showRow() {
        UiNode left = SnapshotTest.button("left", "Left", 100, 100, 300, 160);
        UiNode mid = SnapshotTest.button("mid", "Mid", 400, 100, 600, 160);
        mid.focused = true;
        UiNode right = SnapshotTest.button("right", "Right", 700, 100, 900, 160);
        UiNode below = SnapshotTest.button("below", "Below", 400, 300, 600, 360);
        tv.cache.put("row", SnapshotTest.screen("com.example.app", "com.example.app.Main", left, mid, right, below));
        tv.show("row");
    }

    private void showRent() {
        UiNode rent = SnapshotTest.button("rent", "Rent HD $3.99", 100, 100, 600, 160);
        rent.focused = true;
        UiNode trailer = SnapshotTest.button("tr", "Trailer", 700, 100, 1000, 160);
        tv.cache.put("rent", SnapshotTest.screen("com.google.android.videos", "com.google.android.videos.Details",
                rent, trailer));
        tv.show("rent");
    }

    // ---------------------------------------------------------------------------------- ladder selection

    public void testAdbConnectedUsesAdb() {
        ok(call("key", "{\"key\":\"DOWN\"}"));
        T.eq("shell:input keyevent 20", tv.adb.last());
        T.eq(0, input.calls.size());
    }

    public void testAdbDownBackAndHomeAreGlobalActions() {
        adbOff();
        ok(call("key", "{\"key\":\"BACK\"}"));
        ok(call("key", "{\"key\":\"HOME\"}"));
        T.eq(Arrays.asList("global 1", "global 2"), input.calls);
        T.eq(0, tv.adb.ran.size());
    }

    public void testWaitingForUserFallsBackToo() {
        tv.adb.status = new LocalAdb.Status(LocalAdb.WAITING_FOR_USER, "prompt");
        ok(call("key", "{\"key\":\"BACK\"}"));
        T.eq(Arrays.asList("global 1"), input.calls);
    }

    public void testApi33DpadIsGlobalActions() {
        adbOff();
        input.sdk = 33;
        showRow();
        ok(call("key", "{\"keys\":[\"UP\",\"DOWN\",\"LEFT\",\"RIGHT\"]}"));
        ok(call("key", "{\"key\":\"DOWN\",\"times\":2}"));
        ok(call("key", "{\"key\":\"CENTER\"}"));
        T.eq(Arrays.asList("global 16", "global 17", "global 18", "global 19", "global 17", "global 17", "global 20"),
                input.calls);
        T.eq(0, tv.nodeActions.size());
    }

    public void testBelow33ArrowsMoveFocusAlongTheTree() {
        adbOff();
        tv.acceptNodeActions = true;
        showRow();
        ok(call("key", "{\"key\":\"RIGHT\"}"));
        ok(call("key", "{\"key\":\"LEFT\"}"));
        ok(call("key", "{\"key\":\"DOWN\"}"));
        T.eq(Arrays.asList("focus 41 right", "focus 41 left", "focus 41 below"), tv.nodeActions);
        T.eq(0, input.calls.size());
    }

    public void testBelow33CenterClicksTheFocusedElement() {
        adbOff();
        tv.acceptNodeActions = true;
        showRow();
        ok(call("key", "{\"key\":\"CENTER\"}"));
        T.eq(Arrays.asList("click 41 mid"), tv.nodeActions);
    }

    public void testBelow33NoNeighborOrRefusedFocusIsAnError() {
        adbOff();
        tv.acceptNodeActions = true;
        showRow();
        needsUsbDebugging(error(call("key", "{\"key\":\"UP\"}")));
        tv.acceptNodeActions = false;
        Map<String, Object> e = error(call("key", "{\"key\":\"RIGHT\"}"));
        needsUsbDebugging(e);
        T.contains((String) e.get("message"), "refused");
        T.eq(false, e.get("committed"));
    }

    public void testOpaqueTreeIsAnError() {
        adbOff();
        tv.acceptNodeActions = true;
        tv.show("netflix");
        Map<String, Object> e = error(call("key", "{\"key\":\"DOWN\"}"));
        needsUsbDebugging(e);
        T.contains((String) e.get("message"), "no usable accessibility tree");
        T.eq(false, e.get("committed"));
        needsUsbDebugging(error(call("key", "{\"key\":\"CENTER\"}")));
        T.eq(0, tv.nodeActions.size());
    }

    public void testKeysWithoutAnAccessibilityActionAreErrors() {
        adbOff();
        needsUsbDebugging(error(call("key", "{\"key\":\"MENU\"}")));
        needsUsbDebugging(error(call("key", "{\"key\":\"DEL\"}")));
        needsUsbDebugging(error(call("key", "{\"key\":\"BACK\",\"long_press\":true}")));
        T.eq(0, input.calls.size());
    }

    public void testDebugOverrideForcesEitherPath() {
        try {
            T.eq(true, Backends.override(Backends.ACCESSIBILITY));
            ok(call("key", "{\"key\":\"BACK\"}"));
            T.eq(Arrays.asList("global 1"), input.calls);
            T.eq(0, tv.adb.ran.size());
            T.eq(true, Backends.override(Backends.ADB));
            tv.adb.status = new LocalAdb.Status(LocalAdb.WAITING_FOR_USER, "prompt");
            Map<String, Object> e = error(call("key", "{\"key\":\"BACK\"}"));
            T.eq("permission-missing", e.get("code"));
            T.contains((String) e.get("message"), "Allow USB debugging?");
            T.eq(1, input.calls.size());
            T.eq(false, Backends.override("both"));
            T.eq(Backends.ADB, Backends.override());
        } finally {
            Backends.override(Backends.AUTO);
        }
    }

    public void testDpadDecidesHowSelectPresses() {
        T.eq(true, paths().keys().dpad());
        adbOff();
        T.eq(false, paths().keys().dpad()); // API 29: tv_select clicks instead of CENTER
        input.sdk = 33;
        T.eq(true, paths().keys().dpad());
    }

    // ---------------------------------------------------------------------------------- media and volume

    public void testMediaKeysThroughAudioManager() {
        adbOff();
        Map<String, Object> sc = ok(call("media", "{\"cmd\":\"pause\"}"));
        T.eq("key", sc.get("via"));
        ok(call("key", "{\"key\":\"PLAY_PAUSE\"}"));
        T.eq(Arrays.asList("media 127", "media 85"), input.calls);
        needsUsbDebugging(error(call("media", "{\"cmd\":\"seek_relative\",\"seconds\":10}")));
        T.eq(0, tv.adb.ran.size());
    }

    public void testMediaUsesAdbWhenConnected() {
        ok(call("media", "{\"cmd\":\"pause\"}"));
        T.eq(0, input.calls.size());
        T.eq("shell:input keyevent 127", tv.adb.last());
    }

    public void testVolumeThroughAudioManager() {
        adbOff();
        Map<String, Object> v = map(ok(call("volume", "{\"cmd\":\"up\"}")).get("volume"));
        T.eq(Json.obj("level", 40, "muted", false, "controllable", true), v);
        ok(call("volume", "{\"cmd\":\"set\",\"level\":50}"));
        ok(call("volume", "{\"cmd\":\"mute\"}"));
        T.eq(false, map(ok(call("volume", "{\"cmd\":\"unmute\"}")).get("volume")).get("muted"));
        ok(call("key", "{\"key\":\"VOLUME_DOWN\"}"));
        T.eq(Arrays.asList("adjust 1", "set 8", "adjust -100", "adjust 100", "adjust -1"), input.calls);
        T.eq(0, tv.adb.ran.size());
    }

    // ---------------------------------------------------------------------------------- safety floor

    public void testSafetyFloorStillGuardsCenterBelow33() {
        adbOff();
        tv.acceptNodeActions = true;
        showRent();
        Map<String, Object> e = error(call("key", "{\"key\":\"CENTER\"}"));
        T.eq("needs-confirmation", e.get("code"));
        T.eq(0, tv.nodeActions.size());
        ok(call("key", "{\"key\":\"CENTER\",\"confirmed\":true}"));
        T.eq(Arrays.asList("click 41 rent"), tv.nodeActions);
    }

    public void testSafetyFloorStillGuardsCenterOnApi33() {
        adbOff();
        input.sdk = 33;
        showRent();
        T.eq("needs-confirmation", error(call("key", "{\"key\":\"CENTER\"}")).get("code"));
        T.eq("needs-confirmation", error(call("key", "{\"keys\":[\"LEFT\",\"CENTER\"]}")).get("code"));
        T.eq(Arrays.asList("global 18"), input.calls); // LEFT went, CENTER did not
        ok(call("key", "{\"key\":\"CENTER\",\"confirmed\":true}"));
        T.eq(Arrays.asList("global 18", "global 20"), input.calls);
    }

    // ---------------------------------------------------------------------------------- tv_info

    public void testInfoSaysWhichKeyPathIsUsed() {
        adbOff();
        Map<String, Object> r = call("info", "{}");
        Map<String, Object> sc = ok(r);
        T.eq(false, map(sc.get("capabilities")).get("local_adb"));
        String text = (String) map(((List<?>) r.get("content")).get(0)).get("text");
        T.contains(text, "Keys now: accessibility");
        T.contains(text, "arrows move focus along the accessibility tree");
    }

    public void testInfoWhileConnectingReportsTheAccessibilityPath() {
        tv.adb.status = new LocalAdb.Status(LocalAdb.CONNECTING, "connecting");
        Map<String, Object> r = call("info", "{}");
        Map<String, Object> caps = map(ok(r).get("capabilities"));
        T.eq(false, caps.get("local_adb"));
        T.eq(false, caps.get("screenshot"));
        T.eq(false, caps.get("media_session"));
        String text = (String) map(((List<?>) r.get("content")).get(0)).get("text");
        T.contains(text, "Keys now: accessibility");
        tv.adb.status = new LocalAdb.Status(LocalAdb.CONNECTED, "up");
        r = call("info", "{}");
        T.eq(true, map(ok(r).get("capabilities")).get("screenshot"));
        T.contains((String) map(((List<?>) r.get("content")).get(0)).get("text"), "Keys now: local ADB");
    }

    // ---------------------------------------------------------------------------------- the resolver

    private static void adbImpls(Backends p) {
        T.check(p.keys() instanceof Keys.Adb, "keys");
        T.check(p.media() instanceof Media.Adb, "media");
        T.check(p.volume() instanceof Volume.Adb, "volume");
        T.check(p.screenshots() instanceof Screenshots.Adb, "screenshots");
        T.check(p.keyboard() instanceof Keyboard.Adb, "keyboard");
    }

    private static void accessibilityImpls(Backends p) {
        T.check(p.keys() instanceof Keys.Accessibility, "keys");
        T.check(p.media() instanceof Media.Accessibility, "media");
        T.check(p.volume() instanceof Volume.Accessibility, "volume");
        T.check(p.screenshots() instanceof Screenshots.Accessibility, "screenshots");
        T.check(p.keyboard() instanceof Keyboard.Accessibility, "keyboard");
        T.eq(false, p.screenshots().available());
        T.eq(false, p.media().readable());
        T.eq(false, p.keyboard().available());
    }

    public void testConnectedPicksEveryAdbImplementation() {
        Backends p = paths();
        T.eq(true, p.adb());
        adbImpls(p);
    }

    public void testNotConnectedPicksAccessibilityAndKicksAReconnect() {
        Backends p = paths();
        for (String state : new String[] {LocalAdb.UNAVAILABLE, LocalAdb.CONNECTING, LocalAdb.WAITING_FOR_USER,
                LocalAdb.UNAUTHORIZED}) {
            tv.adb.status = new LocalAdb.Status(state, "x");
            int before = tv.adb.connectCalls;
            T.eq(false, p.adb());
            accessibilityImpls(p);
            T.check(tv.adb.connectCalls > before, "reconnect kicked in " + state);
        }
    }

    public void testWithoutALinkTheAccessibilityPathIsTheDefault() {
        ServerFactory.Local local = new ServerFactory.Local();
        local.input = input;
        Backends p = new TvState(tv, local, null).paths;
        T.eq(false, p.adb());
        accessibilityImpls(p);
        T.eq(LocalAdb.UNAVAILABLE, p.status().state);
    }

    public void testOverridesPickThePathWhateverTheLink() {
        Backends p = paths();
        try {
            Backends.override(Backends.ACCESSIBILITY);
            accessibilityImpls(p);
            Backends.override(Backends.ADB);
            adbOff();
            adbImpls(p); // calls then fail with the link's state
            Backends.override(Backends.AUTO);
            accessibilityImpls(p);
        } finally {
            Backends.override(Backends.AUTO);
        }
    }

    public void testThePathFollowsTheLinkAtRuntime() {
        ok(call("key", "{\"key\":\"BACK\"}"));
        T.eq("shell:input keyevent 4", tv.adb.last());
        adbOff();
        ok(call("key", "{\"key\":\"BACK\"}"));
        T.eq(Arrays.asList("global 1"), input.calls);
        tv.adb.status = new LocalAdb.Status(LocalAdb.CONNECTED, "up");
        tv.adb.ran.clear();
        ok(call("key", "{\"key\":\"BACK\"}"));
        T.eq(Arrays.asList("shell:input keyevent 4"), tv.adb.ran);
        T.eq(1, input.calls.size());
    }

    // ---------------------------------------------------------------------------------- tools use the interfaces

    public void testScreenshotGoesThroughScreenshots() {
        adbOff();
        needsUsbDebugging(error(call("screenshot", "{}")));
        Map<String, Object> r = call("back", "{\"screenshot\":true}");
        T.eq("unavailable", map(ok(r).get("capture")).get("status"));
        T.eq(0, tv.adb.ran.size());
        tv.adb.status = new LocalAdb.Status(LocalAdb.CONNECTED, "up");
        ok(call("screenshot", "{}"));
        T.eq("exec:screencap", tv.adb.last());
    }

    public void testWaitForPlaybackGoesThroughMedia() {
        tv.mediaDump = MediaDumpTest.dump("media_session.playing");
        try {
            Backends.override(Backends.ACCESSIBILITY);
            Map<String, Object> e = error(call("wait_for", "{\"condition\":\"playing\"}"));
            T.eq("action-unsupported", e.get("code"));
            T.eq(null, map(ok(call("snapshot", "{}")).get("snapshot")).get("playback"));
            T.eq(0, tv.adb.reads.size()); // the link is up, but this path never reads dumpsys
        } finally {
            Backends.override(Backends.AUTO);
        }
        T.eq(true, ok(call("wait_for", "{\"condition\":\"playing\",\"timeout_s\":2}")).get("met"));
    }

    public void testVolumeGoesThroughVolume() {
        try {
            Backends.override(Backends.ACCESSIBILITY);
            ok(call("volume", "{\"cmd\":\"down\"}"));
            T.eq(Arrays.asList("adjust -1"), input.calls);
            T.eq(0, tv.adb.ran.size());
            T.eq(0, tv.adb.reads.size());
        } finally {
            Backends.override(Backends.AUTO);
        }
        ok(call("volume", "{\"cmd\":\"down\"}"));
        T.eq("shell:input keyevent 25", tv.adb.last());
        T.eq(1, input.calls.size());
    }
}
