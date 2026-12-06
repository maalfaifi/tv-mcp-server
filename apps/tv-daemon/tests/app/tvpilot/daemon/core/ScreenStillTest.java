package app.tvpilot.daemon.core;

import static app.tvpilot.daemon.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Visual settling: luma signatures and the still-screen wait, on scripted frames and the fake TV's clock. */
public class ScreenStillTest {
    private final FakeTv tv = new FakeTv();

    /** Serves the scripted signatures in order (the last one repeats); each grab costs grabMs of fake time. */
    private ScreenStill.Source script(long grabMs, List<int[]> frames, int[] grabs) {
        return () -> {
            tv.now += grabMs;
            int i = Math.min(grabs[0]++, frames.size() - 1);
            return frames.get(i);
        };
    }

    private static int[] sig(int v) {
        int[] s = new int[ScreenCapture.GRID_W * ScreenCapture.GRID_H];
        Arrays.fill(s, 40);
        s[100] = v; // the one cell a spinner occupies
        return s;
    }

    public void testSameToleratesOnlyTinyDeltas() {
        T.check(ScreenStill.same(sig(40), sig(40)), "identical");
        T.check(ScreenStill.same(sig(40), sig(43)), "within delta");
        T.check(!ScreenStill.same(sig(40), sig(60)), "one changed cell");
        T.check(!ScreenStill.same(sig(40), null), "null");
        T.check(!ScreenStill.same(new int[2], new int[3]), "sizes");
    }

    public void testStaticScreenIsStillAfterTwoMatchesAndTheQuietWindow() throws Exception {
        int[] grabs = {0};
        long start = tv.now;
        String r = ScreenStill.await(script(400, Arrays.asList(sig(40)), grabs), tv, 600, start + 10_000);
        T.eq(ScreenStill.STILL, r);
        T.eq(3, grabs[0]);
        T.check(tv.now - start < 1500, "fast on a still screen: " + (tv.now - start));
    }

    public void testQuietWindowCountsEvenWithFastGrabs() throws Exception {
        int[] grabs = {0};
        long start = tv.now;
        T.eq(ScreenStill.STILL, ScreenStill.await(script(10, Arrays.asList(sig(40)), grabs), tv, 600, start + 10_000));
        T.check(tv.now - start >= 600, "waited the quiet window");
    }

    public void testSpinnerThenResultsSettlesOnlyOnceResultsStopChanging() throws Exception {
        List<int[]> frames = new ArrayList<>();
        for (int i = 0; i < 6; i++) frames.add(sig(i % 2 == 0 ? 200 : 40 + i * 30)); // spinner turning
        frames.add(sig(90)); // results drawn
        frames.add(sig(120)); // thumbnails arriving
        frames.add(sig(120));
        int[] grabs = {0};
        long start = tv.now;
        T.eq(ScreenStill.STILL, ScreenStill.await(script(400, frames, grabs), tv, 600, start + 10_000));
        T.eq(10, grabs[0]); // the run starts at frame 8 (index 7) and needs two more matches
    }

    public void testRepeatedSpinnerPhaseIsNotEnough() throws Exception {
        // A spinner that happens to look the same twice, then moves on, must not settle.
        List<int[]> frames = Arrays.asList(sig(200), sig(200), sig(60), sig(200), sig(200), sig(60), sig(200),
                sig(200), sig(60), sig(200), sig(200), sig(60), sig(200), sig(200), sig(60), sig(200), sig(200),
                sig(60), sig(200), sig(200), sig(60), sig(200), sig(200), sig(60), sig(200), sig(200), sig(60));
        int[] grabs = {0};
        long start = tv.now;
        T.eq(ScreenStill.MOVING, ScreenStill.await(script(400, frames, grabs), tv, 600, start + 8000));
        T.check(tv.now - start >= 8000 && tv.now - start < 9000, "bounded by the deadline: " + (tv.now - start));
    }

    public void testSlowDriftIsComparedAgainstTheRunsFirstFrame() throws Exception {
        List<int[]> frames = new ArrayList<>();
        for (int v = 40; v < 120; v += 2) frames.add(sig(v)); // a fade: each step within delta of the last
        int[] grabs = {0};
        long start = tv.now;
        T.eq(ScreenStill.MOVING, ScreenStill.await(script(400, frames, grabs), tv, 600, start + 8000));
    }

    public void testBlindScreens() throws Exception {
        int[] grabs = {0};
        T.eq(ScreenStill.BLIND, ScreenStill.await(script(400, Arrays.asList((int[]) null), grabs), tv, 600,
                tv.now + 5000));
        T.eq(1, grabs[0]);
        int[] later = {0};
        T.eq(ScreenStill.BLIND, ScreenStill.await(script(400, Arrays.asList(sig(40), null), later), tv, 600,
                tv.now + 5000));
    }

    public void testLumaGridSeesAThinSpinnerArc() {
        byte[] raw = FakeCodec.raw(1920, 1080, true);
        ScreenCapture.Frame f = ScreenCapture.parseRaw(raw);
        int[] before = ScreenCapture.lumaGrid(f, ScreenCapture.GRID_W, ScreenCapture.GRID_H, 2);
        // A 4 px wide, 24 px long white arc segment in the middle of the screen.
        for (int y = 530; y < 554; y++) {
            for (int x = 958; x < 962; x++) {
                int i = f.offset + (y * 1920 + x) * 4;
                raw[i] = raw[i + 1] = raw[i + 2] = (byte) 255;
            }
        }
        int[] after = ScreenCapture.lumaGrid(f, ScreenCapture.GRID_W, ScreenCapture.GRID_H, 2);
        T.check(!ScreenStill.same(before, after), "arc seen");
        T.eq(3, before[0]); // near-black frame: luma 3 everywhere
    }

