package app.androidtv.mcpserver.core;

import java.nio.ByteBuffer;

/** Stands in for Android's Bitmap codec: a JPEG/PNG signature plus the size and a pixel checksum. */
final class FakeCodec implements ScreenCapture.Codec {
    int[] lastArgb;

    @Override
    public byte[] encode(int[] argb, int width, int height, boolean png, int quality) {
        lastArgb = argb;
        ByteBuffer b = ByteBuffer.allocate(20);
        if (png) b.put(new byte[] {(byte) 0x89, 'P', 'N', 'G'});
        else b.put(new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe0});
        long sum = 0;
        for (int p : argb) sum += p & 0xffffff;
        b.putInt(width).putInt(height).putLong(sum);
        return b.array();
    }

    @Override
    public ScreenCapture.Frame decodePng(byte[] data, int offset, int length) {
        return null;
    }

    /** Raw screencap output as this TV prints it: debug lines, a 16-byte header, then RGBA pixels. */
    static byte[] raw(int w, int h, boolean black) {
        byte[] prefix = "Init wrapper sys mutex successful. Pid:1.\nopen mma dev failed\n".getBytes(
                java.nio.charset.StandardCharsets.US_ASCII);
        ByteBuffer b = ByteBuffer.allocate(prefix.length + 16 + w * h * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put(prefix).putInt(w).putInt(h).putInt(1).putInt(0x100);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (black) b.put((byte) 3).put((byte) 3).put((byte) 3).put((byte) 0xff);
                else b.put((byte) (x * 255 / w)).put((byte) (y * 255 / h)).put((byte) 128).put((byte) 0xff);
            }
        }
        return b.array();
    }
}
