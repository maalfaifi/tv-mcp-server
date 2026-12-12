package app.androidtv.mcpserver.android;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import app.androidtv.mcpserver.core.Pairing;
import app.androidtv.mcpserver.core.LocalAdb;
import app.androidtv.mcpserver.core.adb.LocalAdbLink;
import app.androidtv.mcpserver.core.Secrets;
import app.androidtv.mcpserver.core.relay.QrCode;
import app.androidtv.mcpserver.core.relay.RelayLink;
import app.androidtv.mcpserver.core.relay.RelayPairing;
import app.androidtv.mcpserver.core.relay.RelayStatus;

/**
 * The server's own screen, branded "TV MCP", remote control first: the relay pairing code, address and QR code (A25),
 * then "New code" (pairs, or a fresh code while pairing; turns remote control on/off once paired), "Unlock full
 * control" and "More options". With a relay URL and no pairing, pairing starts once on open. More options reveals the
 * local section: server status, LAN URL, the pairing token, the exact {@code claude mcp add} line, Refresh / Start-Stop
 * / New token, and Unpair. No relay URL: the local section shows expanded. Starts the service. "New token" replaces
 * the pairing token (protocol/README.md section 5) after a second press, then restarts a running server so the old
 * token stops working at once and every client must register again.
 *
 * <p>"Unlock full control" (shown while the local ADB link is not connected): after a confirmation, the server turns
 * on Developer options and USB debugging and accepts the prompt for its own key ({@link FullAccessRunner}). Only this
 * button starts it. Unpair (second press within 5 s) deletes the pairing.
 */
public final class MainActivity extends Activity {
    private static final int REFRESH_MS = 1000;
    /** The second press of "New token" must come within this. */
    private static final int CONFIRM_MS = 5000;
    private static final int RESTART_DELAY_MS = 500;
    private static final int QR_MODULE_PX = 10;