    public void testSignatureOverTheLink() throws Exception {
        ScreenCapture c = new ScreenCapture(tv.adb, tv.codec);
        int[] s = c.signature();
        T.eq(ScreenCapture.GRID_W * ScreenCapture.GRID_H, s.length);
        T.check(ScreenStill.same(s, c.signature()), "a static fake screen is stable");
        tv.show("tvplus_menu"); // live video: black capture
        T.eq(null, c.signature());
        tv.show("netflix"); // secure window: no data
        T.eq(null, c.signature());
    }

    // ------------------------------------------------------------------- settling on the fake TV (YouTube is opaque)

    /** Screencaps on YouTube cost 400 ms; the first spinnerShots show a moving spinner, later ones a still page. */
    private int[] spinner(int spinnerShots) {
        int[] shots = {0};
        Function<String, byte[]> base = tv.adb.output;
        tv.adb.output = service -> {
            if (!service.equals("exec:screencap") || !tv.current.equals("youtube")) return base.apply(service);
            tv.now += 400;
            int n = shots[0]++;
            byte[] raw = FakeCodec.raw(192, 108, false);
            if (n < spinnerShots) {
                ScreenCapture.Frame f = ScreenCapture.parseRaw(raw);
                int x0 = 90 + (n % 4) * 3;
                for (int y = 50; y < 56; y++) {
                    for (int x = x0; x < x0 + 3; x++) {
                        int i = f.offset + (y * 192 + x) * 4;
                        raw[i] = raw[i + 1] = raw[i + 2] = (byte) 255;
                    }
                }
            }
            return raw;
        };
        return shots;
    }

    private Map<String, Object> call(McpServer server, String name, String args) {
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\""
                + name + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8));
        T.eq(200, r.httpStatus);
        return map(r.body.get("result"));
    }

    private static Map<String, Object> sc(Map<String, Object> r) {
        return map(r.get("structuredContent"));
    }

    private long screencaps() {
        return tv.adb.ran.stream().filter(s -> s.startsWith("exec:screencap")).count();
    }

    private static final String RESULTS = "{\"uri\":\"https://www.youtube.com/results?search_query=lofi\"}";

    public void testOpenLinkWaitsForTheSpinnerToStop() throws Exception {
        McpServer server = RealContract.server(tv);
        int[] shots = spinner(6);
        Map<String, Object> change = map(sc(call(server, "tv_open_link", RESULTS)).get("change"));
        T.eq(true, change.get("settled"));
        T.check(shots[0] >= 9, "watched past the spinner: " + shots[0]);
        T.check(((Number) change.get("elapsed_ms")).longValue() >= 6 * 400, "elapsed " + change.get("elapsed_ms"));
    }

    public void testOpenLinkOnAScreenThatNeverStopsIsNotSettled() throws Exception {
        McpServer server = RealContract.server(tv);
        spinner(Integer.MAX_VALUE);
        Map<String, Object> change = map(sc(call(server, "tv_open_link", RESULTS)).get("change"));
        T.eq(false, change.get("settled"));
        long elapsed = ((Number) change.get("elapsed_ms")).longValue();
        T.check(elapsed >= TvState.STILL_MAX_MS && elapsed < AppTools.LAUNCH_MAX_MS + TvState.STILL_MAX_MS,
                "bounded: " + elapsed);
    }

    public void testWaitForSettledWatchesTheScreenOnOpaqueApps() throws Exception {
        McpServer server = RealContract.server(tv);
        tv.show("youtube");
        int[] shots = spinner(8);
        Map<String, Object> w = sc(call(server, "tv_wait_for", "{\"condition\":\"settled\"}"));
        T.eq(true, w.get("met"));
        T.check(((Number) w.get("waited_ms")).longValue() >= 8 * 400, "waited " + w.get("waited_ms"));
        T.check(shots[0] >= 11, "shots " + shots[0]);
    }

    public void testWaitForSettledTimesOutWhileTheScreenMoves() throws Exception {
        McpServer server = RealContract.server(tv);
        tv.show("youtube");
        spinner(Integer.MAX_VALUE);
        long start = tv.now;
        Map<String, Object> r = call(server, "tv_wait_for", "{\"condition\":\"settled\",\"timeout_s\":3}");
        T.eq("timeout", map(sc(r).get("error")).get("code"));
        T.contains((String) map(sc(r).get("error")).get("message"), "still changing");
        T.check(tv.now - start < 5000, "bounded by timeout_s");
    }

    public void testTreeScreensAndPlayingVideoSkipTheScreenWatch() throws Exception {
        McpServer server = RealContract.server(tv);
        spinner(Integer.MAX_VALUE);
        Map<String, Object> w = sc(call(server, "tv_wait_for", "{\"condition\":\"settled\"}")); // launcher: good tree
        T.eq(true, w.get("met"));
        T.check(((Number) w.get("waited_ms")).longValue() < 1000, "launcher stays fast");
        T.eq(0L, screencaps());
        tv.show("youtube");
        tv.mediaDump = MediaDumpTest.dump("media_session.playing"); // video moves forever: the tree decides
        T.eq(true, sc(call(server, "tv_wait_for", "{\"condition\":\"settled\"}")).get("met"));
        T.eq(0L, screencaps());
    }

    public void testBlindAppsSettleOnTheTree() throws Exception {
        McpServer server = RealContract.server(tv);
        Map<String, Object> change = map(sc(call(server, "tv_launch", "{\"app\":\"com.netflix.ninja\"}"))
                .get("change"));
        T.eq(true, change.get("settled"));
        T.eq(1L, screencaps()); // one look: no data, so no watching
    }
}
