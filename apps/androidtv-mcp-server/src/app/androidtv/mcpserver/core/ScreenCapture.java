package app.androidtv.mcpserver.core;

import java.io.IOException;

import app.androidtv.mcpserver.core.legacy.LocalAdb;

/**
 * Screenshots over the local ADB link (protocol/README.md section 7.3). Raw {@code screencap} (about 0.3 s on
 * the MiTV) instead of {@code screencap -p} (about 2 s: the TV encodes a 1080p PNG), with the PNG path as a
 * fallback. This TV prints debug lines on stdout before the image, so both parsers skip a text prefix.
 * Classification: no image data = blocked; at least 98% near-black samples = black (no image is sent);
 * otherwise the frame is box-scaled to max_side and encoded (JPEG ~70 by default) by the platform codec.
 */
public final class ScreenCapture {
    /** Platform image encoding (Android: Bitmap). */
    public interface Codec {
        /** Encodes opaque ARGB pixels as JPEG (quality 0-100) or PNG. */
        byte[] encode(int[] argb, int width, int height, boolean png, int quality) throws IOException;

        /** Decodes PNG bytes to an opaque frame, or null if they are not a readable image. */
        Frame decodePng(byte[] data, int offset, int length) throws IOException;
    }

    /** Pixels in memory: RGBA or BGRA bytes, 4 per pixel, row-major, from offset. */
    public static final class Frame {
        public final byte[] pixels;
        public final int offset;
        public final int width;
        public final int height;
        public final boolean bgra;

        public Frame(byte[] pixels, int offset, int width, int height, boolean bgra) {
            this.pixels = pixels;
            this.offset = offset;
            this.width = width;
            this.height = height;
            this.bgra = bgra;
        }
    }

    /** One capture: status ok (data set), black, blocked or unavailable. */
    public static final class Shot {
        public final String status;
        public final String mimeType;
        public final int width;
        public final int height;
        public final byte[] data;
        /** Time in the screencap command, and in total. */
        public final long captureMs;
        public final long totalMs;

        Shot(String status, String mimeType, int width, int height, byte[] data, long captureMs, long totalMs) {
            this.status = status;
            this.mimeType = mimeType;
            this.width = width;
            this.height = height;
            this.data = data;
            this.captureMs = captureMs;
            this.totalMs = totalMs;
        }

        public static Shot unavailable() {
            return new Shot("unavailable", null, 0, 0, null, 0, 0);
        }

        /** A secure window: no pixels. */
        static Shot blocked() {
            return new Shot("blocked", null, 0, 0, null, 0, 0);
        }

        /** $defs/Capture. */
        public java.util.Map<String, Object> json() {
            boolean ok = "ok".equals(status);
            return Json.obj("status", status, "mime_type", ok ? mimeType : null,
                    "width", ok ? (Object) width : null, "height", ok ? (Object) height : null);
        }
    }

    static final long TIMEOUT_MS = 10_000;
    static final int MAX_BYTES = 64 * 1024 * 1024;
    static final int JPEG_QUALITY = 70;
    /** Luma (0-255) at or below which a sample counts as near-black. */
    static final int DARK_LUMA = 24;
    static final int GRID_W = 64;
    static final int GRID_H = 36;

    private final LocalAdb adb;
    private final Codec codec;

    public ScreenCapture(LocalAdb adb, Codec codec) {
        this.adb = adb;
        this.codec = codec;
    }

    /** Takes a screenshot. Throws {@link LocalAdb.NotConnected} or other IO failures of the link. */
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
        if (isBlack(f)) return new Shot("black", null, 0, 0, null, captureMs, (System.nanoTime() - t0) / 1_000_000L);
        int[] size = scaledSize(f.width, f.height, maxSide);
        int[] argb = downscale(f, size[0], size[1]);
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
    public int[] signature() throws IOException {
        Frame f = parseRaw(adb.run("exec:screencap", TIMEOUT_MS, MAX_BYTES));
        if (f == null) return null;
        return lumaGrid(f, GRID_W, GRID_H, 2);
    }

