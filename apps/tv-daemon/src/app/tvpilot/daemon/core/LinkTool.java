package app.tvpilot.daemon.core;

import java.util.ArrayList;
import java.util.Map;

/** tv_open_link: a VIEW intent, after the safety floor's link check (section 9.2). */
public final class LinkTool implements Tool {
    private final TvState tv;
    private final LinkSafety safety = new LinkSafety();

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
            Args a = new Args("tv_open_link", arguments, "uri", "package", "confirmed", "screenshot");
            uri = a.string("uri", true, 2048);
            pkg = a.string("package", false, 200);
            confirmed = a.bool("confirmed", false);
            screenshot = a.bool("screenshot", false);
            int colon = uri.indexOf(':');
            if (colon < 1 || !uri.substring(0, colon).matches("[A-Za-z][A-Za-z0-9+.-]*")) {
                throw a.bad("uri needs a scheme, e.g. https://www.youtube.com/results?search_query=lofi");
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
        LinkSafety.Flag flag = LinkSafety.classify(uri, handler);
        if (flag != null && !(confirmed && safety.confirm(uri, pkg, tv.device.uptimeMs()))) {
            safety.ask(uri, pkg, tv.device.uptimeMs());
            return needsConfirmation(flag, handler);
        }
        return tv.action("Opened link in " + handler, () -> {
            tv.device.openLink(uri, handler);
            return true;
        }, new TvState.Settle(AppTools.LAUNCH_QUIET_MS, AppTools.LAUNCH_MAX_MS, handler).acceptHandover(), screenshot, null,
                sc -> sc.put("handled_by", InfoTool.clip(handler, 200)));
    }

    static String describe(String category) {
        switch (category) {
            case "purchase": return "looks like a purchase";
            case "subscription": return "looks like a subscription or trial";
            case "sign_in_out": return "looks like a sign-in or sign-out";
            case "account_switch": return "looks like an account or profile switch";
            default: return "opens Settings";
        }
    }

    @SuppressWarnings("unchecked")
    private ToolResult needsConfirmation(LinkSafety.Flag flag, String handler) {
        String what = describe(flag.category);
        ToolResult r = ToolResult.error(ErrorCode.NEEDS_CONFIRMATION, "This link " + what + ". Show the user "
                + "details.confirmation.summary and ask. Only if they say yes to this exact link, call tv_open_link "
                + "again with the same uri and package and confirmed: true (within " + LinkSafety.EXPIRES_S + " s).");
        long epoch;
        synchronized (tv.registry) {
            epoch = Math.max(1, tv.registry.epochId());
        }
        java.util.List<Object> matched = new ArrayList<>();
        for (String m : flag.matched) matched.add(InfoTool.clip(m, 80));
        String summary = "Would open a link in " + handler + ": it " + what + " (matched: \""
                + String.join("\", \"", flag.matched) + "\")";
        Map<String, Object> confirmation = Json.obj("category", flag.category, "action", "Open link",
                "summary", InfoTool.clip(summary, 300), "matched", matched, "target", null, "epoch", epoch,
                "package", InfoTool.clip(handler, 200), "expires_in_s", LinkSafety.EXPIRES_S);
        ((Map<String, Object>) r.structured.get("error")).put("details", Json.obj("confirmation", confirmation));
        return r;
    }
}
