package app.androidtv.mcpserver.android;

import android.app.Activity;
import android.graphics.Bitmap;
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
import app.androidtv.mcpserver.core.Secrets;
import app.androidtv.mcpserver.core.relay.QrCode;
import app.androidtv.mcpserver.core.relay.RelayLink;
import app.androidtv.mcpserver.core.relay.RelayPairing;
import app.androidtv.mcpserver.core.relay.RelayStatus;

/**
 * The server's own screen: server status, LAN URL, the pairing token in large text, and the exact
 * {@code claude mcp add} line. Starts the service. A few buttons keep it D-pad navigable. "New token" replaces the
 * pairing token (protocol/README.md section 5) after a second press, then restarts a running server so the old
 * token stops working at once and every client must register again.
 *
 * <p>"Allow full access" (shown while the local ADB link is not connected): after a confirmation, the server turns on
 * Developer options and USB debugging and accepts the prompt for its own key ({@link FullAccessRunner}). Only this
 * button starts it.
 *
 * <p>With a relay URL configured, a "Remote control" section (A25): Turn on pairs the TV (the code in large text, the
 * address and a QR code to scan) and keeps it connected; Unpair (second press within 5 s) deletes the pairing.
 */
public final class MainActivity extends Activity {
    private static final int REFRESH_MS = 1000;
    /** The second press of "New token" must come within this. */
    private static final int CONFIRM_MS = 5000;
    private static final int RESTART_DELAY_MS = 500;
    private static final int QR_MODULE_PX = 10;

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
    private TextView remoteStatusView;
    private View pairingPanel;
    private TextView pairingUriView;
    private TextView pairingCodeView;
    private ImageView qrView;
    private Button remoteButton;
    private Button unpairButton;
    private long unpairArmedUntil;
    private volatile String remoteNote;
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
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresher);
        super.onPause();
    }

    private View buildLayout() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(48);
        col.setPadding(pad, dp(32), pad, dp(32));
        col.setBackgroundColor(Color.rgb(0x10, 0x2A, 0x43));

        col.addView(text("Android TV MCP server", 34, Typeface.DEFAULT_BOLD, Color.WHITE));
        statusView = text("", 22, Typeface.DEFAULT, Color.WHITE);
        col.addView(statusView);

        col.addView(label("MCP endpoint"));
        urlView = text("", 26, Typeface.MONOSPACE, Color.WHITE);
        col.addView(urlView);

        col.addView(label("Pairing token"));
        tokenView = text("", 30, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), Color.rgb(0x4F, 0xD1, 0xC5));
        col.addView(tokenView);

        col.addView(label("Register in Claude Code on your computer"));
        commandView = text("", 18, Typeface.MONOSPACE, Color.WHITE);
        col.addView(commandView);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, dp(24), 0, 0);
        Button refresh = new Button(this);
        refresh.setText("Refresh");
        refresh.setOnClickListener(v -> refresh());
        toggleButton = new Button(this);
        toggleButton.setOnClickListener(v -> {
            if (McpServerService.status().running) McpServerService.stop(this);
            else McpServerService.start(this);
            handler.postDelayed(this::refresh, 300);
        });
        tokenButton = new Button(this);
        tokenButton.setOnClickListener(v -> newToken());
        buttons.addView(refresh);
        buttons.addView(toggleButton);
        buttons.addView(tokenButton);
        col.addView(buttons);
        refresh.requestFocus();
        fullAccessSection = buildFullAccessSection();
        col.addView(fullAccessSection);
        remoteSection = buildRemoteSection();
        remoteSection.setVisibility(relayUrl == null ? View.GONE : View.VISIBLE);
        col.addView(remoteSection);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(col);
        return scroll;
    }

    private View buildFullAccessSection() {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(0, dp(16), 0, 0);
        section.addView(label("Full access: keys, screenshots and playback through the TV's own ADB"));
        fullAccessView = text("", 20, Typeface.DEFAULT, Color.WHITE);
        section.addView(fullAccessView);

        fullAccessButton = new Button(this);
        fullAccessButton.setText("Allow full access");
        fullAccessButton.setOnClickListener(v -> askFullAccess());
        fullAccessStop = new Button(this);
        fullAccessStop.setText("Cancel setup");
        fullAccessStop.setOnClickListener(v -> FullAccessRunner.cancel());
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, dp(8), 0, 0);
        buttons.addView(fullAccessButton);
        buttons.addView(fullAccessStop);
        section.addView(buttons);

        LinearLayout confirm = new LinearLayout(this);
        confirm.setOrientation(LinearLayout.VERTICAL);
        confirm.setPadding(0, dp(8), 0, 0);
        confirm.addView(text(FULL_ACCESS_CONFIRM, 20, Typeface.DEFAULT, Color.WHITE));
        LinearLayout choices = new LinearLayout(this);
        choices.setOrientation(LinearLayout.HORIZONTAL);
        Button go = new Button(this);
        go.setText("Continue");
        go.setOnClickListener(v -> startFullAccess());
        fullAccessCancel = new Button(this);
        fullAccessCancel.setText("Cancel");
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

    private void refreshFullAccess(LocalAdb.Status adb) {
        FullAccessRunner.State st = FullAccessRunner.state();
        boolean running = FullAccessRunner.running();
        boolean connected = adb != null && adb.connected();
        boolean confirming = fullAccessConfirm.getVisibility() == View.VISIBLE;
        String text = fullAccessNote != null ? fullAccessNote : st.text;
        fullAccessSection.setVisibility(running || st.result != null || !connected ? View.VISIBLE : View.GONE);
        fullAccessView.setText(text == null ? "Lets the server turn on USB debugging and allow its own key for you."
                : text);
        boolean showButton = !running && !connected && !confirming;
        if (!showButton && fullAccessButton.hasFocus()) fullAccessStop.requestFocus();
        fullAccessButton.setVisibility(showButton ? View.VISIBLE : View.GONE);
        fullAccessStop.setVisibility(running ? View.VISIBLE : View.GONE);
    }

    private View buildRemoteSection() {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(0, dp(16), 0, 0);
        section.addView(label("Remote control: Claude on your phone, from anywhere, through " + relayUrl));
        remoteStatusView = text("", 22, Typeface.DEFAULT, Color.WHITE);
        section.addView(remoteStatusView);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setGravity(Gravity.CENTER_VERTICAL);
        panel.setPadding(0, dp(12), 0, 0);
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(0, 0, dp(32), 0);
        words.addView(text("Scan the code with your phone, or open", 20, Typeface.DEFAULT, Color.WHITE));
        pairingUriView = text("", 22, Typeface.MONOSPACE, Color.WHITE);
        words.addView(pairingUriView);
        words.addView(text("and enter", 20, Typeface.DEFAULT, Color.WHITE));
        pairingCodeView = text("", 56, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), Color.rgb(0x4F, 0xD1, 0xC5));
        words.addView(pairingCodeView);
        panel.addView(words);
        qrView = new ImageView(this);
        panel.addView(qrView);
        pairingPanel = panel;
        section.addView(panel);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, dp(16), 0, 0);
        remoteButton = new Button(this);
        remoteButton.setOnClickListener(v -> toggleRemote());
        unpairButton = new Button(this);
        unpairButton.setOnClickListener(v -> unpair());
        buttons.addView(remoteButton);
        buttons.addView(unpairButton);
        section.addView(buttons);
        return section;
    }

    private void toggleRemote() {
        RelayLink link = McpServerService.relay();
        if (link == null) return;
        try {
            if (remoteOn(link.status())) link.disable();
            else link.enable();
            remoteNote = null;
        } catch (IOException e) {
            remoteNote = "Could not change remote control: " + e.getMessage();
        }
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
        if (relayUrl == null) return;
        RelayLink link = McpServerService.relay();
        RelayStatus s = link == null ? null : link.status();
        String note = remoteNote;
        remoteStatusView.setText((s == null ? "Start the server to use remote control" : s.text())
                + (note == null ? "" : "\n" + note));
        remoteButton.setEnabled(s != null);
        remoteButton.setText(s != null && remoteOn(s) ? "Turn off remote control" : "Turn on remote control");
        unpairButton.setVisibility(s != null && s.name != null ? View.VISIBLE : View.GONE);
        boolean armed = android.os.SystemClock.uptimeMillis() <= unpairArmedUntil;
        unpairButton.setText(armed ? "Press again: unpair this TV" : "Unpair");
        RelayPairing.Code code = s == null ? null : s.code;
        pairingPanel.setVisibility(code == null ? View.GONE : View.VISIBLE);
        if (code == null || code.verificationUriComplete.equals(shownQr)) return;
        shownQr = code.verificationUriComplete;
        pairingUriView.setText(code.verificationUri);
        pairingCodeView.setText(code.userCode);
        try {
            qrView.setImageBitmap(qrBitmap(code.verificationUriComplete));
            qrView.setVisibility(View.VISIBLE);
        } catch (IllegalArgumentException e) {
            qrView.setVisibility(View.GONE); // too long for a QR code: the typed code still works
        }
        scroll.post(() -> scroll.smoothScrollTo(0, remoteSection.getTop()));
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
        statusView.setText("Status: " + state + (ip == null ? "  (no network)" : "")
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
        TextView t = text(s, 18, Typeface.DEFAULT, Color.rgb(0xBC, 0xCC, 0xDC));
        t.setPadding(0, dp(20), 0, dp(4));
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

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
