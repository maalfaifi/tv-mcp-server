package app.androidtv.mcpserver.android;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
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

import app.androidtv.mcpserver.core.HomePage;
import app.androidtv.mcpserver.core.Pairing;
import app.androidtv.mcpserver.core.Secrets;
import app.androidtv.mcpserver.core.relay.AppRelease;
import app.androidtv.mcpserver.core.relay.QrCode;
import app.androidtv.mcpserver.core.relay.RelayLink;

/**
 * The server's own screen, branded "AskRemote": {@link HomePage} decides what it shows, this class draws that
 * and forwards presses, {@link TvUi} has the look. Starts the service.
 *
 * <p>Home page, remote control first (A25). Not paired: three steps, the pairing code (its last 4 letters stand out:
 * the website asks for them after a scan) and the QR code; with a relay URL and no pairing, pairing starts once on
 * open. Paired: the link's state and an example prompt. Then the buttons: "New code" (pairs, or a fresh code while
 * pairing; turns remote control on/off once paired), "Turn on accessibility" while the service is off (everything needs
 * it; opens the TV's Accessibility settings) and "More options". That reveals the options: server status, LAN URL, the
 * pairing token, the exact {@code claude mcp add} line, Refresh / Start-Stop / New token, the platform's own setup
 * ({@link PlatformSetup}, on a page of its own), and Unpair. No relay URL: the options start open. "New
 * token" replaces the pairing token (protocol/README.md section 5) after a second press, then restarts a running
 * server so the old token stops working at once and every client must register again. Unpair (second press within 5
 * s) deletes the pairing.
 *
 * <p>Each time it opens it asks the relay, once and without downloading, for the version it offers; a newer one shows an
 * update button beside the status, which hands the download to the Downloader app.
 *
 * <p>Agents never see or act on this screen: its window is secure (FLAG_SECURE: no screenshots), and while it is
 * resumed {@link #inFront()} makes the server refuse actions on it (core OwnScreen).
 */
public final class MainActivity extends Activity {
    private static final int REFRESH_MS = 1000;
    private static final int RESTART_DELAY_MS = 500;
    private static final int QR_MODULE_DP = 7;
    private static final String DOWNLOADER = "com.esaba.downloader";

    /** True between onResume and onPause: this screen is in front (read by the server's threads). */
    private static volatile boolean resumed;

    static boolean inFront() {
        return resumed;
    }

