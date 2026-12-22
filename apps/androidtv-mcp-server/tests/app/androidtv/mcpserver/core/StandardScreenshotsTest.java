package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import app.androidtv.mcpserver.core.legacy.LocalAdb;

/** Screenshots through the accessibility service (Android 11+), USB debugging off, over the tools. */
public class StandardScreenshotsTest {
    private final FakeTv tv = new FakeTv();
    private final FakeInput input = new FakeInput();
    private final McpServer server;

    public StandardScreenshotsTest() throws Exception {
        tv.adb.status = new LocalAdb.Status(LocalAdb.UNAVAILABLE, "off");
        input.sdk = 31;
        server = RealContract.server(tv, Platforms.legacy(input, Platforms.parts(tv.adb, tv.codec)));
    }

    private Map<String, Object> call(String name, String args) {
        return call(server, name, args);
    }

    private static Map<String, Object> call(McpServer server, String name, String args) {
        return map(server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{" + T.DATA + "\"name\":\""
                + name + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8)).body.get("result"));
    }

    private static Map<String, Object> sc(Map<String, Object> r) {
        return map(r.get("structuredContent"));
    }

    private static Object status(Map<String, Object> r) {
        T.check(!r.containsKey("isError"), "success: " + r);
        return map(sc(r).get("capture")).get("status");
    }

    private Map<String, Object> error() {
        return map(sc(call("screenshot", "{}")).get("error"));
    }

    private static String text(Map<String, Object> r) {
        return (String) map(((List<?>) r.get("content")).get(0)).get("text");
    }

    public void testEveryToolThatShowsPixelsWorks() {
        for (int sdk : new int[] {30, 31, 34}) {
            input.sdk = sdk;
            Map<String, Object> r = call("screenshot", "{}");
            T.eq("ok", status(r));
            T.eq(2, ((List<?>) r.get("content")).size());
            T.eq("ok", status(call("snapshot", "{\"screenshot\":true}")));
            T.eq("ok", status(call("back", "{\"screenshot\":true}")));
            T.eq(true, map(sc(call("info", "{}")).get("capabilities")).get("screenshot"));
        }
        T.eq(0, tv.adb.ran.size());
    }

    public void testBeforeAndroid11ItSaysWhy() throws Exception {
        input.sdk = 29;
        T.eq("permission-missing", error().get("code"));
        T.contains((String) error().get("message"), "before Android 11");
        T.eq("unavailable", status(call("snapshot", "{\"screenshot\":true}")));
        McpServer standard = RealContract.server(tv, Platforms.standard(input));
        T.contains(text(call(standard, "snapshot", "{\"screenshot\":true}")), "it needs Android 11 or newer");
        T.eq("action-unsupported", map(sc(call(standard, "screenshot", "{}")).get("error")).get("code"));
        T.eq(0, input.screenshots);
    }

    /** Like Android: a request is refused until interval ms after the last one it took. */
    private void limitedTo(long interval) {
        long[] last = {-interval};
        input.screen = () -> {
            if (tv.now - last[0] <= interval) return FakeInput.fails(InputBackend.SCREENSHOT_TOO_SOON);
            last[0] = tv.now;
            return FakeInput.shows(false);
        };
    }

    public void testRequestsInARowWaitForTheirTurn() {
        for (long interval : new long[] {333, 1000}) {
            limitedTo(interval);
            T.eq("ok", status(call("screenshot", "{}")));
            long start = tv.now;
            for (int i = 0; i < 3; i++) T.eq("ok", status(call("screenshot", "{}")));
            long took = tv.now - start;
            T.check(took > 3 * interval && took <= 3 * (interval + StandardScreenshots.RETRY_MS), "took " + took);
        }
    }

    public void testOpaqueAppsSettleOnPixelsAtTheLimitedRate() {
        tv.show("youtube");
        for (long interval : new long[] {333, 1000}) {
            long[] last = {-interval};
            long loadedAt = tv.now + 3000;
            input.screen = () -> {
                if (tv.now - last[0] <= interval) return FakeInput.fails(InputBackend.SCREENSHOT_TOO_SOON);
                last[0] = tv.now;
                if (tv.now >= loadedAt) return FakeInput.shows(false);
                byte[] raw = FakeCodec.raw(192, 108, true); // a blank page that keeps changing
                ScreenCapture.Frame f = FakeCodec.frame(raw);
                Arrays.fill(raw, f.offset, raw.length, (byte) (tv.now / 10 % 200));
                return CompletableFuture.completedFuture(f);
            };
            Map<String, Object> r = call("wait_for", "{\"condition\":\"settled\"}");
            T.eq(true, sc(r).get("met"));
            T.check(tv.now >= loadedAt + 600 && tv.now < loadedAt + 600 + 3 * interval, "settled "
                    + (tv.now - loadedAt) + " ms after the page was drawn");
        }
    }

    /** The screen changes as a whole for movingMs from now, then stays; 100 ms per screenshot. */
    private void movesFor(long movingMs) {
        long until = tv.now + movingMs;
        input.screen = () -> {
            tv.now += 100;
            if (tv.now >= until) return FakeInput.shows(false);
            byte[] raw = FakeCodec.raw(192, 108, true);
            ScreenCapture.Frame f = FakeCodec.frame(raw);
            Arrays.fill(raw, f.offset, raw.length, (byte) (tv.now / 10 % 200));
            return CompletableFuture.completedFuture(f);
        };
    }

    private static final String RESULTS = "{\"uri\":\"https://www.youtube.com/results?search_query=lofi\"}";

    public void testAudioOfAnUnknownAppDoesNotHideAPageThatIsStillLoading() {
        input.audioPlaying = true;
        movesFor(3000);
        long start = tv.now;
        T.eq(true, map(sc(call("open_link", RESULTS)).get("change")).get("settled"));
        T.check(tv.now - start >= 3000, "waited for the page: " + (tv.now - start));
        movesFor(3000);
        start = tv.now;
        T.eq(true, sc(call("wait_for", "{\"condition\":\"settled\"}")).get("met"));
        T.check(tv.now - start >= 3000, "waited for the page: " + (tv.now - start));
    }

    public void testAudioOfAnUnknownAppOverAStillScreenCostsNothingExtra() {
        tv.show("youtube");
        long[] took = new long[2];
        for (int i = 0; i < 2; i++) {
            input.audioPlaying = i == 1;
            movesFor(0);
            long start = tv.now;
            T.eq(true, sc(call("wait_for", "{\"condition\":\"settled\"}")).get("met"));
            took[i] = tv.now - start;
        }
        T.eq(took[0], took[1]);
    }

    public void testAVideoOfAnUnknownAppIsWatchedOnlyBriefly() {
        input.audioPlaying = true;
        movesFor(Long.MAX_VALUE / 2);
        long start = tv.now;
        T.eq(false, map(sc(call("open_link", RESULTS)).get("change")).get("settled"));
        long most = TvState.STILL_MAX_MS + 1500;
        T.check(tv.now - start < most, "took " + (tv.now - start));
        start = tv.now;
        Map<String, Object> e = map(sc(call("wait_for", "{\"condition\":\"settled\",\"timeout_s\":30}")).get("error"));
        T.eq("timeout", e.get("code"));
        T.contains((String) e.get("message"), "had not settled after 6 s");
        T.check(tv.now - start < most, "took " + (tv.now - start));
    }

    public void testNoAnswerIsATimeoutAndNeverAHang() {
        input.screen = CompletableFuture::new;
        long start = tv.now;
        Map<String, Object> e = error();
        T.eq("timeout", e.get("code"));
        T.eq(true, e.get("retryable"));
        T.check(tv.now - start < StandardScreenshots.TIMEOUT_MS + 100, "bounded");
        Map<String, Object> r = call("snapshot", "{\"screenshot\":true}");
        T.eq("unavailable", status(r));
        T.contains(text(r), "the capture failed");
        input.screen = () -> FakeInput.fails(InputBackend.SCREENSHOT_TOO_SOON);
        T.eq("timeout", error().get("code"));
    }

    public void testEveryErrorCodeHasAnAnswer() {
        for (int code : new int[] {1, 4, 5, 99}) { // internal, invalid display, invalid window, unknown
            input.screen = () -> FakeInput.fails(code);
            T.eq("internal", error().get("code"));
            T.contains((String) error().get("message"), "Retry once");
        }
        input.screen = () -> FakeInput.fails(InputBackend.SCREENSHOT_NO_ACCESS);
        T.eq("permission-missing", error().get("code"));
        T.eq("accessibility", map(error().get("details")).get("permission"));
        input.screen = () -> {
            CompletableFuture<ScreenCapture.Frame> f = new CompletableFuture<>();
            f.completeExceptionally(new IllegalStateException("no buffer"));
            return f;
        };
        T.eq("internal", error().get("code"));
    }

    public void testSecureWindowsStayProtected() {
        input.screen = () -> FakeInput.shows(true); // how Android draws them for this API
        Map<String, Object> r = call("screenshot", "{}");
        T.eq("black", status(r));
        T.eq(1, ((List<?>) r.get("content")).size());
        T.contains(text(r), "a protected app");
        tv.show("youtube");
        input.screen = () -> FakeInput.fails(InputBackend.SCREENSHOT_SECURE);
        Map<String, Object> e = error();
        T.eq("capture-blocked", e.get("code"));
        T.check(!((String) e.get("message")).contains("tv_key"), "no arrows here: " + e);
    }

    public void testTheServersOwnScreenIsNeverCaptured() {
        tv.ownScreen = "app.androidtv.mcpserver";
        T.eq("capture-blocked", error().get("code"));
        T.eq("blocked", status(call("snapshot", "{\"screenshot\":true}")));
        T.eq(0, input.screenshots);
    }

    public void testAccessibilityOff() {
        tv.accessibility = false;
        T.eq("permission-missing", error().get("code"));
        T.eq("accessibility", map(error().get("details")).get("permission"));
        T.eq(false, map(sc(call("info", "{}")).get("capabilities")).get("screenshot"));
    }

    public void testAccessibilityTurnedOffMidCaptureEndsItAtOnce() {
        input.screen = () -> {
            tv.accessibility = false;
            return new CompletableFuture<>();
        };
        long start = tv.now;
        T.eq("accessibility", map(error().get("details")).get("permission"));
        T.check(tv.now - start < 100, "at once");
    }

    public void testCancellationEndsTheWait() {
        String cancel = "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\",\"params\":{\"requestId\":1}}";
        input.screen = () -> {
            server.handle(cancel.getBytes(StandardCharsets.UTF_8));
            return new CompletableFuture<>();
        };
        long start = tv.now;
        T.eq("cancelled", error().get("code"));
        T.check(tv.now - start < 100, "at once");
        tv.show("youtube");
        T.eq("cancelled", map(sc(call("wait_for", "{\"condition\":\"settled\"}")).get("error")).get("code"));
    }
}
