package app.androidtv.mcpserver.android;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

/**
 * Frosted glass: the fixed backdrop and the panes over it (docs/reference/design-language.md).
 *
 * <p>Nothing blurs. The backdrop is only wide, soft glows, so a blurred copy of it would look the same: a pane is a
 * translucent tint and a lit edge, right wherever it scrolls to without knowing its place on screen.
 */
final class Glass {
    /** A quarter of 1080p: dither this fine is invisible, and scaled up it still breaks the glows' bands. */
    private static final int W = 480;
    private static final int H = 270;

    private Glass() {
    }

    /** The glowing background, for a window: drawn here once, then one opaque bitmap stretched over the screen. */
    static Drawable backdrop(Resources res) {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(Tokens.BG);
        glow(c, Tokens.GLOW_1, 0.12f, -0.05f, 0.62f);
        glow(c, Tokens.GLOW_2, 1.0f, 0.35f, 0.55f);
        glow(c, Tokens.GLOW_3, 0.3f, 1.1f, 0.5f);
        b.setHasAlpha(false); // else the window counts as see-through
        return new BitmapDrawable(res, b);
    }

    /** Centre as fractions of the width and height, radius as one of the width. */
    private static void glow(Canvas c, int color, float x, float y, float radius) {
        Paint p = new Paint(Paint.DITHER_FLAG);
        p.setShader(new RadialGradient(x * W, y * H, radius * W, color, Color.TRANSPARENT, Shader.TileMode.CLAMP));
        c.drawPaint(p);
    }

    /** A pane's background. Never on another pane: what sits on one is a plain GLASS_RAISED tint. Sizes in pixels. */
    static Drawable pane(int radius, int hairline) {
        return new Pane(radius, hairline);
    }

    private static final class Pane extends Drawable {
        private final int radius;
        private final float inset;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final RectF area = new RectF();
        private final RectF edgeArea = new RectF();

        Pane(int radius, int hairline) {
            this.radius = radius;
            inset = hairline / 2f;
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(hairline);
        }

        @Override
        protected void onBoundsChange(Rect b) {
            area.set(b);
            edgeArea.set(area);
            edgeArea.inset(inset, inset); // a stroke is centred on its path: keep all of it on the pane
            // The sheen is part of the fill's gradient, so the pane's whole area is blended only once.
            fill.setShader(new LinearGradient(0, b.top, 0, b.top + 2 * radius,
                    over(Tokens.GLASS_SHEEN, Tokens.GLASS), Tokens.GLASS, Shader.TileMode.CLAMP));
            edge.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    Tokens.GLASS_EDGE, Tokens.GLASS_EDGE_LOW, Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(Canvas canvas) {
            canvas.drawRoundRect(area, radius, radius, fill);
            canvas.drawRoundRect(edgeArea, radius - inset, radius - inset, edge);
        }

        @Override
        public void setAlpha(int alpha) {
            // Always as the tokens say.
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
            // Always as the tokens say.
        }

        @Override
        @SuppressWarnings("deprecation") // still abstract
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** One colour that looks like translucent {@code top} laid over translucent {@code under}. */
    private static int over(int top, int under) {
        float t = Color.alpha(top) / 255f;
        float u = Color.alpha(under) / 255f * (1 - t);
        float a = t + u;
        return Color.argb(Math.round(a * 255),
                Math.round((Color.red(top) * t + Color.red(under) * u) / a),
                Math.round((Color.green(top) * t + Color.green(under) * u) / a),
                Math.round((Color.blue(top) * t + Color.blue(under) * u) / a));
    }
}
