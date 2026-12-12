package app.androidtv.mcpserver.android;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The look of the server's own screen: colours, sizes and factories for its views. No state, no actions: those are
 * {@link MainActivity}'s. Made for a D-pad seen from 3 m: every control at rest is dark, so the one light control is
 * the focused one; it also grows a little. Colours match the relay website's dark theme.
 */
final class TvUi {
    static final int BG = 0xFF0E1513;
    static final int SURFACE = 0xFF17201D;
    static final int SURFACE_2 = 0xFF212B28;
    static final int TEXT = 0xFFDEE4E1;
    static final int MUTED = 0xFFB1BCB8;
    static final int PRIMARY = 0xFF82D5C8;
    static final int ON_PRIMARY = 0xFF003731;
    static final int PRIMARY_CONTAINER = 0xFF005048;
    static final int ON_PRIMARY_CONTAINER = 0xFFB9F0E6;
    static final int ERROR = 0xFFFFB4AB;
    static final int ERROR_CONTAINER = 0xFF93000A;
    static final int ON_ERROR_CONTAINER = 0xFFFFDAD6;

    static final Typeface REGULAR = Typeface.DEFAULT;
    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    static final Typeface MONO = Typeface.MONOSPACE;

    /** TV overscan margins, dp. */
    static final int SAFE_X = 48;
    static final int SAFE_Y = 27;
    private static final int CARD_RADIUS = 24;
    private static final int BUTTON_HEIGHT = 52;
    private static final float FOCUS_SCALE = 1.04f;
    private static final int FOCUS_MS = 120;

    /** A button's role: colours at rest, then focused. */
    enum Role {
        MAIN(PRIMARY_CONTAINER, ON_PRIMARY_CONTAINER, TEXT, BG),
        PLAIN(SURFACE_2, TEXT, TEXT, BG),
        /** Takes access away. */
        RISKY(SURFACE_2, ERROR, ON_ERROR_CONTAINER, ERROR_CONTAINER),
        /** A risky button waiting for its second press. */
        ARMED(ERROR_CONTAINER, ON_ERROR_CONTAINER, ON_ERROR_CONTAINER, ERROR_CONTAINER);

        final int fill;
        final int text;
        final int focusedFill;
        final int focusedText;

        Role(int fill, int text, int focusedFill, int focusedText) {
            this.fill = fill;
            this.text = text;
            this.focusedFill = focusedFill;
            this.focusedText = focusedText;
        }
    }

    private final Context context;
    private final float density;

    TvUi(Context context) {
        this.context = context;
        this.density = context.getResources().getDisplayMetrics().density;
    }

    int dp(float v) {
        return Math.round(v * density);
    }

    // Containers. None clips its children: a focused button grows past its row's edge.

    LinearLayout column() {
        return box(LinearLayout.VERTICAL);
    }

