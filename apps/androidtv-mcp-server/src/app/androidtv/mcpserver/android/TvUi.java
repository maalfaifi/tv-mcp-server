package app.androidtv.mcpserver.android;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import app.androidtv.mcpserver.core.HomePage.Role;
import app.androidtv.mcpserver.core.HomePage.Sign;

/**
 * The look of the server's own screen: sizes and factories for its views, on {@link Tokens}' colours and
 * {@link Glass}. No state, no actions: those are {@link MainActivity}'s. Made for a D-pad seen from 3 m: every control
 * at rest is dark, so the one light control is the focused one; it also grows a little.
 */
final class TvUi {
    static final Typeface REGULAR = Typeface.DEFAULT;
    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    static final Typeface MONO = Typeface.MONOSPACE;

    /** TV overscan margins, dp. */
    static final int SAFE_X = 48;
    static final int SAFE_Y = 27;
    /** The status pill: half its height, about. */
    private static final int PILL_RADIUS = 20;
    private static final int BUTTON_HEIGHT = 52;
    private static final float FOCUS_SCALE = 1.04f;
    private static final int FOCUS_MS = 120;

    /** A button's colours at rest, then focused. */
    private enum Look {
        MAIN(Tokens.PRIMARY_CONTAINER, Tokens.ON_PRIMARY_CONTAINER, Tokens.TEXT, Tokens.BG),
        PLAIN(Tokens.GLASS_RAISED, Tokens.TEXT, Tokens.TEXT, Tokens.BG),
        RISKY(Tokens.GLASS_RAISED, Tokens.ERROR, Tokens.ON_ERROR_CONTAINER, Tokens.ERROR_CONTAINER),
        ARMED(Tokens.ERROR_CONTAINER, Tokens.ON_ERROR_CONTAINER, Tokens.ON_ERROR_CONTAINER, Tokens.ERROR_CONTAINER);

        final int fill;
        final int text;
        final int focusedFill;
        final int focusedText;

        Look(int fill, int text, int focusedFill, int focusedText) {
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

    /** Puts a container on a glass pane with the same padding on all sides. */
    LinearLayout card(LinearLayout l, int paddingDp) {
        return padded(l, pane(Tokens.R_CARD), dp(paddingDp));
    }

    /** A card on a card: a plain tint, as glass never sits on glass. */
    LinearLayout raisedCard(LinearLayout l, int paddingDp) {
        return padded(l, rounded(Tokens.GLASS_RAISED, Tokens.R_CARD), dp(paddingDp));
    }

    /** A row on its own small pane, in the header. */
    LinearLayout pill() {
        LinearLayout l = row();
        l.setBackground(pane(PILL_RADIUS));
        l.setPadding(dp(14), dp(6), dp(18), dp(6));
        return l;
    }

    private static LinearLayout padded(LinearLayout l, Drawable background, int padding) {
        l.setBackground(background);
        l.setPadding(padding, padding, padding, padding);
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
    TextView chip(String s, int sp, Typeface face, int fill, int radiusDp) {
        TextView t = text(s, sp, face, Tokens.ON_PRIMARY_CONTAINER);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setBackground(rounded(fill, radiusDp));
        return t;
    }

    /** A message on its own pane. */
    TextView note() {
        TextView t = text("", 20, REGULAR, Tokens.TEXT);
        t.setBackground(pane(Tokens.R_CARD));
        t.setPadding(dp(24), dp(16), dp(24), dp(16));
        return t;
    }

    /** White, with a quiet zone of its own around the bitmap's: dark modules must stay scannable on the dark screen. */
    ImageView qrCard() {
        ImageView v = new ImageView(context);
        int p = dp(12);
        v.setPadding(p, p, p, p);
        v.setBackground(rounded(Color.WHITE, Tokens.R_CARD));
        return v;
    }

    /** A pill button. */
    Button button(String label, Role role, View.OnClickListener onClick) {
        Button b = new Button(context);
        style(b, label, 20, MEDIUM, Tokens.TEXT);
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

    /** A button for the header, with an icon: as tall as the status pill, which must not move when this shows. */
    Button pillButton(int icon, View.OnClickListener onClick) {
        Button b = button("", Role.PLAIN, onClick);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(14), dp(6), dp(18), dp(6));
        b.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
        b.setCompoundDrawablePadding(dp(10));
        b.setCompoundDrawableTintList(new ColorStateList(new int[][] {{android.R.attr.state_focused}, {}},
                new int[] {Look.PLAIN.focusedText, Tokens.PRIMARY}));
        return b;
    }

    /** Cheap to call on every refresh: redraws only when the role changes. */
    void setRole(Button b, Role role) {
        if (b.getTag() == role) return;
        b.setTag(role);
        Look look = look(role);
        int[] focused = {android.R.attr.state_focused};
        StateListDrawable bg = new StateListDrawable();
        // Half the fixed height, not a huge radius: that draws clipped on API 29.
        bg.addState(focused, rounded(look.focusedFill, BUTTON_HEIGHT / 2));
        bg.addState(new int[0], rounded(look.fill, BUTTON_HEIGHT / 2));
        b.setBackground(bg);
        b.setTextColor(new ColorStateList(new int[][] {focused, {}}, new int[] {look.focusedText, look.text}));
    }

    private static Look look(Role role) {
        switch (role) {
            case MAIN: return Look.MAIN;
            case RISKY: return Look.RISKY;
            case ARMED: return Look.ARMED;
            default: return Look.PLAIN;
        }
    }

    private static void style(TextView t, String s, int sp, Typeface face, int color) {
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(face);
        t.setTextColor(color);
    }

    private Drawable pane(int radiusDp) {
        return Glass.pane(dp(radiusDp), dp(1));
    }

    private Drawable rounded(int fill, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    /** The brand mark, a TV with three dots on a stand, on the 48-unit grid of the website's (pages/icons.ts). */
    static final class MarkView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        MarkView(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float u = getWidth() / 48f;
            paint.setColor(Tokens.PRIMARY);
            canvas.drawRoundRect(4 * u, 7 * u, 44 * u, 36 * u, 9 * u, 9 * u, paint);
            canvas.drawRoundRect(16 * u, 39 * u, 32 * u, 43 * u, 2 * u, 2 * u, paint);
            paint.setColor(Tokens.ON_PRIMARY);
            for (int x = 15; x <= 33; x += 9) canvas.drawCircle(x * u, 21.5f * u, 3 * u, paint);
        }
    }

    /**
     * Draws a {@link Sign}: a tick on a disc, a ring with three dots, an empty ring with a bar, "!" on a disc. Each
     * differs in outline, not just in tint: a state never depends on colour alone.
     */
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
            paint.setColor(sign == Sign.READY ? Tokens.PRIMARY : sign == Sign.PROBLEM ? Tokens.ERROR : Tokens.MUTED);
            paint.setStyle(disc ? Paint.Style.FILL : Paint.Style.STROKE);
            canvas.drawCircle(12 * u, 12 * u, (disc ? 11 : 9.8f) * u, paint);
            paint.setStyle(Paint.Style.FILL);
            if (disc) paint.setColor(Tokens.BG);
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