    /**
     * Mean luma per cell of a gw x gh grid, reading every stride-th pixel of every stride-th row (a box
     * average that still sees thin lines such as a spinner or a progress bar).
     */
    static int[] lumaGrid(Frame f, int gw, int gh, int stride) {
        long[] sum = new long[gw * gh];
        int[] count = new int[gw * gh];
        int ri = f.bgra ? 2 : 0;
        int bi = f.bgra ? 0 : 2;
        byte[] px = f.pixels;
        for (int y = 0; y < f.height; y += stride) {
            int row = (int) ((long) y * gh / f.height) * gw;
            int i = f.offset + y * f.width * 4;
            for (int x = 0; x < f.width; x += stride, i += 4 * stride) {
                int c = row + (int) ((long) x * gw / f.width);
                sum[c] += 299 * (px[i + ri] & 0xff) + 587 * (px[i + 1] & 0xff) + 114 * (px[i + bi] & 0xff);
                count[c]++;
            }
        }
        int[] out = new int[gw * gh];
        for (int c = 0; c < out.length; c++) out[c] = count[c] == 0 ? 0 : (int) (sum[c] / (1000L * count[c]));
        return out;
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

    /** At least 98% of a 64x36 sample grid is near-black. */
    static boolean isBlack(Frame f) {
        int dark = 0;
        int total = 0;
        for (int gy = 0; gy < GRID_H; gy++) {
            int y = (int) ((gy + 0.5) * f.height / GRID_H);
            for (int gx = 0; gx < GRID_W; gx++) {
                int x = (int) ((gx + 0.5) * f.width / GRID_W);
                int i = f.offset + (y * f.width + x) * 4;
                int r = f.pixels[i] & 0xff;
                int g = f.pixels[i + 1] & 0xff;
                int bl = f.pixels[i + 2] & 0xff;
                if (f.bgra) {
                    int t = r;
                    r = bl;
                    bl = t;
                }
                if ((299 * r + 587 * g + 114 * bl) / 1000 <= DARK_LUMA) dark++;
                total++;
            }
        }
        return dark * 100 >= total * 98;
    }

    /** Longest side at most maxSide, never upscaled, aspect kept. */
    static int[] scaledSize(int w, int h, int maxSide) {
        int longest = Math.max(w, h);
        if (longest <= maxSide) return new int[] {w, h};
        double s = (double) maxSide / longest;
        return new int[] {Math.max(1, (int) Math.round(w * s)), Math.max(1, (int) Math.round(h * s))};
    }

    /**
     * Box-filter scaling to tw x th, opaque ARGB out (the alpha byte of RGBX frames is ignored). One sequential
     * pass over the source rows (cache-friendly: about 2M pixels on a 1080p TV).
     */
    static int[] downscale(Frame f, int tw, int th) {
        int[] out = new int[tw * th];
        int ri = f.bgra ? 2 : 0;
        int bi = f.bgra ? 0 : 2;
        int[] col = new int[f.width]; // target column of each source column
        int[] colCount = new int[tw];
        for (int x = 0; x < f.width; x++) {
            int c = Math.min(tw - 1, (int) ((long) x * tw / f.width));
            col[x] = c;
            colCount[c]++;
        }
        int[] r = new int[tw];
        int[] g = new int[tw];
        int[] b = new int[tw];
        byte[] px = f.pixels;
        int y = 0;
        for (int ty = 0; ty < th; ty++) {
            int y1 = Math.max(y + 1, (int) ((long) (ty + 1) * f.height / th));
            java.util.Arrays.fill(r, 0);
            java.util.Arrays.fill(g, 0);
            java.util.Arrays.fill(b, 0);
            int rows = 0;
            for (; y < y1 && y < f.height; y++, rows++) {
                int i = f.offset + y * f.width * 4;
                for (int x = 0; x < f.width; x++, i += 4) {
                    int c = col[x];
                    r[c] += px[i + ri] & 0xff;
                    g[c] += px[i + 1] & 0xff;
                    b[c] += px[i + bi] & 0xff;
                }
            }
            for (int tx = 0; tx < tw; tx++) {
                int n = Math.max(1, rows * colCount[tx]);
                out[ty * tw + tx] = 0xff000000 | (r[tx] / n) << 16 | (g[tx] / n) << 8 | (b[tx] / n);
            }
        }
        return out;
    }
}
