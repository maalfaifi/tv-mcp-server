package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import app.androidtv.mcpserver.core.legacy.MediaDumpTest;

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

    private static final int CELLS = ScreenCapture.GRID_W * ScreenCapture.GRID_H;

    /** A page with content: every other cell at 40, the others at 120 (50% content cells). */
    private static int[] page(int v) {
        int[] s = new int[CELLS];
        for (int i = 0; i < CELLS; i++) s[i] = i % 2 == 0 ? v : v + 80;
        return s;
    }

    /** The page at 40 with a spinner cell at v. */
    private static int[] sig(int v) {
        int[] s = page(40);
        s[100] = v; // the one cell a spinner occupies
        return s;
    }

    /** The page at 40 with the first percent of the cells at v (a looping region of that size). */
    private static int[] region(int percent, int v) {
        int[] s = page(40);
        Arrays.fill(s, 0, CELLS * percent / 100, v);
        return s;
    }

    /** A blank loading screen (every cell at 30) with a spinner cell at v. */
    private static int[] blank(int v) {
        int[] s = new int[CELLS];
        Arrays.fill(s, 30);
        s[100] = v;
        return s;
    }

    public void testSameToleratesOnlyTinyDeltas() {
        T.check(ScreenStill.same(sig(40), sig(40)), "identical");
        T.check(ScreenStill.same(sig(40), sig(43)), "within delta");
        T.check(!ScreenStill.same(sig(40), sig(60)), "one changed cell");
        T.check(!ScreenStill.same(sig(40), null), "null");
        T.check(!ScreenStill.same(new int[2], new int[3]), "sizes");
    }

    public void testStaticScreenIsStillAfterAMatchAndTheQuietWindow() throws Exception {
        int[] grabs = {0};
        long start = tv.now;
        String r = ScreenStill.await(script(400, Arrays.asList(sig(40)), grabs), tv, () -> false, 600, start + 10_000);
        T.eq(ScreenStill.STILL, r);
        T.eq(3, grabs[0]); // 400 ms apart: the second match spans the 600 ms
        T.check(tv.now - start < 1500, "fast on a still screen: " + (tv.now - start));
    }

    public void testQuietWindowCountsEvenWithFastGrabs() throws Exception {
        int[] grabs = {0};
        long start = tv.now;
        T.eq(ScreenStill.STILL, ScreenStill.await(script(10, Arrays.asList(sig(40)), grabs), tv, () -> false, 600, start + 10_000));
        T.check(tv.now - start >= 600, "waited the quiet window");
    }

    public void testSpinnerThenResultsSettlesOnlyOnceResultsStopChanging() throws Exception {
        List<int[]> frames = new ArrayList<>();
        for (int i = 0; i < 5; i++) frames.add(sig(i % 2 == 0 ? 200 : 40 + i * 30)); // 2.2 s of spinner
        frames.add(page(90)); // results drawn
        frames.add(page(120)); // thumbnails arriving
        int[] grabs = {0};
        long start = tv.now;
        T.eq(ScreenStill.STILL, ScreenStill.await(script(400, frames, grabs), tv, () -> false, 600, start + 10_000));
        T.eq(9, grabs[0]); // the still run starts at grab 7 (thumbnails) and needs 600 ms
    }

    public void testAStillPageAfterASmallChangeIsStill() throws Exception {
        // The spinner vanishes and the page stays: still against the new frame, not the first one.
        int[] grabs = {0};
        T.eq(ScreenStill.STILL, ScreenStill.await(script(400, Arrays.asList(sig(200), sig(40)), grabs), tv, () -> false, 600,
                tv.now + 10_000));
        T.eq(4, grabs[0]);
    }

    public void testASmallLoopingRegionSettlesAfterTheSteadyTime() throws Exception {
        // The preview of a live stream on the focused card loops forever (about 8% of the screen).
        List<int[]> frames = new ArrayList<>();
        for (int i = 0; i < 40; i++) frames.add(region(8, 60 + (i % 5) * 20));
        int[] grabs = {0};
        long start = tv.now;
        T.eq(ScreenStill.ANIMATED, ScreenStill.await(script(400, frames, grabs), tv, () -> false, 600, start + 10_000));
        T.check(tv.now - start >= ScreenStill.STEADY_MS && tv.now - start < ScreenStill.STEADY_MS + 1000,
                "steady time: " + (tv.now - start));
    }

    public void testALargeLoopingRegionNeverSettles() throws Exception {
        List<int[]> frames = new ArrayList<>();
        for (int i = 0; i < 40; i++) frames.add(region(30, 60 + (i % 5) * 20)); // a video in a large window
        int[] grabs = {0};
        long start = tv.now;
        T.eq(ScreenStill.MOVING, ScreenStill.await(script(400, frames, grabs), tv, () -> false, 600, start + 8000));
        T.check(tv.now - start >= 8000 && tv.now - start < 9000, "bounded by the deadline: " + (tv.now - start));
    }

    public void testRepeatedSpinnerPhaseIsNotStill() throws Exception {
        // A spinner on its blank loading page that looks the same twice, then moves on, is not still: a sparse
        // screen needs the longer quiet window.
        List<int[]> frames = Arrays.asList(blank(200), blank(200), blank(60), blank(200), blank(200), blank(60),
                page(90));
        int[] grabs = {0};
        long start = tv.now;
        T.eq(ScreenStill.STILL, ScreenStill.await(script(400, frames, grabs), tv, () -> false, 600, start + 8000));
        T.eq(9, grabs[0]); // the results page, plus 600 ms of it
    }

    public void testContentPercent() {
        T.eq(50, ScreenStill.contentPercent(page(40)));
        T.eq(0, ScreenStill.contentPercent(blank(30)));
        T.eq(0, ScreenStill.contentPercent(blank(200))); // one spinner cell rounds to 0%
    }

    /** How long a screen that never changes takes to count as still. */
    private long timeToStill(int[] sig, boolean playing) throws Exception {
        long start = tv.now;
        T.eq(ScreenStill.STILL, ScreenStill.await(script(400, Arrays.asList(sig), new int[1]), tv, () -> playing, 600,
                start + 10_000));
        return tv.now - start;
    }

    public void testTheLessThereIsToSeeTheLongerTheQuiet() throws Exception {
        int[] sparse = blank(30);
        Arrays.fill(sparse, 0, CELLS * 5 / 100, 200); // a header on an empty page
        long page = timeToStill(page(40), false);
        long header = timeToStill(sparse, false);
        long nothing = timeToStill(blank(30), false);
        T.check(page < 1500, "page " + page);
        T.check(header >= ScreenStill.SPARSE_QUIET_MS && header < ScreenStill.SPARSE_QUIET_MS + 1000, "sparse " + header);
        T.check(nothing >= ScreenStill.BLANK_QUIET_MS && nothing < ScreenStill.BLANK_QUIET_MS + 1000, "blank " + nothing);
    }

    public void testAVideoCapturesCannotShowIsNoLoadingScreen() throws Exception {
        // As on the TCL: YouTube's video sits in a hardware overlay, so its captures are black.
        long video = timeToStill(blank(3), true);
        T.check(video >= ScreenStill.SPARSE_QUIET_MS && video < ScreenStill.SPARSE_QUIET_MS + 1000, "video " + video);
    }

    public void testABlackStartIsNotSettledBeforeItsPageShows() throws Exception {
        // As recorded on the TCL: 4.2 s of black, then YouTube's profile picker.
        List<int[]> frames = new ArrayList<>(java.util.Collections.nCopies(10, blank(3)));
        frames.add(page(90));
        int[] grabs = {0};
        T.eq(ScreenStill.STILL, ScreenStill.await(script(400, frames, grabs), tv, () -> false, 600, tv.now + 10_000));
        T.check(grabs[0] > 11, "settled on the page, not on black: " + grabs[0]);
    }

    /** What an action's watch says of a page that is there for pageMs and then black, or black with a spinner. */
    private String pageThenBlack(long pageMs, boolean spinner, long watchMs) throws Exception {
        long start = tv.now;
        int[] n = {0};
        return ScreenStill.await(() -> {
            tv.now += 300;
            if (tv.now - start <= pageMs) return page(40 + 10 * n[0]++); // a splash fading in
            return spinner ? blank(n[0]++ % 2 == 0 ? 200 : 90) : blank(3);
        }, tv, () -> false, TvState.STILL_QUIET_MS, start + watchMs);
    }

    public void testAnAppCapturesCannotShowSettlesByTheDeadline() throws Exception {
        // As Netflix on Android 11+: its splash shows, then every capture is black.
        T.eq(ScreenStill.STILL, pageThenBlack(1500, false, TvState.STILL_MAX_MS));
        T.eq(ScreenStill.STILL, pageThenBlack(3000, false, TvState.STILL_MAX_MS));
    }

    public void testAScreenThatWentBlankJustBeforeTheDeadlineIsNotSettled() throws Exception {
        T.eq(ScreenStill.MOVING, pageThenBlack(4000, false, TvState.STILL_MAX_MS));
    }

    public void testASpinnerOnABlankScreenIsNotBlankAtTheDeadline() throws Exception {
        T.eq(ScreenStill.MOVING, pageThenBlack(1500, true, TvState.STILL_MAX_MS));
        T.eq(ScreenStill.MOVING, pageThenBlack(0, true, TvState.STILL_MAX_MS));
    }

    public void testAShortWatchCannotTellABlankScreenFromASlowStart() throws Exception {
        T.eq(ScreenStill.MOVING, pageThenBlack(0, false, 4000));
    }

    public void testASpinnerOnABlankScreenIsNeverASettledLoop() throws Exception {
        List<int[]> frames = new ArrayList<>();
        for (int i = 0; i < 40; i++) frames.add(blank(i % 2 == 0 ? 200 : 90));
        int[] grabs = {0};
        long start = tv.now;
        T.eq(ScreenStill.MOVING, ScreenStill.await(script(400, frames, grabs), tv, () -> false, 600, start + 8000));
    }

    public void testSlowDriftIsComparedAgainstTheRunsFirstFrame() throws Exception {
        List<int[]> frames = new ArrayList<>();
        for (int v = 40; v < 160; v += 4) frames.add(page(v)); // a fade over the whole screen
        int[] grabs = {0};
        long start = tv.now;
        T.eq(ScreenStill.MOVING, ScreenStill.await(script(400, frames, grabs), tv, () -> false, 600, start + 8000));
    }

    public void testBlindScreens() throws Exception {
        int[] grabs = {0};
        T.eq(ScreenStill.BLIND, ScreenStill.await(script(400, Arrays.asList((int[]) null), grabs), tv, () -> false, 600,
                tv.now + 5000));
        T.eq(1, grabs[0]);
        int[] later = {0};
        T.eq(ScreenStill.BLIND, ScreenStill.await(script(400, Arrays.asList(sig(40), null), later), tv, () -> false, 600,
                tv.now + 5000));
    }

    public void testLumaGridSeesAThinSpinnerArc() {
        byte[] raw = FakeCodec.raw(1920, 1080, true);
        ScreenCapture.Frame f = FakeCodec.frame(raw);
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

    public void testSignatureOfAHalvedFrameIsTheSame() {
        byte[] raw = FakeCodec.raw(1920, 1080, false);
        ScreenCapture.Frame full = FakeCodec.frame(raw);
        int[] argb = ScreenCapture.downscale(full, 960, 540);
        byte[] small = new byte[argb.length * 4];
        for (int i = 0; i < argb.length; i++) {
            small[4 * i] = (byte) (argb[i] >> 16);
            small[4 * i + 1] = (byte) (argb[i] >> 8);
            small[4 * i + 2] = (byte) argb[i];
        }
        ScreenCapture.Frame half = new ScreenCapture.Frame(small, 0, 960, 540, false);
        T.check(ScreenStill.same(ScreenCapture.signature(full), ScreenCapture.signature(half)), "same screen");
        T.eq(ScreenCapture.isBlack(full), ScreenCapture.isBlack(half));
    }

    public void testSignatureIgnoresTheServersOwnGlow() {
        byte[] raw = FakeCodec.raw(1920, 1080, true);
        ScreenCapture.Frame f = FakeCodec.frame(raw);
        int[] before = ScreenCapture.signature(f);
        int depth = 13; // android/EdgeGlow: 1.2% of the short side
        for (int y = 0; y < 1080; y++) {
            for (int x = 0; x < 1920; x++) {
                if (x >= depth && x < 1920 - depth && y >= depth && y < 1080 - depth) continue;
                int i = f.offset + (y * 1920 + x) * 4;
                raw[i] = raw[i + 1] = raw[i + 2] = (byte) 200;
            }
        }
        T.check(ScreenStill.same(before, ScreenCapture.signature(f)), "the glow is no change");
        T.check(ScreenCapture.isBlack(f), "a black screen with the glow is still black");
    }

    // ------------------------------------------------------------------- settling on the fake TV (YouTube is opaque)

    /** Screencaps on YouTube cost 400 ms; the first spinnerShots show a moving spinner, later ones a still results page. */
    private int[] spinner(int spinnerShots) {
        return screen(spinnerShots, false);
    }

    /** Screencaps on YouTube show a full-screen video that never stops. */
    private int[] video() {
        return screen(0, true);
    }

    private int[] screen(int spinnerShots, boolean video) {
        int[] shots = {0};
        Function<String, byte[]> base = tv.adb.output;
        tv.adb.output = service -> {
            if (!service.equals("exec:screencap") || !tv.current.equals("youtube")) return base.apply(service);
            tv.now += 400;
            int n = shots[0]++;
            byte[] raw = FakeCodec.raw(192, 108, false);
            if (video) {
                ScreenCapture.Frame f = FakeCodec.frame(raw);
                for (int i = f.offset; i < raw.length; i += 4) raw[i] = (byte) (n * 40);
            } else if (n < spinnerShots) {
                ScreenCapture.Frame f = FakeCodec.frame(raw);
                int x0 = 90 + (n % 4) * 3;
                for (int y = 50; y < 56; y++) {
                    for (int x = x0; x < x0 + 3; x++) {
                        int i = f.offset + (y * 192 + x) * 4;
                        raw[i] = raw[i + 1] = raw[i + 2] = (byte) 255;
                    }
                }
            } else {
                // The results page replaces the spinner page.
                ScreenCapture.Frame f = FakeCodec.frame(raw);
                for (int i = f.offset + 2; i < raw.length; i += 4) raw[i] = (byte) 220;
            }
            return raw;
        };
        return shots;
    }

    private Map<String, Object> call(McpServer server, String name, String args) {
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":\""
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
        Map<String, Object> change = map(sc(call(server, "open_link", RESULTS)).get("change"));
        T.eq(true, change.get("settled"));
        T.check(shots[0] >= 8, "watched past the spinner: " + shots[0]);
        T.check(((Number) change.get("elapsed_ms")).longValue() >= 6 * 400, "elapsed " + change.get("elapsed_ms"));
    }

    public void testOpenLinkOnAScreenThatNeverStopsIsNotSettled() throws Exception {
        McpServer server = RealContract.server(tv);
        video();
        Map<String, Object> change = map(sc(call(server, "open_link", RESULTS)).get("change"));
        T.eq(false, change.get("settled"));
        long elapsed = ((Number) change.get("elapsed_ms")).longValue();
        T.check(elapsed >= TvState.STILL_MAX_MS && elapsed < AppTools.LAUNCH_MAX_MS + TvState.STILL_MAX_MS,
                "bounded: " + elapsed);
    }

    public void testWaitForSettledWatchesTheScreenOnOpaqueApps() throws Exception {
        McpServer server = RealContract.server(tv);
        tv.show("youtube");
        int[] shots = spinner(6);
        Map<String, Object> w = sc(call(server, "wait_for", "{\"condition\":\"settled\"}"));
        T.eq(true, w.get("met"));
        T.check(((Number) w.get("waited_ms")).longValue() >= 6 * 400, "waited " + w.get("waited_ms"));
        T.check(shots[0] >= 8, "shots " + shots[0]);
    }

    public void testWaitForSettledAcceptsASmallEndlessLoop() throws Exception {
        McpServer server = RealContract.server(tv);
        tv.show("youtube");
        spinner(Integer.MAX_VALUE);
        Map<String, Object> w = sc(call(server, "wait_for", "{\"condition\":\"settled\"}"));
        T.eq(true, w.get("met"));
        long waited = ((Number) w.get("waited_ms")).longValue();
        T.check(waited >= ScreenStill.STEADY_MS && waited < ScreenStill.STEADY_MS + 2000, "waited " + waited);
    }

    public void testWaitForSettledTimesOutWhileTheScreenMoves() throws Exception {
        McpServer server = RealContract.server(tv);
        tv.show("youtube");
        video();
        long start = tv.now;
        Map<String, Object> r = call(server, "wait_for", "{\"condition\":\"settled\",\"timeout_s\":3}");
        T.eq("timeout", map(sc(r).get("error")).get("code"));
        T.contains((String) map(sc(r).get("error")).get("message"), "had not settled");
        T.check(tv.now - start < 5000, "bounded by timeout_s");
    }

    public void testWaitForSettledOnABlackScreen() throws Exception {
        McpServer server = RealContract.server(tv);
        tv.show("youtube");
        Function<String, byte[]> base = tv.adb.output;
        tv.adb.output = service -> {
            if (!service.equals("exec:screencap")) return base.apply(service);
            tv.now += 400;
            return FakeCodec.raw(192, 108, true);
        };
        Map<String, Object> r = call(server, "wait_for", "{\"condition\":\"settled\",\"timeout_s\":3}");
        T.eq("timeout", map(sc(r).get("error")).get("code")); // too short to tell it from a slow start
        T.eq(true, sc(call(server, "wait_for", "{\"condition\":\"settled\"}")).get("met"));
    }

    public void testTreeScreensSkipTheScreenWatch() throws Exception {
        McpServer server = RealContract.server(tv);
        video();
        Map<String, Object> w = sc(call(server, "wait_for", "{\"condition\":\"settled\"}")); // launcher: good tree
        T.eq(true, w.get("met"));
        T.check(((Number) w.get("waited_ms")).longValue() < 1000, "launcher stays fast");
        T.eq(0L, screencaps());
    }

    public void testAKnownVideoThatNeverStopsCountsAsSettledAfterTheWatch() throws Exception {
        McpServer server = RealContract.server(tv);
        tv.show("youtube");
        tv.mediaDump = MediaDumpTest.dump("media_session.playing");
        video();
        Map<String, Object> w = sc(call(server, "wait_for", "{\"condition\":\"settled\",\"timeout_s\":30}"));
        T.eq(true, w.get("met"));
        long waited = ((Number) w.get("waited_ms")).longValue();
        T.check(waited >= TvState.STILL_MAX_MS && waited < TvState.STILL_MAX_MS + 1500, "waited " + waited);
        T.eq(true, map(sc(call(server, "open_link", RESULTS)).get("change")).get("settled"));
    }

    public void testTheLastPagesSessionDoesNotHideAPageThatIsStillLoading() throws Exception {
        // As on the TCL: results opened from a playing video, whose session still says "playing" for a while.
        McpServer server = RealContract.server(tv);
        tv.mediaDump = MediaDumpTest.dump("media_session.playing");
        int[] shots = spinner(6);
        Map<String, Object> change = map(sc(call(server, "open_link", RESULTS)).get("change"));
        T.eq(true, change.get("settled"));
        T.check(shots[0] >= 8, "watched past the spinner: " + shots[0]);
    }

    public void testAStalePlayingSessionWithoutActionsDoesNotStopTheWatch() throws Exception {
        // As recorded on the MiTV: YouTube's results page with a leftover "playing" session, actions=0.
        McpServer server = RealContract.server(tv);
        tv.show("youtube");
        tv.mediaDump = MediaDumpTest.dump("media_session.playing").replace("actions=379", "actions=0");
        int[] shots = spinner(5);
        Map<String, Object> w = sc(call(server, "wait_for", "{\"condition\":\"settled\"}"));
        T.eq(true, w.get("met"));
        T.check(shots[0] >= 7, "watched: " + shots[0]);
    }

    public void testBlindAppsSettleOnTheTree() throws Exception {
        McpServer server = RealContract.server(tv);
        Map<String, Object> change = map(sc(call(server, "launch", "{\"app\":\"com.netflix.ninja\"}"))
                .get("change"));
        T.eq(true, change.get("settled"));
        T.eq(1L, screencaps()); // one look: no data, so no watching
    }
}
