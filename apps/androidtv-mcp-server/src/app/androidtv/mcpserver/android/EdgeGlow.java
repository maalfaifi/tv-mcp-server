package app.androidtv.mcpserver.android;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Shader;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;

/** One translucent window per connected service. Leaves navigation and touch with the underlying app. */
final class EdgeGlow extends View {
    private final WindowManager windows;
    private final Paint edge = new Paint();
    private float depth;
    private boolean added;
    private boolean visible;
    private long started;

    EdgeGlow(TvAccessibilityService service) {
        super(service);
        windows = service.getSystemService(WindowManager.class);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    void show() {
        if (visible) return;
        animate().cancel();
        if (!added) {
            setAlpha(0f);
            LayoutParams params = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT,
                    LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, LayoutParams.FLAG_NOT_FOCUSABLE
                    | LayoutParams.FLAG_NOT_TOUCHABLE | LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT);
            try {
                windows.addView(this, params);
            } catch (RuntimeException e) {
                Log.w(AndroidLog.TAG, "Cannot attach the edge glow", e);
                return;
            }
            added = true;
        }
        visible = true;
        started = android.os.SystemClock.uptimeMillis();
        invalidate();
        animate().alpha(1f).setDuration(240).start();
    }

    void hide() {
        if (!visible) return;
        visible = false;
        animate().cancel();
        animate().alpha(0f).setDuration(300).withEndAction(this::remove).start();
    }

    void remove() {
        visible = false;
        animate().cancel();
        if (!added) return;
        added = false;
        try {
            windows.removeViewImmediate(this);
        } catch (IllegalArgumentException e) {
            Log.w(AndroidLog.TAG, "Edge glow already detached", e);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        depth = Math.max(1f, Math.min(w, h) * 0.012f);
        int color = Tokens.ACCENT_GLOW;
        edge.setShader(new LinearGradient(0, 0, 0, depth, color, color & 0x00ffffff, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        // Reuse the same strip on each edge. A slow pulse needs only ~12 redraws per second.
        long elapsed = android.os.SystemClock.uptimeMillis() - started;
        edge.setAlpha(92 + (int) (24 * Math.sin(elapsed * Math.PI / 2000)));
        canvas.save();
        for (int i = 0; i < 4; i++) {
            int length = i % 2 == 0 ? getWidth() : getHeight();
            canvas.drawRect(0, 0, length, depth, edge);
            canvas.translate(length, 0);
            canvas.rotate(90);
        }
        canvas.restore();
        if (visible) postInvalidateDelayed(80);
    }
}
