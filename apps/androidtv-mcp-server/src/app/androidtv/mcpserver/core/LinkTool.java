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
        final String uri;
        final String pkg;
        final boolean confirmed;
        final boolean screenshot;
        try {
            Args a = new Args("open_link", arguments, "uri", "package", "confirmed", "screenshot");
            uri = a.string("uri", true, 2048);
            pkg = a.string("package", false, 200);
            confirmed = a.bool("confirmed", false);
            screenshot = a.bool("screenshot", false);
            int colon = uri.indexOf(':');
            if (colon < 1 || !uri.substring(0, colon).matches("[A-Za-z][A-Za-z0-9+.-]*")) {
                throw a.bad("uri needs a scheme, e.g. https://www.youtube.com/results?search_query=lofi");
            }
            String scheme = uri.substring(0, colon).toLowerCase(java.util.Locale.ROOT);
            if (!SCHEMES.contains(scheme)) {
                throw a.bad("the \"" + InfoTool.clip(scheme, 40) + ":\" scheme is not opened; use an https link "
                        + "(e.g. https://www.youtube.com/results?search_query=lofi) or one of " + String.join(", ", SCHEMES));
            }
        } catch (TvState.Failure f) {
            return f.result;
        }
        if (!tv.device.accessibility()) return TvState.permissionMissing();
        final String handler = tv.device.resolveLink(uri, pkg);
        if (handler == null) {
            return ToolResult.error(ErrorCode.APP_NOT_INSTALLED, pkg == null
                    ? "No app on the TV opens this link. Check the URI, or call tv_list_apps and tv_launch instead."
                    : "That package does not open this link (or is not installed). Try without package.");
        }
        final LinkSafety.Flag flag = LinkSafety.classify(uri, handler);
        final String key = "open_link|" + uri + "\n" + (pkg == null ? "" : pkg);
        // Inside the one-action gate: a confirmation is consumed only by the call that goes on to open the link
        // (a device-busy refusal leaves it for the retry).
        TvState.Check gate = flag == null ? null : run -> {
            long now = tv.device.uptimeMs();
            // The link's flag depends on the URI and its handler only, not on the screen; so the retry is
            // re-checked against the handler the user was told about (an app installed or removed since
            // would open it elsewhere).
            Confirmations.Pending p = confirmed ? tv.confirmations.take(key, now) : null;
            if (p != null) {
                if (p.pkg.equals(handler)) return null;
                return ToolResult.error(ErrorCode.TARGET_STALE, "Another app would open this link now than the "
                        + "one the user approved. Nothing was opened. If it is still wanted, ask the user again.");
            }
            long epoch = Math.max(1, run.before.epochId);
            tv.confirmations.issue(key, new Confirmations.Pending(epoch, 0, uri, handler, now));
            return needsConfirmation(flag, handler, epoch);
        };
        return tv.action(new TvState.Run("Opened link in " + handler).allowOnOwnScreen(), gate, run -> {
            tv.device.openLink(uri, handler);
            return true;
        }, new TvState.Settle(AppTools.LAUNCH_QUIET_MS, AppTools.LAUNCH_MAX_MS, handler).acceptHandover().watchScreen(),
                screenshot, null, sc -> sc.put("handled_by", InfoTool.clip(handler, 200)));
    }

    static String describe(String category) {
        return "settings".equals(category) ? "opens Settings" : SafetyFloor.describe(category);
    }

    @SuppressWarnings("unchecked")
    private ToolResult needsConfirmation(LinkSafety.Flag flag, String handler, long epoch) {
        String what = describe(flag.category);
        ToolResult r = ToolResult.error(ErrorCode.NEEDS_CONFIRMATION, "This link " + what + ". Show the user "
                + "details.confirmation.summary and ask. Only if they say yes to this exact link, call tv_open_link "
                + "again with the same uri and package and confirmed: true (within " + SafetyFloor.EXPIRES_S + " s).");
        java.util.List<Object> matched = new ArrayList<>();
        for (String m : flag.matched) matched.add(InfoTool.clip(m, 80));
        String summary = "Would open a link in " + handler + ": it " + what + " (matched: \""
                + String.join("\", \"", flag.matched) + "\")";
        Map<String, Object> confirmation = Json.obj("category", flag.category, "action", "Open link",
                "summary", InfoTool.clip(summary, 300), "matched", matched, "target", null, "epoch", epoch,
                "package", InfoTool.clip(handler, 200), "expires_in_s", SafetyFloor.EXPIRES_S);
        ((Map<String, Object>) r.structured.get("error")).put("details", Json.obj("confirmation", confirmation));
        return r;
    }
}