    static final int INK = 0xFF0E0F13;
    static final int PANEL = 0xFF1A1C22;
    static final int SIGNAL = 0xFFFF7A45;
    static final int PAPER = 0xFFF4F1EC;
    static final int MUTED = 0xFFB8B4AD;
    static final int MUTED2 = 0xFF8E8A83;
    static final int GREEN = 0xFF4ADE80;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, REFRESH_MS);
        }
    };

    private TextView statusView;
    private TextView urlView;
    private TextView tokenView;
    private TextView commandView;
    private Button refreshButton;
    private Button toggleButton;
    private Button tokenButton;
    /** Uptime until which a press of "New token" replaces it; 0 when not armed. */
    private long tokenArmedUntil;
    private String tokenNote;

    static final String FULL_ACCESS_CONFIRM = "Turns on Developer options and USB debugging so the server can use the "
            + "TV's own ADB: all keys, screenshots, playback. Turn off any time in Settings → Device Preferences → "
            + "Developer options.";

    private View fullAccessSection;
    private TextView fullAccessView;
    private Button fullAccessButton;
    private View fullAccessConfirm;
    private Button fullAccessCancel;
    private Button fullAccessStop;
    /** Text shown under the button when it cannot start (accessibility off, server stopped). */
    private String fullAccessNote;

    private ScrollView scroll;
    /** The relay base URL; null hides the remote control section. */
    private String relayUrl;
    private View remoteSection;
    private TextView statusPill;
    private TextView remoteStatusView;
    private TextView pairingUriView;
    private TextView leadView;
    private TextView pairingCodeView;
    private ImageView qrView;
    private Button remoteButton;
    private Button unpairButton;
    private Button moreButton;
    private View localSection;
    private long unpairArmedUntil;
    private volatile String remoteNote;
    /** Pairing starts by itself at most once per screen. */
    private boolean autoPairTried;
    /** The verification URI the QR code shows, to redraw only when the code changes. */
    private String shownQr;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        McpServerService.start(this);
        try {
            relayUrl = McpServerService.relayUrl(this);
        } catch (IOException e) {
            relayUrl = null;
        }
        setContentView(buildLayout());
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresher);
        adbKicked = false;
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresher);
        super.onPause();
    }

    private View buildLayout() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(56), dp(32), dp(56), dp(32));
        col.setBackgroundColor(INK);

        // Top row: mark + wordmark, status pill.
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(new MarkView(this), new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView word = text("TV MCP", 34, Typeface.DEFAULT_BOLD, PAPER);
        word.setPadding(dp(12), 0, 0, 0);
        top.addView(word);
        View spacer = new View(this);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        statusPill = text("", 20, Typeface.DEFAULT_BOLD, MUTED);
        statusPill.setPadding(dp(18), dp(8), dp(18), dp(8));
        statusPill.setBackground(pill(PANEL, 0, 0));
        top.addView(statusPill);
        col.addView(top);

        remoteSection = buildRemoteSection();
        remoteSection.setVisibility(relayUrl == null ? View.GONE : View.VISIBLE);
        col.addView(remoteSection);

        // Bottom buttons.
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(dp(12), dp(28), dp(12), dp(12)); // inset: the focus ring + 1.04 scale must not reach the parent's clip
        buttons.setClipToPadding(false);
        buttons.setClipChildren(false);
        remoteButton = button("New code", true);
        remoteButton.setOnClickListener(v -> remoteAction());
        remoteButton.setVisibility(relayUrl == null ? View.GONE : View.VISIBLE);
        fullAccessButton = button("Unlock full control", false);
        fullAccessButton.setOnClickListener(v -> askFullAccess());
        moreButton = button("More options", false);
        moreButton.setOnClickListener(v -> toggleMore());
        buttons.addView(remoteButton);
        buttons.addView(fullAccessButton);
        buttons.addView(moreButton);
        col.addView(buttons);

        fullAccessSection = buildFullAccessSection();
        col.addView(fullAccessSection);

        localSection = buildLocalSection();
        localSection.setVisibility(relayUrl == null ? View.VISIBLE : View.GONE);
        col.addView(localSection);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(INK);
        scroll.addView(col);
        if (relayUrl != null) remoteButton.requestFocus();
        else refreshButton.requestFocus();
        return scroll;
    }

    private View buildLocalSection() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(28), dp(20), dp(28), dp(24));
        col.setBackground(rounded(PANEL, dp(20)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(24);
        col.setLayoutParams(lp);

        col.addView(text("Local network (Claude Code on this Wi-Fi)", 26, Typeface.DEFAULT_BOLD, PAPER));
        statusView = text("", 22, Typeface.DEFAULT, MUTED);
        col.addView(statusView);

        col.addView(label("MCP endpoint"));
        urlView = text("", 24, Typeface.MONOSPACE, PAPER);
        col.addView(urlView);

        col.addView(label("Pairing token"));
        tokenView = text("", 26, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), SIGNAL);
        col.addView(tokenView);

        col.addView(label("Register in Claude Code on your computer"));
        commandView = text("", 18, Typeface.MONOSPACE, PAPER);
        col.addView(commandView);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(dp(12), dp(20), dp(12), dp(12)); // inset: the focus ring + 1.04 scale must not reach the parent's clip
        buttons.setClipToPadding(false);
        buttons.setClipChildren(false);
        refreshButton = button("Refresh", false);
        refreshButton.setOnClickListener(v -> refresh());
        toggleButton = button("", false);
        toggleButton.setOnClickListener(v -> {
            if (McpServerService.status().running) McpServerService.stop(this);
            else McpServerService.start(this);
            handler.postDelayed(this::refresh, 300);
        });
        tokenButton = button("", false);
        tokenButton.setOnClickListener(v -> newToken());
        unpairButton = button("Unpair", false);
        unpairButton.setOnClickListener(v -> unpair());
        unpairButton.setVisibility(View.GONE);
        buttons.addView(refreshButton);
        buttons.addView(toggleButton);
        buttons.addView(tokenButton);
        buttons.addView(unpairButton);
        col.addView(buttons);
        return col;
    }

    private void toggleMore() {
        boolean show = localSection.getVisibility() != View.VISIBLE;
        localSection.setVisibility(show ? View.VISIBLE : View.GONE);
        moreButton.setText(show ? "Fewer options" : "More options");
        if (show) scroll.post(() -> scroll.smoothScrollTo(0, localSection.getTop()));
        else scroll.post(() -> scroll.smoothScrollTo(0, 0));
    }

    private View buildFullAccessSection() {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(0, dp(16), 0, 0);
        fullAccessView = text("", 22, Typeface.DEFAULT, MUTED);
        section.addView(fullAccessView);

        fullAccessStop = button("Cancel setup", false);
        fullAccessStop.setOnClickListener(v -> FullAccessRunner.cancel());
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(dp(12), dp(12), dp(12), dp(12)); // inset: the focus ring + 1.04 scale must not reach the parent's clip
        buttons.setClipToPadding(false);
        buttons.setClipChildren(false);
        buttons.addView(fullAccessStop);
        section.addView(buttons);

        LinearLayout confirm = new LinearLayout(this);
        confirm.setOrientation(LinearLayout.VERTICAL);
        confirm.setPadding(0, dp(8), 0, 0);
        confirm.addView(text(FULL_ACCESS_CONFIRM, 22, Typeface.DEFAULT, PAPER));
        LinearLayout choices = new LinearLayout(this);
        choices.setOrientation(LinearLayout.HORIZONTAL);
        choices.setPadding(dp(12), dp(12), dp(12), dp(12)); // inset: the focus ring + 1.04 scale must not reach the parent's clip
        choices.setClipToPadding(false);
        choices.setClipChildren(false);
        Button go = button("Continue", true);
        go.setOnClickListener(v -> startFullAccess());
        fullAccessCancel = button("Cancel", false);
        fullAccessCancel.setOnClickListener(v -> closeFullAccessConfirm());
        choices.addView(go);
        choices.addView(fullAccessCancel);
        confirm.addView(choices);
        confirm.setVisibility(View.GONE);
        fullAccessConfirm = confirm;
        section.addView(confirm);
        return section;
    }

    /** The button: explains what is missing, else asks for confirmation (Cancel focused). */
    private void askFullAccess() {
        fullAccessNote = null;
        if (TvAccessibilityService.get() == null) {
            fullAccessNote = app.androidtv.mcpserver.core.FullAccessSetup.BY_HAND_ACCESSIBILITY;
        } else if (!McpServerService.status().running) {
            fullAccessNote = "Start the server first.";
        } else {
            fullAccessConfirm.setVisibility(View.VISIBLE);
            fullAccessCancel.requestFocus();
        }
        refresh();
    }

    private void closeFullAccessConfirm() {
        fullAccessConfirm.setVisibility(View.GONE);
        fullAccessButton.setVisibility(View.VISIBLE);
        fullAccessButton.requestFocus();
        refresh();
    }

    private void startFullAccess() {
        fullAccessConfirm.setVisibility(View.GONE);
        fullAccessNote = null;
        FullAccessRunner.start(this);
        refresh();
        fullAccessStop.requestFocus();
    }

    @Override
    public void onBackPressed() {
        if (fullAccessConfirm.getVisibility() == View.VISIBLE) {
            closeFullAccessConfirm();
        } else if (FullAccessRunner.running()) {
            FullAccessRunner.cancel();
        } else {
            super.onBackPressed();
        }
    }

    private boolean adbKicked;

    private void refreshFullAccess(LocalAdb.Status adb) {
        // Full access granted earlier: the link connects lazily, so connect once per visit (else "Unlock" shows
        // wrongly). Only when USB debugging is on, so this never brings up a prompt the user did not start.
        LocalAdbLink link = McpServerService.localAdb();
        if (!adbKicked && link != null && android.provider.Settings.Global.getInt(getContentResolver(),
                android.provider.Settings.Global.ADB_ENABLED, 0) == 1) {
            adbKicked = true;
            link.connectInBackground();
        }
        FullAccessRunner.State st = FullAccessRunner.state();
        boolean running = FullAccessRunner.running();
        boolean connected = adb != null && adb.connected();
        boolean confirming = fullAccessConfirm.getVisibility() == View.VISIBLE;
        String text = fullAccessNote != null ? fullAccessNote : st.text;
        fullAccessSection.setVisibility(running || confirming || text != null ? View.VISIBLE : View.GONE);
        fullAccessView.setText(text == null ? "" : text);
        fullAccessView.setVisibility(text == null ? View.GONE : View.VISIBLE);
        boolean busy = adb != null && LocalAdb.CONNECTING.equals(adb.state);
        boolean showButton = !running && !connected && !busy && !confirming;
        if (!showButton && fullAccessButton.hasFocus()) {
            if (running) fullAccessStop.requestFocus();
            else moreButton.requestFocus();
        }
        fullAccessButton.setVisibility(showButton ? View.VISIBLE : View.GONE);
        fullAccessStop.setVisibility(running ? View.VISIBLE : View.GONE);
    }

    private View buildRemoteSection() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setGravity(Gravity.CENTER_VERTICAL);
        panel.setPadding(0, dp(24), 0, 0);
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(0, 0, dp(40), 0);
        TextView h1 = text("Control this TV\nwith your AI.", 52, Typeface.DEFAULT_BOLD, PAPER);
        h1.setLineSpacing(0, 1.0f);
        words.addView(h1);
        TextView lead = leadView = text("Scan with your phone. Then ask Claude, ChatGPT or Gemini to play something.", 24,
                Typeface.DEFAULT, MUTED);
        lead.setPadding(0, dp(12), 0, 0);
        words.addView(lead);
        pairingUriView = text("", 22, Typeface.DEFAULT, MUTED2);
        pairingUriView.setPadding(0, dp(20), 0, 0);
        words.addView(pairingUriView);
        pairingCodeView = text("", 64, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), SIGNAL);
        pairingCodeView.setLetterSpacing(0.12f);
        words.addView(pairingCodeView);
        remoteStatusView = text("", 20, Typeface.DEFAULT, MUTED2);
        words.addView(remoteStatusView);
        panel.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        qrView = new ImageView(this);
        qrView.setVisibility(View.GONE);
        panel.addView(qrView);
        return panel;
    }

    /**
     * The primary button. Not paired or pairing: turn on (a fresh code while pairing: off, then on again). Paired:
     * turn remote control on or off.
     */
    private void remoteAction() {
        RelayLink link = McpServerService.relay();
        if (link == null) return;
        RelayStatus s = link.status();
        try {
            if (s.state == RelayStatus.State.PAIRING) {
                link.disable();
                link.enable();
            } else if (remoteOn(s)) {
                link.disable();
            } else {
                link.enable();
            }
            remoteNote = null;
        } catch (IOException e) {
            remoteNote = "Could not change remote control: " + e.getMessage();
        }
        shownQr = null;
        refresh();
    }

    /** First press arms, a second press within {@link #CONFIRM_MS} unpairs (off the main thread: it calls the relay). */
    private void unpair() {
        RelayLink link = McpServerService.relay();
        long now = android.os.SystemClock.uptimeMillis();
        if (link == null) return;
        if (now > unpairArmedUntil) {
            unpairArmedUntil = now + CONFIRM_MS;
            refresh();
            return;
        }
        unpairArmedUntil = 0;
        new Thread(() -> {
            try {
                link.unpair();
                remoteNote = "Unpaired. Turn remote control on to pair again.";
            } catch (IOException e) {
                remoteNote = "Could not unpair: " + e.getMessage();
            }
            handler.post(this::refresh);
        }, "tvmcp-unpair").start();
    }

    private static boolean remoteOn(RelayStatus s) {
        return s.state != RelayStatus.State.OFF && s.state != RelayStatus.State.NOT_PAIRED;
    }

    private void refreshRemote() {
        if (relayUrl == null) {
            McpServerService.Status st = McpServerService.status();
            setPill(st.running ? "● Local network" : "Offline", st.running ? GREEN : MUTED2);
            return;
        }
        RelayLink link = McpServerService.relay();
        RelayStatus s = link == null ? null : link.status();
        // Opens straight to a code: once per screen, only when never paired and nothing failed or was undone.
        if (!autoPairTried && s != null) {
            autoPairTried = true;
            if (s.state == RelayStatus.State.NOT_PAIRED && s.reason == null && remoteNote == null) {
                try {
                    link.enable();
                    s = link.status();
                } catch (IOException e) {
                    remoteNote = "Could not start pairing: " + e.getMessage();
                }
            }
        }
        if (s == null) setPill("Offline", MUTED2);
        else if (s.state == RelayStatus.State.CONNECTED) setPill("● Linked", GREEN);
        else if (s.state == RelayStatus.State.OFFLINE) setPill("Offline", MUTED2);
        else if (s.state == RelayStatus.State.CONNECTING) setPill("● Connecting", MUTED);
        else if (s.state == RelayStatus.State.OFF) setPill("● Remote off", MUTED);
        else setPill("● Not linked yet", SIGNAL);

        String note = remoteNote;
        remoteStatusView.setText((s == null ? "Start the server to use remote control" : s.text())
                + (note == null ? "" : "\n" + note));
        remoteButton.setEnabled(s != null);
        String label;
        if (s == null || s.state == RelayStatus.State.NOT_PAIRED || s.state == RelayStatus.State.PAIRING) label = "New code";
        else label = remoteOn(s) ? "Turn off remote control" : "Turn on remote control";
        remoteButton.setText(label);
        unpairButton.setVisibility(s != null && s.name != null ? View.VISIBLE : View.GONE);
        boolean armed = android.os.SystemClock.uptimeMillis() <= unpairArmedUntil;
        unpairButton.setText(armed ? "Press again: unpair this TV" : "Unpair");

        RelayPairing.Code code = s == null ? null : s.code;
        if (code == null) {
            shownQr = null;
            qrView.setVisibility(View.GONE);
            boolean linked = s != null && s.name != null;
            leadView.setText(linked ? "Ready. Ask Claude, ChatGPT or Gemini to play something."
                    : "Scan with your phone. Then ask Claude, ChatGPT or Gemini to play something.");
            pairingUriView.setText(linked ? "Linked as " + s.name + ". Try: \u201cPlay lofi on YouTube.\u201d"
                    : "Or open " + host(relayUrl) + " and enter");
            pairingCodeView.setText(s != null && s.name != null ? "" : "····-····");
            pairingCodeView.setVisibility(s != null && s.name != null ? View.GONE : View.VISIBLE);
            return;
        }
        pairingCodeView.setVisibility(View.VISIBLE);
        leadView.setText("Scan with your phone. Then ask Claude, ChatGPT or Gemini to play something.");
        if (code.verificationUriComplete.equals(shownQr)) return;
        shownQr = code.verificationUriComplete;
        pairingUriView.setText("Or open " + host(code.verificationUri) + " and enter");
        pairingCodeView.setText(code.userCode);
        try {
            qrView.setImageBitmap(qrBitmap(code.verificationUriComplete));
            qrView.setVisibility(View.VISIBLE);
        } catch (IllegalArgumentException e) {
            qrView.setVisibility(View.GONE); // too long for a QR code: the typed code still works
        }
    }

    private void setPill(String s, int color) {
        statusPill.setText(s);
        statusPill.setTextColor(color);
    }

    /** "https://host/path" -> "host/path" for the screen. */
    private static String host(String url) {
        if (url == null) return "";
        String h = url.replaceFirst("^https?://", "");
        return h.endsWith("/") ? h.substring(0, h.length() - 1) : h;
    }

    /** Dark modules on white with the 4-module quiet zone, {@link #QR_MODULE_PX} pixels per module. */
    private static Bitmap qrBitmap(String text) {
        QrCode q = QrCode.encode(text.getBytes(StandardCharsets.UTF_8));
        int side = (q.size + 8) * QR_MODULE_PX;
        int[] pixels = new int[side * side];
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                int mx = x / QR_MODULE_PX - 4;
                int my = y / QR_MODULE_PX - 4;
                boolean dark = mx >= 0 && my >= 0 && mx < q.size && my < q.size && q.get(mx, my);
                pixels[y * side + x] = dark ? Color.BLACK : Color.WHITE;
            }
        }
        return Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888);
    }

    /** First press arms, a second press within {@link #CONFIRM_MS} replaces the token and restarts the server. */
    private void newToken() {
        long now = android.os.SystemClock.uptimeMillis();
        if (now > tokenArmedUntil) {
            tokenArmedUntil = now + CONFIRM_MS;
            tokenNote = null;
            refresh();
            return;
        }
        tokenArmedUntil = 0;
        try {
            Secrets.regenerateToken(getFilesDir());
            tokenNote = "New token created. Register every client again.";
        } catch (IOException e) {
            tokenNote = "Could not replace the token: " + e.getMessage();
        }
        // The running server checks the token it started with: restart it so only the new one works.
        if (McpServerService.status().running) {
            McpServerService.stop(this);
            handler.postDelayed(() -> McpServerService.start(this), RESTART_DELAY_MS);
        }
        handler.postDelayed(this::refresh, RESTART_DELAY_MS + 300);
        refresh();
    }

    private void refresh() {
        McpServerService.Status s = McpServerService.status();
        String ip = Lan.ipv4();
        String host = ip == null ? "<tv-ip>" : ip;
        String token;
        try {
            token = Secrets.token(getFilesDir());
        } catch (IOException e) {
            token = "(cannot read the token: " + e.getMessage() + ")";
        }
        String state = s.running ? "Running" : s.error != null ? "Failed: " + s.error : "Stopped";
        LocalAdb.Status adb = McpServerService.localAdbStatus();
        statusView.setText("Server: " + state + (ip == null ? "  (no network)" : "")
                + (adb == null ? "" : "\nLocal ADB (keys, screenshots): " + adb.state));
        urlView.setText(Pairing.url(host, McpServerService.PORT));
        tokenView.setText(token);
        commandView.setText(Pairing.claudeCommand(host, McpServerService.PORT, token));
        toggleButton.setText(s.running ? "Stop server" : "Start server");
        boolean armed = android.os.SystemClock.uptimeMillis() <= tokenArmedUntil;
        tokenButton.setText(armed ? "Press again: all clients lose access" : "New token");
        if (tokenNote != null) statusView.append("\n" + tokenNote);
        refreshFullAccess(adb);
        refreshRemote();
    }

    private TextView label(String s) {
        TextView t = text(s, 18, Typeface.DEFAULT, MUTED2);
        t.setPadding(0, dp(16), 0, dp(4));
        return t;
    }

    private TextView text(String s, int sp, Typeface face, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(face);
        t.setTextColor(color);
        t.setGravity(Gravity.START);
        return t;
    }

    /** Pill button: Signal fill + Ink text (primary) or panel fill + Paper text; focused: 4px stroke, scale 1.04. */
    private Button button(String label, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(primary ? INK : PAPER);
        b.setStateListAnimator(null);
        b.setPadding(dp(28), dp(12), dp(28), dp(12));
        int fill = primary ? SIGNAL : PANEL;
        // A Signal stroke on a Signal fill would not show: the primary's focus ring is Paper.
        int ring = primary ? PAPER : SIGNAL;
        StateListDrawable bg = new StateListDrawable();
        GradientDrawable[] states = {pill(fill, 4, ring), pill(fill, 4, ring), pill(fill, 0, 0)};
        bg.addState(new int[] {android.R.attr.state_focused}, states[0]);
        bg.addState(new int[] {android.R.attr.state_pressed}, states[1]);
        bg.addState(new int[] {}, states[2]);
        b.setBackground(bg);
        // A 999dp radius with a stroke draws clipped on API 29: use exactly half the height.
        b.addOnLayoutChangeListener((v, l, t, r, bo, ol, ot, or, ob) -> {
            for (GradientDrawable d : states) d.setCornerRadius((bo - t) / 2f);
        });
        b.setOnFocusChangeListener((v, has) -> {
            float k = has ? 1.04f : 1f;
            v.animate().scaleX(k).scaleY(k).setDuration(120).start();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(16);
        b.setLayoutParams(lp);
        return b;
    }

    private GradientDrawable pill(int fill, int strokePx, int strokeColor) {
        GradientDrawable d = rounded(fill, dp(999));
        if (strokePx > 0) d.setStroke(strokePx, strokeColor);
        return d;
    }

    private static GradientDrawable rounded(int fill, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** The brand mark: a Signal rounded-rect screen with three Ink dots. */
    private static final class MarkView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();

        MarkView(android.content.Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            box.set(0, h * 0.1f, w, h * 0.9f);
            paint.setColor(SIGNAL);
            canvas.drawRoundRect(box, w * 0.22f, w * 0.22f, paint);
            paint.setColor(INK);
            float r = w * 0.075f;
            for (int i = -1; i <= 1; i++) canvas.drawCircle(w / 2 + i * w * 0.22f, h / 2, r, paint);
        }
    }
}
