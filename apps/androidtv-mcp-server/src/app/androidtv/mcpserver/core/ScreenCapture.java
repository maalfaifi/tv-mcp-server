package app.androidtv.mcpserver.core;

import java.io.IOException;

/**
 * Captured pixels and what tools get of them. Classification: no image data = blocked; at least 98% near-black
 * samples = black (no image is sent); otherwise the frame is box-scaled to max_side and encoded by the platform codec.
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
        /** Time until the pixels arrived, and in total. */
        public final long captureMs;
        public final long totalMs;
        /** Server-authored: why there is no capture (unavailable only). */
        final String reason;

        public Shot(String status, String mimeType, int width, int height, byte[] data, long captureMs, long totalMs) {
            this(status, mimeType, width, height, data, captureMs, totalMs, null);
        }

        private Shot(String status, String mimeType, int width, int height, byte[] data, long captureMs, long totalMs,
                String reason) {
            this.status = status;
            this.mimeType = mimeType;
            this.width = width;
            this.height = height;
            this.data = data;
            this.captureMs = captureMs;
            this.totalMs = totalMs;
            this.reason = reason;
        }

        static Shot unavailable(String reason) {
            return new Shot("unavailable", null, 0, 0, null, 0, 0, reason);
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

    private static final int JPEG_QUALITY = 70;

    /** What tools get of a captured frame (null: a secure window); startedAt: System.nanoTime() before the capture. */
    public static Shot shot(Frame f, int maxSide, boolean png, Codec codec, long startedAt) throws IOException {
        long captureMs = msSince(startedAt);
        if (f == null) return new Shot("blocked", null, 0, 0, null, captureMs, captureMs);
        if (isBlack(f)) return new Shot("black", null, 0, 0, null, captureMs, msSince(startedAt));
        int[] size = scaledSize(f.width, f.height, maxSide);
        byte[] data = codec.encode(downscale(f, size[0], size[1]), size[0], size[1], png, JPEG_QUALITY);
        return new Shot("ok", png ? "image/png" : "image/jpeg", size[0], size[1], data, captureMs, msSince(startedAt));
    }

    private static long msSince(long nanos) {
        return (System.nanoTime() - nanos) / 1_000_000L;
    }

    /** Luma (0-255) at or below which a sample counts as near-black. */
    static final int DARK_LUMA = 24;
    static final int GRID_W = 64;
    static final int GRID_H = 36;
    /** A frame this long still has every detail {@link #signature} looks for. */
    static final int SIGNATURE_SIDE = 960;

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

    /**
     * The screen for {@link ScreenStill}: its luma grid without the outermost cells, where the server's own pulsing
     * glow ({@link ActivityGlow}) would look like a screen that never stops changing.
     */
    public static int[] signature(Frame f) {
        int[] grid = lumaGrid(f, GRID_W, GRID_H, f.width > SIGNATURE_SIDE ? 2 : 1);
        int w = GRID_W - 2;
        int[] inner = new int[w * (GRID_H - 2)];
        for (int y = 0; y < GRID_H - 2; y++) System.arraycopy(grid, (y + 1) * GRID_W + 1, inner, y * w, w);
        return inner;
    }

    /** At least 98% of a 64x36 sample grid is near-black. */
    public static boolean isBlack(Frame f) {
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
    public static int[] scaledSize(int w, int h, int maxSide) {
        int longest = Math.max(w, h);
        if (longest <= maxSide) return new int[] {w, h};
        double s = (double) maxSide / longest;
        return new int[] {Math.max(1, (int) Math.round(w * s)), Math.max(1, (int) Math.round(h * s))};
    }

    /**
     * Box-filter scaling to tw x th, opaque ARGB out (the alpha byte of RGBX frames is ignored). One sequential
     * pass over the source rows (cache-friendly: about 2M pixels on a 1080p TV).
     */
    public static int[] downscale(Frame f, int tw, int th) {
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
