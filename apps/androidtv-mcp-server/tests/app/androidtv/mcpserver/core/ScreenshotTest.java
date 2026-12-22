package app.androidtv.mcpserver.core;

import static app.androidtv.mcpserver.core.Fixtures.map;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import app.androidtv.mcpserver.core.legacy.LocalAdb;

/** Raw screencap parsing, black detection, scaling, and tv_screenshot / screenshot: true on the fake TV. */
public class ScreenshotTest {
    private final FakeTv tv = new FakeTv();
    private final McpServer server;

    public ScreenshotTest() throws Exception {
        server = RealContract.server(tv);
    }

    private Map<String, Object> call(String name, String args) {
        McpServer.Reply r = server.handle(("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\""
                + name + "\",\"arguments\":" + args + "}}").getBytes(StandardCharsets.UTF_8));
        T.eq(200, r.httpStatus);
        return map(r.body.get("result"));
    }

    private static Map<String, Object> sc(Map<String, Object> r) {
        return map(r.get("structuredContent"));
    }

    private static List<?> content(Map<String, Object> r) {
        return (List<?>) r.get("content");
    }

    public void testParseRawSkipsTheDebugPrefix() {
        byte[] raw = FakeCodec.raw(40, 20, false);
        ScreenCapture.Frame f = ScreenCapture.parseRaw(raw);
        T.check(f != null, "parsed");
        T.eq(40, f.width);
        T.eq(20, f.height);
        T.eq(raw.length - 40 * 20 * 4, f.offset);
        T.check(!f.bgra, "RGBA");
    }

    public void testParseRawTwelveByteHeaderAndBgra() {
        ByteBuffer b = ByteBuffer.allocate(12 + 4 * 4 * 3).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(4).putInt(3).putInt(5);
        ScreenCapture.Frame f = ScreenCapture.parseRaw(b.array());
        T.eq(12, f.offset);
        T.check(f.bgra, "format 5 is BGRA");
    }

    public void testParseRawRejectsWhatDoesNotAddUp() {
        T.eq(null, ScreenCapture.parseRaw(new byte[0]));
        byte[] raw = FakeCodec.raw(40, 20, false);
        T.eq(null, ScreenCapture.parseRaw(java.util.Arrays.copyOf(raw, raw.length - 1)));
        ByteBuffer b = ByteBuffer.allocate(16 + 16).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(2).putInt(2).putInt(4).putInt(0); // RGB_565: unsupported
        T.eq(null, ScreenCapture.parseRaw(b.array()));
    }

    public void testPngStartAfterPrefix() {
        byte[] p = "debug line\n\u0089PNG\r\n\u001a\n....".getBytes(StandardCharsets.ISO_8859_1);
        T.eq(11, ScreenCapture.pngStart(p));
        T.eq(-1, ScreenCapture.pngStart("no image".getBytes(StandardCharsets.US_ASCII)));
    }

    public void testBlackDetection() {
        T.check(ScreenCapture.isBlack(ScreenCapture.parseRaw(FakeCodec.raw(192, 108, true))), "black frame");
        T.check(!ScreenCapture.isBlack(ScreenCapture.parseRaw(FakeCodec.raw(192, 108, false))), "gradient");
        // A dark frame with a small bright logo (3% of the samples) is not black.
        byte[] raw = FakeCodec.raw(100, 100, true);
        ScreenCapture.Frame f = ScreenCapture.parseRaw(raw);
        for (int y = 0; y < 18; y++) {
            for (int x = 0; x < 18; x++) {
                int i = f.offset + (y * 100 + x) * 4;
                raw[i] = raw[i + 1] = raw[i + 2] = (byte) 200;
            }
        }
        T.check(!ScreenCapture.isBlack(f), "3% bright is not black");
    }

    public void testScaledSizeAndBoxFilter() {
        T.eq("960x540", size(ScreenCapture.scaledSize(1920, 1080, 960)));
        T.eq("640x360", size(ScreenCapture.scaledSize(1920, 1080, 640)));
        T.eq("192x108", size(ScreenCapture.scaledSize(192, 108, 960)));
        // 2x2 box average, alpha forced opaque, BGRA swapped to RGB.
        byte[] px = {10, 20, 30, 0, 30, 40, 50, 0, 50, 60, 70, 0, 70, 80, 90, 0};
        int[] out = ScreenCapture.downscale(new ScreenCapture.Frame(px, 0, 2, 2, false), 1, 1);
        T.eq(0xff28323c, out[0]); // r 40, g 50, b 60
        out = ScreenCapture.downscale(new ScreenCapture.Frame(px, 0, 2, 2, true), 1, 1);
        T.eq(0xff3c3228, out[0]);
    }