    private final PlatformSetup setup = PlatformFactory.setup();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, REFRESH_MS);
        }
    };

    /** What to show; this class draws it. */
    private HomePage page;
    private TvUi ui;
    private ScrollView scroll;
    private TvUi.SignView pillSign;
    private TextView pillText;
    private Button updateButton;
    private TextView updateNoteView;

    private View home;
    private View buttons;
    private Button remoteButton;
    private Button accessibilityButton;
    private Button moreButton;
    /** What to do in Settings, after the accessibility button opened it. */
    private TextView accessibilityNoteView;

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
    /** The verification URI the QR code shows, to redraw only when the code changes. */
    private String shownQr;

    private View options;
    private TextView statusView;
    private TextView urlView;
    private TextView tokenView;
    private TextView commandView;
    private Button refreshButton;
    private Button toggleButton;
    private Button tokenButton;
    private View unpairCard;
    private Button unpairButton;

    /** Opens the platform setup's page. */
    private Button setupButton;
    private View setupPage;
    private TextView setupTextView;
    private Button setupOpenButton;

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
        page = new HomePage(relayUrl != null);
        ui = new TvUi(this);
        getWindow().setBackgroundDrawable(Glass.backdrop(getResources())); // the window's: content scrolls over it
        setContentView(buildLayout());
        showOptions();
        focus(page.firstFocus());
    }

    @Override
    protected void onStart() {
        super.onStart();
        checkForUpdate();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        setup.visit();
        handler.post(refresher);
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
        updateNoteView = ui.note();
        updateNoteView.setVisibility(View.GONE);
        screen.addView(updateNoteView, ui.below(16));
        home = buildHome();
        screen.addView(home, ui.below(20));
        setupPage = buildSetupPage();
        setupPage.setVisibility(View.GONE);
        screen.addView(setupPage, ui.below(32));

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        // Scrolling to the focused control keeps it clear of the faded edge, so inside the overscan margin.
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(ui.dp(TvUi.SAFE_Y));
        scroll.addView(screen);
        return scroll;
    }

    private View buildHeader() {
        LinearLayout header = ui.row();
        header.addView(new TvUi.MarkView(this), ui.square(36));
        header.addView(ui.text("AskRemote", 24, TvUi.MEDIUM, Tokens.TEXT), ui.rest(12));
        updateButton = ui.button("", HomePage.Role.PLAIN, v -> update());
        updateButton.setMinHeight(0); // as tall as the status, which must not move when it shows
        updateButton.setMinimumHeight(0);
        updateButton.setPadding(ui.dp(18), ui.dp(6), ui.dp(18), ui.dp(6));
        updateButton.setVisibility(View.GONE);
        header.addView(updateButton, buttonGap());
        LinearLayout pill = ui.pill();
        pillSign = new TvUi.SignView(this);
        pill.addView(pillSign, ui.square(20));
        pillText = ui.text("", 20, TvUi.MEDIUM, Tokens.TEXT);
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
        remoteButton = ui.button("New code", HomePage.Role.MAIN, v -> remoteAction());
        remoteButton.setVisibility(View.GONE);
        accessibilityButton = ui.button("Turn on accessibility", HomePage.Role.PLAIN, v -> openAccessibility());
        moreButton = ui.button("", HomePage.Role.PLAIN, v -> toggleMore());
        for (Button b : new Button[] {remoteButton, accessibilityButton, moreButton}) row.addView(b, buttonGap());
        buttons = row;
        col.addView(buttons, ui.below(20));

        accessibilityNoteView = ui.note();
        col.addView(accessibilityNoteView, ui.below(16));

        options = buildOptions();
        col.addView(options, ui.below(16));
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
        words.addView(ui.text("Control this TV with your AI", 34, TvUi.MEDIUM, Tokens.TEXT));
        words.addView(step("1", "Scan the code with your phone"), ui.below(16));
        words.addView(step("2", "Sign in"), ui.below(10));
        words.addView(step("3", "Type the last 4 letters shown here"), ui.below(10));

        LinearLayout code = ui.row();
        codeHeadView = ui.text("", 52, TvUi.MONO, Tokens.MUTED);
        codeHeadView.setIncludeFontPadding(false);
        code.addView(codeHeadView);
        codeTailView = ui.chip("", 72, TvUi.MONO, Tokens.PRIMARY_CONTAINER, 16);
        codeTailView.setLetterSpacing(0.08f);
        codeTailView.setPadding(ui.dp(18), ui.dp(2), ui.dp(12), ui.dp(2)); // the last letter carries its own spacing
        code.addView(codeTailView, ui.after(10));
        words.addView(code, ui.below(16));

        pairingDetailView = ui.text("", 20, TvUi.REGULAR, Tokens.MUTED);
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
        row.addView(ui.chip(number, 18, TvUi.MEDIUM, Tokens.GLASS_RAISED, 14), ui.square(28));
        row.addView(ui.text(text, 22, TvUi.REGULAR, Tokens.TEXT), ui.rest(14));
        return row;
    }

    private View buildLinkPanel() {
        LinearLayout card = ui.card(ui.column(), 28);
        LinearLayout state = ui.row();
        linkSign = new TvUi.SignView(this);
        state.addView(linkSign, ui.square(56));
        LinearLayout words = ui.column();
        linkTitleView = ui.text("", 38, TvUi.MEDIUM, Tokens.TEXT);
        words.addView(linkTitleView);
        linkDetailView = ui.text("", 20, TvUi.REGULAR, Tokens.MUTED);
        words.addView(linkDetailView, ui.below(2));
        state.addView(words, ui.rest(20));
        card.addView(state, ui.below(0));

        LinearLayout prompt = ui.raisedCard(ui.column(), 20);
        prompt.addView(ui.text("Ask Claude, ChatGPT or Gemini", 20, TvUi.REGULAR, Tokens.MUTED));
        prompt.addView(ui.text("\u201cPlay lofi on YouTube.\u201d", 30, TvUi.MEDIUM, Tokens.PRIMARY), ui.below(2));
        promptCard = prompt;
        card.addView(promptCard, ui.below(24));
        return card;
    }

    private View buildOptions() {
        LinearLayout section = ui.column();
        section.addView(buildLocalNetwork(), ui.below(0));
        setupButton = ui.button(setup.title(), HomePage.Role.PLAIN, v -> showSetup(true));
        section.addView(optionCard("Optional: more control over this TV.", setupButton), ui.below(16));
        unpairButton = ui.button("", HomePage.Role.RISKY, v -> unpair());
        unpairCard = optionCard("Unpair: your AI can no longer reach this TV.", unpairButton);
        section.addView(unpairCard, ui.below(16));
        return section;
    }

    /** One option: what it does, and its button. */
    private View optionCard(String text, Button button) {
        LinearLayout card = ui.card(ui.row(), 20);
        card.addView(ui.text(text, 20, TvUi.REGULAR, Tokens.TEXT), ui.rest(4));
        card.addView(button, ui.after(16));
        return card;
    }

    private View buildLocalNetwork() {
        LinearLayout card = ui.card(ui.column(), 24);
        card.addView(ui.text("Local network", 24, TvUi.MEDIUM, Tokens.TEXT));
        card.addView(ui.text("For Claude Code on a computer on this Wi-Fi: run the command there once.", 20,
                TvUi.REGULAR, Tokens.MUTED), ui.below(2));
        statusView = detail(card, "Server", TvUi.REGULAR, 20);
        urlView = detail(card, "Address", TvUi.MONO, 20);
        tokenView = detail(card, "Token", TvUi.MONO, 20);
        tokenView.setTextColor(Tokens.PRIMARY);
        commandView = detail(card, "Command", TvUi.MONO, 18);

        LinearLayout row = ui.row();
        refreshButton = ui.button("Refresh", HomePage.Role.PLAIN, v -> refresh());
        toggleButton = ui.button("", HomePage.Role.PLAIN, v -> {
            if (McpServerService.status().running) McpServerService.stop(this);
            else McpServerService.start(this);
            handler.postDelayed(this::refresh, 300);
        });
        tokenButton = ui.button("", HomePage.Role.RISKY, v -> newToken());
        for (Button b : new Button[] {refreshButton, toggleButton, tokenButton}) row.addView(b, buttonGap());
        card.addView(row, ui.below(16));
        return card;
    }

    /** Adds a "label  value" line and returns the value's view. */
    private TextView detail(LinearLayout card, String label, Typeface face, int sp) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.TOP);
        TextView name = ui.text(label, 20, TvUi.REGULAR, Tokens.MUTED);
        name.setWidth(ui.dp(112));
        row.addView(name);
        TextView value = ui.text("", sp, face, Tokens.TEXT);
        row.addView(value, ui.rest(0));
        card.addView(row, ui.below(8));
        return value;
    }

    private View buildSetupPage() {
        LinearLayout card = ui.card(ui.column(), 32);
        card.addView(ui.text(setup.title(), 34, TvUi.MEDIUM, Tokens.TEXT));
        setupTextView = ui.text("", 24, TvUi.REGULAR, Tokens.MUTED);
        card.addView(setupTextView, ui.below(12));

        LinearLayout choices = ui.row();
        setupOpenButton = ui.button("", HomePage.Role.MAIN, v -> {
            page.setupOpened(setup.open(this));
            refresh();
        });
        choices.addView(setupOpenButton, buttonGap());
        choices.addView(ui.button("Back", HomePage.Role.PLAIN, v -> showSetup(false)));
        card.addView(choices, ui.below(28));
        return card;
    }

    // Update.

    private void checkForUpdate() {
        String relay = relayUrl;
        if (relay == null) return;
        new Thread(() -> {
            String version;
            try {
                version = AppRelease.version(relay);
            } catch (IOException e) {
                return; // asked again when the screen next opens
            }
            handler.post(() -> {
                page.released(version, McpServerService.versionName(this));
                refreshUpdate();
            });
        }, "tvmcp-update-check").start();
    }

    private void update() {
        String url = AppRelease.url(relayUrl);
        boolean downloading = true;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(DOWNLOADER));
        } catch (ActivityNotFoundException | SecurityException e) {
            downloading = false;
        }
        page.updatePressed(url, downloading);
        refreshUpdate();
    }

    private void refreshUpdate() {
        HomePage.Button b = page.updateButton();
        if (b == null && updateButton.hasFocus()) focus(HomePage.Focus.MORE);
        show(updateButton, b != null);
        if (b != null) show(updateButton, b);
        String note = b == null ? null : page.updateNote();
        updateNoteView.setText(note);
        show(updateNoteView, note != null);
    }

    // More options.

    private void toggleMore() {
        page.toggleOptions();
        showOptions();
        boolean show = page.optionsOpen();
        // The buttons stay in view at the top, with the focus on "Fewer options".
        scroll.post(() -> scroll.smoothScrollTo(0, show ? home.getTop() + buttons.getTop() - ui.dp(TvUi.SAFE_Y) : 0));
    }

    private void showOptions() {
        show(options, page.optionsOpen());
        moreButton.setText(page.optionsButton());
    }

    // Drawing what the page says.

    private static void show(View v, boolean visible) {
        v.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void show(Button b, HomePage.Button as) {
        b.setText(as.text);
        ui.setRole(b, as.role);
    }

    private void show(HomePage.Pill pill) {
        pillSign.show(pill.sign);
        pillText.setText(pill.text);
    }

    /** to: null leaves the focus. */
    private void focus(HomePage.Focus to) {
        if (to == null) return;
        switch (to) {
            case REMOTE:
                remoteButton.requestFocus();
                break;
            case ACCESSIBILITY:
                accessibilityButton.requestFocus();
                break;
            case MORE:
                moreButton.requestFocus();
                break;
            default:
                refreshButton.requestFocus();
        }
    }

    // Accessibility.

    private void openAccessibility() {
        String problem = SettingsPage.open(this, Settings.ACTION_ACCESSIBILITY_SETTINGS, "Accessibility");
        page.accessibilityOpened(problem);
        refresh();
    }

    private void refreshAccessibility() {
        HomePage.Accessibility a = page.accessibility(TvAccessibilityService.get() != null,
                accessibilityButton.hasFocus());
        focus(a.focus);
        show(accessibilityButton, a.button);
        accessibilityNoteView.setText(a.note);
        show(accessibilityNoteView, a.note != null);
        if (a.newNote) {
            scroll.post(() -> accessibilityNoteView.requestRectangleOnScreen(
                    new Rect(0, 0, accessibilityNoteView.getWidth(), accessibilityNoteView.getHeight())));
        }
    }

    // The platform's setup.

    @Override
    public void onBackPressed() {
        if (page.setupOpen()) showSetup(false);
        else super.onBackPressed();
    }

    /** Opens or closes its page. */
    private void showSetup(boolean open) {
        page.showSetup(open);
        show(home, !open);
        show(setupPage, open);
        refresh();
        (open ? setupOpenButton : setupButton).requestFocus();
    }

    private void refreshSetup() {
        setup.refresh(this);
        if (!page.setupOpen()) return;
        setupTextView.setText(page.setupText(setup.explanation(this)));
        setupOpenButton.setText(setup.openAction(this));
    }

    // Remote control.

    private void remoteAction() {
        RelayLink link = McpServerService.relay();
        if (link == null) return;
        page.remotePressed(link);
        shownQr = null;
        refresh();
    }

    private void unpair() {
        RelayLink link = McpServerService.relay();
        if (link == null) return;
        if (!page.unpairPressed(SystemClock.uptimeMillis())) {
            refresh();
            return;
        }
        new Thread(() -> {
            page.unpair(link);
            handler.post(this::refresh);
        }, "tvmcp-unpair").start();
    }

    private void refreshRemote() {
        if (relayUrl == null) {
            show(page.localPill(McpServerService.status().running));
            return;
        }
        HomePage.Remote r = page.remote(McpServerService.relay(), SystemClock.uptimeMillis());
        show(r.pill);
        show(pairingPanel, r.pairing);
        show(linkPanel, !r.pairing);
        if (r.pairing) {
            codeHeadView.setText(r.codeHead);
            codeTailView.setText(r.codeTail);
            pairingDetailView.setText(r.detail);
            showQr(r.qr);
        } else {
            linkSign.show(r.pill.sign);
            linkTitleView.setText(r.title);
            linkDetailView.setText(r.detail);
            show(promptCard, r.pill.sign == HomePage.Sign.READY);
        }
        show(remoteButton, r.button != null);
        if (r.button != null) show(remoteButton, r.button);
        focus(page.remoteFocus(r, remoteButton.hasFocus()));
        show(unpairCard, r.paired);
        show(unpairButton, r.unpair);
    }

    /** Drawn only when it changes. */
    private void showQr(String text) {
        if (text == null) {
            shownQr = null;
            qrView.setVisibility(View.GONE);
            return;
        }
        if (text.equals(shownQr)) return;
        shownQr = text;
        try {
            qrView.setImageBitmap(qrBitmap(text, ui.dp(QR_MODULE_DP)));
            qrView.setVisibility(View.VISIBLE);
        } catch (IllegalArgumentException e) {
            qrView.setVisibility(View.GONE); // too long for a QR code: the typed code still works
        }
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

    private void newToken() {
        if (!page.newToken(getFilesDir(), SystemClock.uptimeMillis())) {
            refresh();
            return;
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
        statusView.setText(page.serverStatus(s.running, s.error, ip, setup.status()));
        urlView.setText(Pairing.url(host, McpServerService.PORT));
        tokenView.setText(token);
        commandView.setText(Pairing.claudeCommand(host, McpServerService.PORT, token));
        toggleButton.setText(page.serverButton(s.running));
        show(tokenButton, page.tokenButton(SystemClock.uptimeMillis()));
        refreshAccessibility();
        refreshSetup();
        refreshRemote();
    }
}
