package app.androidtv.mcpserver.android;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import app.androidtv.mcpserver.core.ScreenCapture;

/** Screenshot encoding with Android's Bitmap (JPEG/PNG) and PNG decoding for the screencap -p fallback. */
final class AndroidCodec implements ScreenCapture.Codec {
    @Override
    public byte[] encode(int[] argb, int width, int height, boolean png, int quality) throws IOException {
        Bitmap b = Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(png ? width * height : width * height / 4);
            if (!b.compress(png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, quality, out)) {
                throw new IOException("image encoding failed");
            }
            return out.toByteArray();
        } finally {
            b.recycle();
        }
    }

    @Override
    public ScreenCapture.Frame decodePng(byte[] data, int offset, int length) {
        Bitmap b = BitmapFactory.decodeByteArray(data, offset, length);
        if (b == null) return null;
        try {
            int w = b.getWidth();
            int h = b.getHeight();
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            // An ARGB int stored little-endian is B, G, R, A in memory: a BGRA frame.
            ByteBuffer buf = ByteBuffer.allocate(px.length * 4).order(ByteOrder.LITTLE_ENDIAN);
            buf.asIntBuffer().put(px);
            return new ScreenCapture.Frame(buf.array(), 0, w, h, true);
        } finally {
            b.recycle();
        }
    }
}
