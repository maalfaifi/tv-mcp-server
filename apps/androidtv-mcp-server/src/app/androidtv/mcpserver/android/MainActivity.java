package app.androidtv.mcpserver.android;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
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
 * The server's own screen, branded "TV MCP": state and actions; {@link TvUi} has the look. Starts the service.
 *
 * <p>Home page, remote control first (A25). Not paired: three steps, the pairing code (its last 4 letters stand out:
 * the website asks for them after a scan) and the QR code; with a relay URL and no pairing, pairing starts once on
 * open. Paired: the link's state and an example prompt. Then the buttons: "New code" (pairs, or a fresh code while
 * pairing; turns remote control on/off once paired), "Allow full access" and "More options". More options reveals the
 * local section: server status, LAN URL, the pairing token, the exact {@code claude mcp add} line, Refresh /
 * Start-Stop / New token, and Unpair. No relay URL: the local section starts open. "New token" replaces the pairing
 * token (protocol/README.md section 5) after a second press, then restarts a running server so the old token stops
 * working at once and every client must register again. Unpair (second press within 5 s) deletes the pairing.
 *
 * <p>"Allow full access" (shown while the local ADB link is not connected) has the screen to itself while it asks for
 * confirmation and while it runs: the server then turns on Developer options and USB debugging and accepts the prompt
 * for its own key ({@link FullAccessRunner}). Only this button starts it.
 *
 * <p>Agents never see or act on this screen: its window is secure (FLAG_SECURE: no screenshots), and while it is
 * resumed {@link #inFront()} makes the server refuse actions on it (core OwnScreen).
 */
public final class MainActivity extends Activity {
    private static final int REFRESH_MS = 1000;
    /** The second press of "New token" or "Unpair" must come within this. */
    private static final int CONFIRM_MS = 5000;
    private static final int RESTART_DELAY_MS = 500;
    private static final int QR_MODULE_DP = 7;
    /** What the website asks for after a scan (relay pages/pair.ts). */
    private static final int CODE_TAIL = 4;

    static final String FULL_ACCESS_CONFIRM = "Turns on Developer options and USB debugging so the server can use the "
            + "TV's own ADB: all keys, screenshots, playback. Turn off any time in Settings → Device Preferences → "
            + "Developer options.";

    /** True between onResume and onPause: this screen is in front (read by the server's threads). */
    private static volatile boolean resumed;

    static boolean inFront() {
        return resumed;
    }

    /** What the screen shows: everything, or full access asking for confirmation or running. */
    private enum Page { HOME, CONFIRM, SETUP }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, REFRESH_MS);
        }
    };

    private TvUi ui;
    private ScrollView scroll;
    private TvUi.SignView pillSign;
    private TextView pillText;

    private Page page = Page.HOME;
    private View home;
    private View buttons;
    private Button remoteButton;
    private Button fullAccessButton;
    private Button moreButton;

    /** The relay base URL; null hides remote control. */
    private String relayUrl;
    private View pairingPanel;
    private TextView codeHeadView;
    private TextView codeTailView;
    private TextView pairingDetailView;
    private ImageView qrView;
    private View linkPanel;
    private TvUi.SignView linkSign;
    private TextView linkTitleView;
    private TextView linkDetailView;
    private View promptCard;
    private volatile String remoteNote;
    /** Pairing starts by itself at most once per screen. */
    private boolean autoPairTried;
    /** The verification URI the QR code shows, to redraw only when the code changes. */
    private String shownQr;
    /** Whether the TV was paired at the last refresh, to move the focus when that changes; null until known. */
    private Boolean shownPaired;

    private View localSection;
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
    private View unpairCard;
    private Button unpairButton;
    private long unpairArmedUntil;

    private View setupCard;
    private TextView setupTitleView;
    private TextView setupTextView;
    private View confirmButtons;
    private Button fullAccessCancel;
    private Button fullAccessStop;
    private boolean confirming;
    private boolean adbKicked;
    /** Why full access cannot start (accessibility off, server stopped), or how its last run ended. */
    private TextView fullAccessNoteView;
    private String fullAccessNote;
    /** The note on screen, to scroll to a new one. */
    private String shownNote = FullAccessRunner.state().text;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE); // the token is on screen: no screenshots
        McpServerService.start(this);
        try {
            relayUrl = McpServerService.relayUrl(this);
        } catch (IOException e) {
            relayUrl = null;
        }
        ui = new TvUi(this);
        setContentView(buildLayout());
        showLocal(relayUrl == null);
        // With remote control, until the link's state is known: see refreshRemote.
        (relayUrl == null ? refreshButton : moreButton).requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        handler.post(refresher);
        adbKicked = false;
    }

    @Override
    protected void onPause() {
        resumed = false;
        handler.removeCallbacks(refresher);
        super.onPause();
    }

    // Layout.

    private View buildLayout() {
        LinearLayout screen = ui.column();
        screen.setPadding(ui.dp(TvUi.SAFE_X), ui.dp(TvUi.SAFE_Y), ui.dp(TvUi.SAFE_X), ui.dp(TvUi.SAFE_Y));
        screen.addView(buildHeader());
        home = buildHome();
        screen.addView(home, ui.below(20));
        setupCard = buildSetupCard();
        setupCard.setVisibility(View.GONE);
        screen.addView(setupCard, ui.below(32));

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(TvUi.BG);
        // Scrolling to the focused control keeps it clear of the faded edge, so inside the overscan margin.
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(ui.dp(TvUi.SAFE_Y));
        scroll.addView(screen);
        return scroll;
    }

    private View buildHeader() {
        LinearLayout header = ui.row();
        header.addView(new TvUi.MarkView(this), ui.square(36));
        header.addView(ui.text("TV MCP", 24, TvUi.MEDIUM, TvUi.TEXT), ui.rest(12));
        LinearLayout pill = ui.row();
        pill.setBackground(ui.rounded(TvUi.SURFACE_2, 20));
        pill.setPadding(ui.dp(14), ui.dp(6), ui.dp(18), ui.dp(6));
        pillSign = new TvUi.SignView(this);
        pill.addView(pillSign, ui.square(20));
        pillText = ui.text("", 20, TvUi.MEDIUM, TvUi.TEXT);
        pill.addView(pillText, ui.after(10));
        header.addView(pill, ui.after(0));
        return header;
    }

    private View buildHome() {
        LinearLayout col = ui.column();
        pairingPanel = buildPairingPanel();
        pairingPanel.setVisibility(View.GONE);
        col.addView(pairingPanel, ui.below(0));
        linkPanel = buildLinkPanel();
        linkPanel.setVisibility(relayUrl == null ? View.GONE : View.VISIBLE);
        col.addView(linkPanel, ui.below(0));

        LinearLayout row = ui.row();
        remoteButton = ui.button("New code", TvUi.Role.MAIN, v -> remoteAction());
        remoteButton.setVisibility(View.GONE);
        fullAccessButton = ui.button("Allow full access", TvUi.Role.PLAIN, v -> askFullAccess());
        moreButton = ui.button("", TvUi.Role.PLAIN, v -> toggleMore());
        for (Button b : new Button[] {remoteButton, fullAccessButton, moreButton}) row.addView(b, buttonGap());
        buttons = row;
        col.addView(buttons, ui.below(20));

        fullAccessNoteView = ui.text("", 20, TvUi.REGULAR, TvUi.TEXT);
        fullAccessNoteView.setBackground(ui.rounded(TvUi.SURFACE, 24));
        fullAccessNoteView.setPadding(ui.dp(24), ui.dp(16), ui.dp(24), ui.dp(16));
        col.addView(fullAccessNoteView, ui.below(16));

        localSection = buildLocalSection();
        col.addView(localSection, ui.below(16));
        return col;
    }

    /** Trailing, not leading: a hidden first button must not indent the row. */
    private LinearLayout.LayoutParams buttonGap() {
        LinearLayout.LayoutParams lp = ui.after(0);
        lp.setMarginEnd(ui.dp(16));
        return lp;
    }

    private View buildPairingPanel() {
        LinearLayout words = ui.column();
        words.addView(ui.text("Control this TV with your AI", 34, TvUi.MEDIUM, TvUi.TEXT));
        words.addView(step("1", "Scan the code with your phone"), ui.below(16));
        words.addView(step("2", "Sign in"), ui.below(10));
        words.addView(step("3", "Type the last 4 letters shown here"), ui.below(10));

        LinearLayout code = ui.row();
        codeHeadView = ui.text("", 52, TvUi.MONO, TvUi.MUTED);
        codeHeadView.setIncludeFontPadding(false);
        code.addView(codeHeadView);
        codeTailView = ui.chip("", 72, TvUi.MONO, 16);
        codeTailView.setLetterSpacing(0.08f);
        codeTailView.setPadding(ui.dp(18), ui.dp(2), ui.dp(12), ui.dp(2)); // the last letter carries its own spacing
        code.addView(codeTailView, ui.after(10));
        words.addView(code, ui.below(16));

        pairingDetailView = ui.text("", 20, TvUi.REGULAR, TvUi.MUTED);
        words.addView(pairingDetailView, ui.below(10));

        LinearLayout panel = ui.row();
        panel.addView(words, ui.rest(0));
        qrView = ui.qrCard();
        qrView.setContentDescription("QR code to pair this TV");
        panel.addView(qrView, ui.after(32));
        return panel;
    }

    private View step(String number, String text) {
        LinearLayout row = ui.row();
        row.addView(ui.chip(number, 18, TvUi.MEDIUM, 14), ui.square(28));
        row.addView(ui.text(text, 22, TvUi.REGULAR, TvUi.TEXT), ui.rest(14));
        return row;
    }

    private View buildLinkPanel() {
        LinearLayout card = ui.card(ui.column(), TvUi.SURFACE, 28);
        LinearLayout state = ui.row();
        linkSign = new TvUi.SignView(this);
        state.addView(linkSign, ui.square(56));
        LinearLayout words = ui.column();
        linkTitleView = ui.text("", 38, TvUi.MEDIUM, TvUi.TEXT);
        words.addView(linkTitleView);
        linkDetailView = ui.text("", 20, TvUi.REGULAR, TvUi.MUTED);
        words.addView(linkDetailView, ui.below(2));
        state.addView(words, ui.rest(20));
        card.addView(state, ui.below(0));

        LinearLayout prompt = ui.card(ui.column(), TvUi.SURFACE_2, 20);
        prompt.addView(ui.text("Ask Claude, ChatGPT or Gemini", 20, TvUi.REGULAR, TvUi.MUTED));
        prompt.addView(ui.text("\u201cPlay lofi on YouTube.\u201d", 30, TvUi.MEDIUM, TvUi.PRIMARY), ui.below(2));
        promptCard = prompt;
        card.addView(promptCard, ui.below(24));
        return card;
    }

    private View buildLocalSection() {
        LinearLayout card = ui.card(ui.column(), TvUi.SURFACE, 24);
        card.addView(ui.text("Local network", 24, TvUi.MEDIUM, TvUi.TEXT));
        card.addView(ui.text("For Claude Code on a computer on this Wi-Fi: run the command there once.", 20,
                TvUi.REGULAR, TvUi.MUTED), ui.below(2));
        statusView = detail(card, "Server", TvUi.REGULAR, 20);
        urlView = detail(card, "Address", TvUi.MONO, 20);
        tokenView = detail(card, "Token", TvUi.MONO, 20);
        tokenView.setTextColor(TvUi.PRIMARY);
        commandView = detail(card, "Command", TvUi.MONO, 18);

        LinearLayout row = ui.row();
        refreshButton = ui.button("Refresh", TvUi.Role.PLAIN, v -> refresh());
        toggleButton = ui.button("", TvUi.Role.PLAIN, v -> {
            if (McpServerService.status().running) McpServerService.stop(this);
            else McpServerService.start(this);
            handler.postDelayed(this::refresh, 300);
        });
        tokenButton = ui.button("", TvUi.Role.RISKY, v -> newToken());
        for (Button b : new Button[] {refreshButton, toggleButton, tokenButton}) row.addView(b, buttonGap());
        card.addView(row, ui.below(16));

        LinearLayout unpair = ui.card(ui.row(), TvUi.SURFACE, 20);
        unpair.addView(ui.text("Unpair: your AI can no longer reach this TV.", 20, TvUi.REGULAR, TvUi.TEXT), ui.rest(4));
        unpairButton = ui.button("", TvUi.Role.RISKY, v -> unpair());
        unpair.addView(unpairButton, ui.after(16));
        unpairCard = unpair;

        LinearLayout section = ui.column();
        section.addView(card, ui.below(0));
        section.addView(unpairCard, ui.below(16));
        return section;
    }

    /** Adds a "label  value" line and returns the value's view. */
    private TextView detail(LinearLayout card, String label, Typeface face, int sp) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.TOP);
        TextView name = ui.text(label, 20, TvUi.REGULAR, TvUi.MUTED);
        name.setWidth(ui.dp(112));
        row.addView(name);
        TextView value = ui.text("", sp, face, TvUi.TEXT);
        row.addView(value, ui.rest(0));
        card.addView(row, ui.below(8));
        return value;
    }

    private View buildSetupCard() {
        LinearLayout card = ui.card(ui.column(), TvUi.SURFACE, 32);
        setupTitleView = ui.text("", 34, TvUi.MEDIUM, TvUi.TEXT);
        card.addView(setupTitleView);
        setupTextView = ui.text("", 24, TvUi.REGULAR, TvUi.MUTED);
        card.addView(setupTextView, ui.below(12));

        LinearLayout choices = ui.row();
        choices.addView(ui.button("Continue", TvUi.Role.MAIN, v -> startFullAccess()), buttonGap());
        fullAccessCancel = ui.button("Cancel", TvUi.Role.PLAIN, v -> closeFullAccessConfirm());
        choices.addView(fullAccessCancel);
        confirmButtons = choices;
        card.addView(confirmButtons, ui.below(28));
        fullAccessStop = ui.button("Cancel setup", TvUi.Role.PLAIN, v -> FullAccessRunner.cancel());
        LinearLayout.LayoutParams lp = ui.after(0);
        lp.topMargin = ui.dp(28);
        card.addView(fullAccessStop, lp);
        return card;
    }

    // More options.

    private void toggleMore() {
        boolean show = localSection.getVisibility() != View.VISIBLE;
        showLocal(show);
        // The buttons stay in view at the top, with the focus on "Fewer options".
        scroll.post(() -> scroll.smoothScrollTo(0, show ? home.getTop() + buttons.getTop() - ui.dp(TvUi.SAFE_Y) : 0));
    }

    private void showLocal(boolean show) {
        localSection.setVisibility(show ? View.VISIBLE : View.GONE);
        moreButton.setText(show ? "Fewer options" : "More options");
    }

    // Full access.

    /** The button: explains what is missing, else asks for confirmation (Cancel focused). */
    private void askFullAccess() {
        fullAccessNote = null;
        if (TvAccessibilityService.get() == null) {
            fullAccessNote = app.androidtv.mcpserver.core.FullAccessSetup.BY_HAND_ACCESSIBILITY;
        } else if (!McpServerService.status().running) {
            fullAccessNote = "Start the server first.";
        } else {
            confirming = true;
        }
        refresh();
    }

    private void closeFullAccessConfirm() {
        confirming = false;
        refresh();
    }

    private void startFullAccess() {
        confirming = false;
        fullAccessNote = null;
        FullAccessRunner.start(this);
        refresh();
    }

    @Override
    public void onBackPressed() {
        if (confirming) {
            closeFullAccessConfirm();
        } else if (FullAccessRunner.running()) {
            FullAccessRunner.cancel();
        } else {
            super.onBackPressed();
        }
    }

    private void refreshFullAccess(LocalAdb.Status adb) {
        // Full access granted earlier: the link connects lazily, so connect once per visit (else "Allow" shows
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
        boolean busy = adb != null && LocalAdb.CONNECTING.equals(adb.state);
        boolean showButton = !running && !connected && !busy;
        if (!showButton && fullAccessButton.hasFocus()) moreButton.requestFocus();
        fullAccessButton.setVisibility(showButton ? View.VISIBLE : View.GONE);

        if (running) setupTextView.setText(st.text);
        Page next = confirming ? Page.CONFIRM : running ? Page.SETUP : Page.HOME;
        if (next != page) showPage(next);

        String note = running ? null : fullAccessNote != null ? fullAccessNote : st.text;
        fullAccessNoteView.setText(note);
        fullAccessNoteView.setVisibility(note == null ? View.GONE : View.VISIBLE);
        if (note != null && !note.equals(shownNote)) {
            scroll.post(() -> fullAccessNoteView.requestRectangleOnScreen(
                    new Rect(0, 0, fullAccessNoteView.getWidth(), fullAccessNoteView.getHeight())));
        }
        shownNote = note;
    }

    /** Shows a page and puts the focus on its safe choice. */
    private void showPage(Page next) {
        page = next;
        home.setVisibility(next == Page.HOME ? View.VISIBLE : View.GONE);
        setupCard.setVisibility(next == Page.HOME ? View.GONE : View.VISIBLE);
        confirmButtons.setVisibility(next == Page.CONFIRM ? View.VISIBLE : View.GONE);
        fullAccessStop.setVisibility(next == Page.SETUP ? View.VISIBLE : View.GONE);
        switch (next) {
            case CONFIRM:
                setupTitleView.setText("Allow full access?");
                setupTextView.setText(FULL_ACCESS_CONFIRM);
                fullAccessCancel.requestFocus();
                break;
            case SETUP:
                setupTitleView.setText("Setting up full access");
                fullAccessStop.requestFocus();
                break;
            default:
                optionalAction().requestFocus();
        }
    }

    /** What is left to do once remote control works: full access, else nothing that changes anything. */
    private Button optionalAction() {
        return fullAccessButton.getVisibility() == View.VISIBLE ? fullAccessButton : moreButton;
    }

    // Remote control.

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
                remoteNote = "Unpaired. Press New code to pair again.";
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
            boolean running = McpServerService.status().running;
            setPill(running ? TvUi.Sign.READY : TvUi.Sign.OFF, running ? "On your local network" : "Server not running");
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
        boolean paired = s != null && s.name != null;
        String note = remoteNote == null ? "" : "\n" + remoteNote;
        pairingPanel.setVisibility(s != null && !paired ? View.VISIBLE : View.GONE);
        linkPanel.setVisibility(s == null || paired ? View.VISIBLE : View.GONE);
        if (s == null) {
            showLink(TvUi.Sign.OFF, "Server not running", "Server not running",
                    "Remote control needs it: More options, then Start server." + note);
        } else if (paired) {
            showPaired(s, note);
        } else {
            showPairing(s, note);
        }

        remoteButton.setVisibility(s == null ? View.GONE : View.VISIBLE);
        if (s != null) {
            boolean turnsOff = paired && remoteOn(s);
            remoteButton.setText(!paired ? "New code" : turnsOff ? "Turn off remote control" : "Turn on remote control");
            ui.setRole(remoteButton, turnsOff ? TvUi.Role.PLAIN : TvUi.Role.MAIN);
            // First look, or just paired: the main action, never "Turn off" under a thumb about to press OK.
            if (page == Page.HOME && (shownPaired == null || (paired != shownPaired && remoteButton.hasFocus()))) {
                (turnsOff ? optionalAction() : remoteButton).requestFocus();
            }
            if (page == Page.HOME) shownPaired = paired;
        }
        unpairCard.setVisibility(paired ? View.VISIBLE : View.GONE);
        boolean armed = android.os.SystemClock.uptimeMillis() <= unpairArmedUntil;
        unpairButton.setText(armed ? "Press again: unpair this TV" : "Unpair");
        ui.setRole(unpairButton, armed ? TvUi.Role.ARMED : TvUi.Role.RISKY);
    }

    private void showPaired(RelayStatus s, String note) {
        String detail = s.text() + note;
        switch (s.state) {
            case CONNECTED:
                showLink(TvUi.Sign.READY, "Ready", s.name + " is ready", detail);
                break;
            case CONNECTING:
                showLink(TvUi.Sign.WAITING, "Connecting", "Connecting\u2026", detail);
                break;
            case OFF:
                showLink(TvUi.Sign.OFF, "Remote control off", "Remote control is off", detail);
                break;
            default:
                showLink(TvUi.Sign.PROBLEM, "Offline", s.name + " is offline", detail);
        }
    }

    private void showLink(TvUi.Sign sign, String pill, String title, String detail) {
        setPill(sign, pill);
        linkSign.show(sign);
        linkTitleView.setText(title);
        linkDetailView.setText(detail);
        promptCard.setVisibility(sign == TvUi.Sign.READY ? View.VISIBLE : View.GONE);
    }

    private void showPairing(RelayStatus s, String note) {
        RelayPairing.Code code = s.code;
        if (s.state == RelayStatus.State.PAIRING) {
            setPill(TvUi.Sign.WAITING, code == null ? "Getting a code" : "Waiting for your phone");
        } else {
            setPill(TvUi.Sign.OFF, "Not paired");
        }
        String letters = code == null ? "····-····" : code.userCode;
        int tail = Math.max(0, letters.length() - CODE_TAIL);
        codeHeadView.setText(letters.substring(0, tail));
        codeTailView.setText(letters.substring(tail));
        pairingDetailView.setText((code == null ? s.text()
                : "Or open " + host(code.verificationUri) + " and type the whole code.") + note);
        if (code == null) {
            shownQr = null;
            qrView.setVisibility(View.GONE);
            return;
        }
        if (code.verificationUriComplete.equals(shownQr)) return;
        shownQr = code.verificationUriComplete;
        try {
            qrView.setImageBitmap(qrBitmap(code.verificationUriComplete, ui.dp(QR_MODULE_DP)));
            qrView.setVisibility(View.VISIBLE);
        } catch (IllegalArgumentException e) {
            qrView.setVisibility(View.GONE); // too long for a QR code: the typed code still works
        }
    }

    private void setPill(TvUi.Sign sign, String text) {
        pillSign.show(sign);
        pillText.setText(text);
    }

    /** "https://host/path" -> "host/path" for the screen. */
    private static String host(String url) {
        String h = url.replaceFirst("^https?://", "");
        return h.endsWith("/") ? h.substring(0, h.length() - 1) : h;
    }

    /** Dark modules on white with the 4-module quiet zone, {@code px} pixels per module. */
    private static Bitmap qrBitmap(String text, int px) {
        QrCode q = QrCode.encode(text.getBytes(StandardCharsets.UTF_8));
        int side = (q.size + 8) * px;
        int[] pixels = new int[side * side];
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                int mx = x / px - 4;
                int my = y / px - 4;
                boolean dark = mx >= 0 && my >= 0 && mx < q.size && my < q.size && q.get(mx, my);
                pixels[y * side + x] = dark ? Color.BLACK : Color.WHITE;
            }
        }
        return Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888);
    }

    // Local network.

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
        statusView.setText(state + (ip == null ? " (no network)" : "")
                + (adb == null ? "" : " · Local ADB (keys, screenshots): " + adb.state)
                + (tokenNote == null ? "" : "\n" + tokenNote));
        urlView.setText(Pairing.url(host, McpServerService.PORT));
        tokenView.setText(token);
        commandView.setText(Pairing.claudeCommand(host, McpServerService.PORT, token));
        toggleButton.setText(s.running ? "Stop server" : "Start server");
        boolean armed = android.os.SystemClock.uptimeMillis() <= tokenArmedUntil;
        tokenButton.setText(armed ? "Press again: all clients lose access" : "New token");
        ui.setRole(tokenButton, armed ? TvUi.Role.ARMED : TvUi.Role.RISKY);
        refreshFullAccess(adb);
        refreshRemote();
    }
}
