package app.androidtv.mcpserver.android;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;

import app.androidtv.mcpserver.core.Pairing;
import app.androidtv.mcpserver.core.LocalAdb;
import app.androidtv.mcpserver.core.Secrets;

/**
 * The server's own screen: server status, LAN URL, the pairing token in large text, and the exact
 * {@code claude mcp add} line. Starts the service. A few buttons keep it D-pad navigable. "New token" replaces the
 * pairing token (protocol/README.md section 5) after a second press, then restarts a running server so the old
 * token stops working at once and every client must register again.
 */
public final class MainActivity extends Activity {
    private static final int REFRESH_MS = 1000;
    /** The second press of "New token" must come within this. */
    private static final int CONFIRM_MS = 5000;
    private static final int RESTART_DELAY_MS = 500;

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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        McpServerService.start(this);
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

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(col);
        return scroll;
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
