package app.androidtv.mcpserver.core.legacy;

import java.io.IOException;

import app.androidtv.mcpserver.core.ScreenCapture;
import app.androidtv.mcpserver.core.ScreenCapture.Codec;
import app.androidtv.mcpserver.core.ScreenCapture.Frame;
import app.androidtv.mcpserver.core.ScreenCapture.Shot;
import app.androidtv.mcpserver.core.ScreenStill;
import app.androidtv.mcpserver.core.Screenshots;

/**
 * Screenshots over the local ADB link (protocol/README.md section 7.3). Raw {@code screencap} (about 0.3 s on
 * the MiTV) instead of {@code screencap -p} (about 2 s: the TV encodes a 1080p PNG), with the PNG path as a
 * fallback. This TV prints debug lines on stdout before the image, so both parsers skip a text prefix.
 */
final class Screencap implements Screenshots {
    static final long TIMEOUT_MS = 10_000;
    static final int MAX_BYTES = 64 * 1024 * 1024;
    static final int JPEG_QUALITY = 70;

    private final LocalAdb adb;
    private final Codec codec;

    Screencap(LocalAdb adb, Codec codec) {
        this.adb = adb;
        this.codec = codec;
    }

    @Override
    public boolean available() {
        return adb.status().connected();
    }

    /** Takes a screenshot. Throws {@link LocalAdb.NotConnected} or other IO failures of the link. */
    @Override
    public Shot take(int maxSide, boolean png) throws IOException {
        long t0 = System.nanoTime();
        byte[] raw = adb.run("exec:screencap", TIMEOUT_MS, MAX_BYTES);
        Frame f = parseRaw(raw);
        if (f == null) {
            // Unknown raw layout: ask for a PNG instead (slow on this TV, but always parseable).
            byte[] p = raw.length == 0 ? raw : adb.run("exec:screencap -p", TIMEOUT_MS, MAX_BYTES);
            int start = pngStart(p);
            f = start < 0 ? null : codec.decodePng(p, start, p.length - start);
        }
        long captureMs = (System.nanoTime() - t0) / 1_000_000L;
        if (f == null) return new Shot("blocked", null, 0, 0, null, captureMs, captureMs);
        if (ScreenCapture.isBlack(f)) return new Shot("black", null, 0, 0, null, captureMs, (System.nanoTime() - t0) / 1_000_000L);
        int[] size = ScreenCapture.scaledSize(f.width, f.height, maxSide);
        int[] argb = ScreenCapture.downscale(f, size[0], size[1]);
        byte[] data = codec.encode(argb, size[0], size[1], png, JPEG_QUALITY);
        return new Shot("ok", png ? "image/png" : "image/jpeg", size[0], size[1], data, captureMs,
                (System.nanoTime() - t0) / 1_000_000L);
    }

    /**
     * A cheap fingerprint of the screen for {@link ScreenStill}: mean luma of each cell of a 64x36 grid (raw
     * capture only, no encoding). Null when the screen cannot be seen: no frame (secure window, unknown raw
     * layout; the PNG fallback is too slow for polling). A black frame is a frame: apps show one while they
     * start, and a black video overlay simply stays the same. Throws only for link failures.
     */
    @Override
    public int[] signature() throws IOException {
        Frame f = parseRaw(adb.run("exec:screencap", TIMEOUT_MS, MAX_BYTES));
        if (f == null) return null;
        return ScreenCapture.lumaGrid(f, ScreenCapture.GRID_W, ScreenCapture.GRID_H, 2);
    }

    /** Index of the PNG signature (after any debug text the TV printed first), or -1. */
    static int pngStart(byte[] b) {
        for (int i = 0; i + 8 <= b.length && i < 64 * 1024; i++) {
            if ((b[i] & 0xff) == 0x89 && b[i + 1] == 'P' && b[i + 2] == 'N' && b[i + 3] == 'G'
                    && b[i + 4] == '\r' && b[i + 5] == '\n') {
                return i;
            }
        }
        return -1;
    }

    /**
     * Raw {@code screencap} output: little-endian width, height, pixel format, plus (Android 9+) a data space,
     * then width*height*4 bytes. Debug lines may come first, so the header is searched at the start and after
     * each newline in the first 4 KiB, and accepted only if the sizes add up exactly. Formats 1 (RGBA_8888),
     * 2 (RGBX_8888) and 5 (BGRA_8888); anything else returns null.
     */
    static Frame parseRaw(byte[] b) {
        int limit = Math.min(b.length - 12, 4096);
        for (int off = 0; off <= limit; off++) {
            if (off > 0 && b[off - 1] != '\n') continue;
            int w = le(b, off);
            int h = le(b, off + 4);
            int format = le(b, off + 8);
            if (w <= 0 || h <= 0 || w > 8192 || h > 8192) continue;
            if (format != 1 && format != 2 && format != 5) continue;
            long pixels = (long) w * h * 4;
            for (int header : new int[] {16, 12}) {
                if ((long) b.length - off - header == pixels) return new Frame(b, off + header, w, h, format == 5);
            }
        }
        return null;
    }

    private static int le(byte[] b, int i) {
        return (b[i] & 0xff) | (b[i + 1] & 0xff) << 8 | (b[i + 2] & 0xff) << 16 | (b[i + 3] & 0xff) << 24;
    }
}
