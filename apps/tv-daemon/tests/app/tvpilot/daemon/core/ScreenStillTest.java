package app.tvpilot.daemon.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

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
}
