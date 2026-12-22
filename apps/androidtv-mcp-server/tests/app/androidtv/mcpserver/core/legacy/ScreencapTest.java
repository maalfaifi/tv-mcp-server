package app.androidtv.mcpserver.core.legacy;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import app.androidtv.mcpserver.core.FakeCodec;
import app.androidtv.mcpserver.core.FakeTv;
import app.androidtv.mcpserver.core.ScreenCapture;
import app.androidtv.mcpserver.core.T;

/** What the TV's screencap command prints, and the settle signature taken from it ({@link Screencap}). */
public class ScreencapTest {
    public void testParseRawSkipsTheDebugPrefix() {
        byte[] raw = FakeCodec.raw(40, 20, false);
        ScreenCapture.Frame f = Screencap.parseRaw(raw);
        T.check(f != null, "parsed");
        T.eq(40, f.width);
        T.eq(20, f.height);
        T.eq(raw.length - 40 * 20 * 4, f.offset);
        T.check(!f.bgra, "RGBA");
    }

    public void testParseRawTwelveByteHeaderAndBgra() {
        ByteBuffer b = ByteBuffer.allocate(12 + 4 * 4 * 3).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(4).putInt(3).putInt(5);
        ScreenCapture.Frame f = Screencap.parseRaw(b.array());
        T.eq(12, f.offset);
        T.check(f.bgra, "format 5 is BGRA");
    }

    public void testParseRawRejectsWhatDoesNotAddUp() {
        T.eq(null, Screencap.parseRaw(new byte[0]));
        byte[] raw = FakeCodec.raw(40, 20, false);
        T.eq(null, Screencap.parseRaw(java.util.Arrays.copyOf(raw, raw.length - 1)));
        ByteBuffer b = ByteBuffer.allocate(16 + 16).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(2).putInt(2).putInt(4).putInt(0); // RGB_565: unsupported
        T.eq(null, Screencap.parseRaw(b.array()));
    }

    public void testPngStartAfterPrefix() {
        byte[] p = "debug line\n\u0089PNG\r\n\u001a\n....".getBytes(StandardCharsets.ISO_8859_1);
        T.eq(11, Screencap.pngStart(p));
        T.eq(-1, Screencap.pngStart("no image".getBytes(StandardCharsets.US_ASCII)));
    }

    public void testSignatureOverTheLink() throws Exception {
        FakeTv tv = new FakeTv();
        Screencap c = new Screencap(tv.adb, tv.codec);
        int[] s = c.signature();
        T.eq(ScreenCapture.GRID_W * ScreenCapture.GRID_H, s.length);
        T.check(Arrays.equals(s, c.signature()), "a static fake screen is stable");
        tv.show("tvplus_menu"); // live video: a black capture is still a frame (apps start on black too)
        int[] black = c.signature();
        T.eq(3, black[0]);
        T.check(!Arrays.equals(s, black), "black differs from the page");
        tv.show("netflix"); // secure window: no data
        T.eq(null, c.signature());
    }
}
