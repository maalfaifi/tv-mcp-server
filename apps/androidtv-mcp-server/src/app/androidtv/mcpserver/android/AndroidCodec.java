package app.androidtv.mcpserver.android;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;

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
        return b == null ? null : frame(b);
    }

    /** The pixels of an ARGB_8888 bitmap (RGBA bytes in memory), which it recycles. */
    static ScreenCapture.Frame frame(Bitmap b) {
        try {
            ByteBuffer rgba = ByteBuffer.allocate(b.getWidth() * b.getHeight() * 4);
            b.copyPixelsToBuffer(rgba);
            return new ScreenCapture.Frame(rgba.array(), 0, b.getWidth(), b.getHeight(), false);
        } finally {
            b.recycle();
        }
    }
}