    LinearLayout row() {
        LinearLayout l = box(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private LinearLayout box(int orientation) {
        LinearLayout l = new LinearLayout(context);
        l.setOrientation(orientation);
        l.setClipChildren(false);
        l.setClipToPadding(false);
        return l;
    }

    /** Puts a container on a tonal surface with the same padding on all sides. */
    LinearLayout card(LinearLayout l, int fill, int paddingDp) {
        l.setBackground(rounded(fill, CARD_RADIUS));
        int p = dp(paddingDp);
        l.setPadding(p, p, p, p);
        return l;
    }

    // Layout params for children of the containers above.

    /** Full width, {@code gapDp} under the sibling above. */
    LinearLayout.LayoutParams below(int gapDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(gapDp);
        return lp;
    }

    /** Own width, {@code gapDp} after the sibling before. */
    LinearLayout.LayoutParams after(int gapDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(gapDp));
        return lp;
    }

    /** The row's remaining width, {@code gapDp} after the sibling before. */
    LinearLayout.LayoutParams rest(int gapDp) {
        LinearLayout.LayoutParams lp = after(gapDp);
        lp.width = 0;
        lp.weight = 1;
        return lp;
    }

    LinearLayout.LayoutParams square(int sideDp) {
        return new LinearLayout.LayoutParams(dp(sideDp), dp(sideDp));
    }

    // Views.

    TextView text(String s, int sp, Typeface face, int color) {
        TextView t = new TextView(context);
        style(t, s, sp, face, color);
        return t;
    }

    /** Text on its own small rounded fill: a step's number, the letters to type. */
    TextView chip(String s, int sp, Typeface face, int radiusDp) {
        TextView t = text(s, sp, face, ON_PRIMARY_CONTAINER);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setBackground(rounded(PRIMARY_CONTAINER, radiusDp));
        return t;
    }

    /** White, with a quiet zone of its own around the bitmap's: dark modules must stay scannable on the dark screen. */
    ImageView qrCard() {
        ImageView v = new ImageView(context);
        int p = dp(12);
        v.setPadding(p, p, p, p);
        v.setBackground(rounded(Color.WHITE, CARD_RADIUS));
        return v;
    }

    /** A pill button. */
    Button button(String label, Role role, View.OnClickListener onClick) {
        Button b = new Button(context);
        style(b, label, 20, MEDIUM, TEXT);
        b.setGravity(Gravity.CENTER);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setMinHeight(dp(BUTTON_HEIGHT));
        b.setPadding(dp(26), dp(8), dp(26), dp(8));
        setRole(b, role);
        b.setOnFocusChangeListener((v, has) -> {
            float k = has ? FOCUS_SCALE : 1f;
            v.animate().scaleX(k).scaleY(k).setDuration(FOCUS_MS).start();
        });
        b.setOnClickListener(onClick);
        return b;
    }

    /** Cheap to call on every refresh: redraws only when the role changes. */
    void setRole(Button b, Role role) {
        if (b.getTag() == role) return;
        b.setTag(role);
        int[] focused = {android.R.attr.state_focused};
        StateListDrawable bg = new StateListDrawable();
        // Half the fixed height, not a huge radius: that draws clipped on API 29.
        bg.addState(focused, rounded(role.focusedFill, BUTTON_HEIGHT / 2));
        bg.addState(new int[0], rounded(role.fill, BUTTON_HEIGHT / 2));
        b.setBackground(bg);
        b.setTextColor(new ColorStateList(new int[][] {focused, {}}, new int[] {role.focusedText, role.text}));
    }

    private static void style(TextView t, String s, int sp, Typeface face, int color) {
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(face);
        t.setTextColor(color);
    }

    GradientDrawable rounded(int fill, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    /** The brand mark: a rounded screen with three dots. */
    static final class MarkView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        MarkView(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            paint.setColor(PRIMARY);
            canvas.drawRoundRect(0, h * 0.1f, w, h * 0.9f, w * 0.22f, w * 0.22f, paint);
            paint.setColor(ON_PRIMARY);
            for (int i = -1; i <= 1; i++) canvas.drawCircle(w / 2 + i * w * 0.22f, h / 2, w * 0.075f, paint);
        }
    }

    /** A state's shape, so it never depends on colour alone: each differs in outline, not just in tint. */
    enum Sign { READY, WAITING, OFF, PROBLEM }

    /** Draws a {@link Sign}: a tick on a disc, a ring with three dots, an empty ring with a bar, "!" on a disc. */
    static final class SignView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Sign sign = Sign.WAITING;

        SignView(Context c) {
            super(c);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        void show(Sign s) {
            if (s == sign) return;
            sign = s;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float u = getWidth() / 24f;
            boolean disc = sign == Sign.READY || sign == Sign.PROBLEM;
            paint.setStrokeWidth(2.4f * u);
            paint.setColor(sign == Sign.READY ? PRIMARY : sign == Sign.PROBLEM ? ERROR : MUTED);
            paint.setStyle(disc ? Paint.Style.FILL : Paint.Style.STROKE);
            canvas.drawCircle(12 * u, 12 * u, (disc ? 11 : 9.8f) * u, paint);
            paint.setStyle(Paint.Style.FILL);
            if (disc) paint.setColor(BG);
            switch (sign) {
                case READY:
                    canvas.drawLine(7 * u, 12.5f * u, 10.5f * u, 16 * u, paint);
                    canvas.drawLine(10.5f * u, 16 * u, 17 * u, 8.5f * u, paint);
                    break;
                case WAITING:
                    for (int x = 8; x <= 16; x += 4) canvas.drawCircle(x * u, 12 * u, 1.4f * u, paint);
                    break;
                case OFF:
                    canvas.drawLine(8 * u, 12 * u, 16 * u, 12 * u, paint);
                    break;
                default:
                    canvas.drawLine(12 * u, 6.5f * u, 12 * u, 12.5f * u, paint);
                    canvas.drawCircle(12 * u, 17 * u, 1.5f * u, paint);
            }
        }
    }
}