    private static String size(int[] s) {
        return s[0] + "x" + s[1];
    }

    public void testScreenshotOfTheLauncher() {
        Map<String, Object> r = call("screenshot", "{}");
        T.check(!r.containsKey("isError"), "success");
        T.eq("{\"status\":\"ok\",\"mime_type\":\"image/jpeg\",\"width\":192,\"height\":108}", Json.write(sc(r).get("capture")));
        T.eq("com.google.android.tvlauncher", sc(r).get("package"));
        T.eq(2, content(r).size());
        Map<String, Object> img = map(content(r).get(1));
        T.eq("image", img.get("type"));
        T.eq("image/jpeg", img.get("mimeType"));
        T.eq((byte) 0xff, Base64.getDecoder().decode((String) img.get("data"))[0]);
        T.eq("exec:screencap", tv.adb.last());
        T.check(!Json.write(sc(r)).contains((String) img.get("data")), "image never in structuredContent");
        // The epoch's perception now says ok.
        T.eq("ok", map(map(sc(call("snapshot", "{}")).get("snapshot")).get("perception")).get("capture"));
    }

    public void testMaxSideAndPng() {
        Map<String, Object> r = call("screenshot", "{\"max_side\":320}");
        T.eq(192L, ((Number) map(sc(r).get("capture")).get("width")).longValue()); // never upscaled
        r = call("screenshot", "{\"format\":\"png\"}");
        T.eq("image/png", map(content(r).get(1)).get("mimeType"));
        T.eq("bad-args", map(sc(call("screenshot", "{\"max_side\":100}")).get("error")).get("code"));
        T.eq("bad-args", map(sc(call("screenshot", "{\"format\":\"gif\"}")).get("error")).get("code"));
    }

    public void testNetflixIsBlockedAndVideoIsBlack() {
        call("launch", "{\"app\":\"com.netflix.ninja\"}");
        Map<String, Object> r = call("screenshot", "{}");
        Map<String, Object> e = map(sc(r).get("error"));
        T.eq("capture-blocked", e.get("code"));
        T.eq(false, e.get("committed"));
        T.eq(1, content(r).size());
        Map<String, Object> perception = map(map(sc(call("snapshot", "{}")).get("snapshot")).get("perception"));
        T.eq("blocked", perception.get("capture"));
        T.contains((String) perception.get("hint"), "screenshots are blocked here");

        call("launch", "{\"app\":\"Xiaomi TV+\"}");
        r = call("screenshot", "{}");
        T.check(!r.containsKey("isError"), "black is not an error");
        T.eq("black", map(sc(r).get("capture")).get("status"));
        T.eq(null, map(sc(r).get("capture")).get("mime_type"));
        T.eq(1, content(r).size());
    }

    public void testActionAndSnapshotScreenshots() {
        Map<String, Object> r = call("key", "{\"key\":\"DOWN\",\"screenshot\":true}");
        T.eq("ok", map(sc(r).get("capture")).get("status"));
        T.eq(2, content(r).size());
        T.contains((String) map(content(r).get(0)).get("text"), "Screenshot: attached, 192x108 image/jpeg.");
        r = call("snapshot", "{\"screenshot\":true,\"max_side\":320}");
        T.eq("ok", map(map(sc(r).get("snapshot")).get("perception")).get("capture"));
        T.eq(2, content(r).size());
        r = call("launch", "{\"app\":\"com.netflix.ninja\",\"screenshot\":true}");
        T.eq("blocked", map(sc(r).get("capture")).get("status"));
        T.eq("blocked", map(map(sc(r).get("snapshot")).get("perception")).get("capture"));
        T.eq(1, content(r).size());
    }

    public void testWithoutTheLinkScreenshotIsPermissionMissing() {
        tv.adb.status = new LocalAdb.Status(LocalAdb.UNAVAILABLE, "nothing listens on the TV's ADB port");
        Map<String, Object> e = map(sc(call("screenshot", "{}")).get("error"));
        T.eq("permission-missing", e.get("code"));
        T.eq("local_adb", map(e.get("details")).get("permission"));
        Map<String, Object> r = call("back", "{\"screenshot\":true}");
        T.eq("unavailable", map(sc(r).get("capture")).get("status"));
    }
}
