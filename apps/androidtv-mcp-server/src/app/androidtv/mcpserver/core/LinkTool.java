package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.Map;

/**
 * tv_open_link: a VIEW intent, after the safety floor's link check (section 9.2). Only web links and a few known
 * TV app schemes are opened ({@link #SCHEMES}); intent:, content:, file:, javascript: and the rest are refused
 * with bad-args (a server rule: they can reach components and data no web link should).
 */
public final class LinkTool implements Tool {
    /**
     * Schemes tv_open_link opens: the web, YouTube's and Netflix's app schemes, the Play Store, and "settings:"
     * (always needs confirmation).
     */
    static final java.util.List<String> SCHEMES = java.util.Collections.unmodifiableList(java.util.Arrays.asList(
            "https", "http", "vnd.youtube", "youtube", "nflx", "market", "settings"));

    private final TvState tv;

    public LinkTool(TvState tv) {
        this.tv = tv;
    }

    @Override
    public ToolResult call(Map<String, Object> arguments) throws Exception {
        Args a = new Args("open_link", arguments, "uri", "package", "confirmed", "screenshot");
        String uri = a.string("uri", true, 2048);
        String pkg = a.string("package", false, 200);
        boolean confirmed = a.bool("confirmed", false);
        boolean screenshot = a.bool("screenshot", false);
        int colon = uri.indexOf(':');
        if (colon < 1 || !uri.substring(0, colon).matches("[A-Za-z][A-Za-z0-9+.-]*")) {
            throw a.bad("uri needs a scheme, e.g. https://www.youtube.com/results?search_query=lofi");
        }
        String scheme = uri.substring(0, colon).toLowerCase(java.util.Locale.ROOT);
        if (!SCHEMES.contains(scheme)) {
            throw a.bad("the \"" + Text.clip(scheme, 40) + ":\" scheme is not opened; use an https link "
                    + "(e.g. https://www.youtube.com/results?search_query=lofi) or one of " + String.join(", ", SCHEMES));
        }
        if (!tv.device.accessibility()) return TvState.permissionMissing();
        final String handler = tv.device.resolveLink(uri, pkg);
        if (handler == null) {
            return ToolResult.error(ErrorCode.APP_NOT_INSTALLED, pkg == null
                    ? "No app on the TV opens this link. Check the URI, or call tv_list_apps and tv_launch instead."
                    : "That package does not open this link (or is not installed). Try without package.");
        }
        return new Opening(tv, uri, pkg, handler, confirmed).screenshot(screenshot).allowOnOwnScreen().run();
    }

    private static final class Opening extends Action {
        private final String uri;
        /** Asked for, or null. */
        private final String pkg;
        /** The app that opens it. */
        private final String handler;
        private final boolean confirmed;

        Opening(TvState tv, String uri, String pkg, String handler, boolean confirmed) {
            super(tv, "Opened link in " + handler, new Settle(AppTools.LAUNCH_QUIET_MS, AppTools.LAUNCH_MAX_MS, handler)
                    .acceptHandover().watchScreen());
            this.uri = uri;
            this.pkg = pkg;
            this.handler = handler;
            this.confirmed = confirmed;
        }

        /**
         * Inside the one-action gate: a confirmation is consumed only by the call that goes on to open the link (a
         * device-busy refusal leaves it for the retry).
         */
        @Override
        void check() throws ToolFailure {
            LinkSafety.Flag flag = LinkSafety.classify(uri, handler);
            if (flag == null) return;
            String key = "open_link|" + uri + "\n" + (pkg == null ? "" : pkg);
            long now = tv.device.uptimeMs();
            // The link's flag depends on the URI and its handler only, not on the screen; so the retry is
            // re-checked against the handler the user was told about (an app installed or removed since
            // would open it elsewhere).
            Confirmations.Pending p = confirmed ? tv.confirmations.take(key, now) : null;
            if (p != null) {
                if (p.pkg.equals(handler)) return;
                throw new ToolFailure(ToolResult.error(ErrorCode.TARGET_STALE, "Another app would open this link now than the "
                        + "one the user approved. Nothing was opened. If it is still wanted, ask the user again."));
            }
            long epoch = Math.max(1, before.epochId);
            tv.confirmations.issue(key, new Confirmations.Pending(epoch, 0, uri, handler, now));
            throw new ToolFailure(needsConfirmation(flag, epoch));
        }

        @Override
        void act() throws Exception {
            tv.device.openLink(uri, handler);
        }

        @Override
        void addTo(Map<String, Object> structured) {
            structured.put("handled_by", Text.clip(handler, 200));
        }

        private ToolResult needsConfirmation(LinkSafety.Flag flag, long epoch) {
            String what = describe(flag.category);
            ToolResult r = ToolResult.error(ErrorCode.NEEDS_CONFIRMATION, "This link " + what + ". Show the user "
                    + "details.confirmation.summary and ask. Only if they say yes to this exact link, call tv_open_link "
                    + "again with the same uri and package and confirmed: true (within " + SafetyFloor.EXPIRES_S + " s).");
            java.util.List<Object> matched = new ArrayList<>();
            for (String m : flag.matched) matched.add(Text.clip(m, 80));
            String summary = "Would open a link in " + handler + ": it " + what + " (matched: \""
                    + String.join("\", \"", flag.matched) + "\")";
            Map<String, Object> confirmation = Json.obj("category", flag.category, "action", "Open link",
                    "summary", Text.clip(summary, 300), "matched", matched, "target", null, "epoch", epoch,
                    "package", Text.clip(handler, 200), "expires_in_s", SafetyFloor.EXPIRES_S);
            return r.withDetails(Json.obj("confirmation", confirmation));
        }
    }

    static String describe(String category) {
        return "settings".equals(category) ? "opens Settings" : SafetyFloor.describe(category);
    }
}
