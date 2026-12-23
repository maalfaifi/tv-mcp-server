package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** tv_list_apps and tv_launch. */
public final class AppTools {
    static final long LAUNCH_QUIET_MS = 500;
    static final long LAUNCH_MAX_MS = 8000;

    private AppTools() {}

    static List<Device.App> sorted(Device device) {
        List<Device.App> apps = new ArrayList<>(device.launcherApps());
        apps.sort(Comparator.comparing((Device.App a) -> a.label.toLowerCase(Locale.ROOT)).thenComparing(a -> a.packageName));
        return apps;
    }

    /** tv_list_apps: PackageManager only, so it works without the accessibility service. */
    public static final class ListApps implements Tool {
        private final TvState tv;

        public ListApps(TvState tv) {
            this.tv = tv;
        }

        @Override
        public ToolResult call(Map<String, Object> arguments) throws Exception {
            new Args("list_apps", arguments);
            List<Device.App> apps = sorted(tv.device);
            if (apps.size() > 300) apps = apps.subList(0, 300);
            List<Object> json = new ArrayList<>();
            StringBuilder inner = new StringBuilder();
            for (Device.App a : apps) {
                String label = Text.clip(Text.norm(a.label), 120);
                json.add(Json.obj("package", Text.clip(a.packageName, 200), "label", label, "system", a.system));
                inner.append('"').append(label).append("\" ").append(a.packageName).append(a.system ? " (system)" : "").append('\n');
            }
            String fg = tv.screen.foregroundPackage();
            String foreground = fg == null ? "" : Text.clip(fg, 200);
            String text = apps.size() + " launcher apps. Foreground: " + (foreground.isEmpty() ? "unknown" : foreground)
                    + ". Launch one with tv_launch(app=<package>).\n" + Render.wrap(inner.toString().trim());
            return ToolResult.ok(text, Json.obj("apps", json, "foreground", foreground));
        }
    }

    /** tv_launch: by package or exact launcher label (case-insensitive). */
    public static final class Launch implements Tool {
        private final TvState tv;

        public Launch(TvState tv) {
            this.tv = tv;
        }

        @Override
        public ToolResult call(Map<String, Object> arguments) throws Exception {
            Args args = new Args("launch", arguments, "app", "screenshot");
            String query = args.string("app", true, 200).trim();
            boolean screenshot = args.bool("screenshot", false);
            List<Device.App> apps = sorted(tv.device);
            String pkg = null;
            for (Device.App a : apps) if (a.packageName.equals(query)) pkg = a.packageName;
            if (pkg == null) {
                List<String> byLabel = new ArrayList<>();
                for (Device.App a : apps) {
                    if (Text.norm(a.label).equalsIgnoreCase(query)) byLabel.add(a.packageName);
                }
                if (byLabel.size() > 1) {
                    return withCandidates(ToolResult.error(ErrorCode.BAD_ARGS, "Several launcher apps have that label. "
                            + "Call tv_launch again with one of the packages in details.candidates."), byLabel);
                }
                if (byLabel.size() == 1) pkg = byLabel.get(0);
            }
            if (pkg == null) {
                List<String> similar = new ArrayList<>();
                String q = query.toLowerCase(Locale.ROOT);
                for (Device.App a : apps) {
                    if (a.label.toLowerCase(Locale.ROOT).contains(q) || a.packageName.toLowerCase(Locale.ROOT).contains(q)) {
                        similar.add(a.packageName);
                    }
                }
                ToolResult r = ToolResult.error(ErrorCode.APP_NOT_INSTALLED, "No launcher app has that package or label. "
                        + "Call tv_list_apps and use an exact package; never guess package names.");
                return similar.isEmpty() ? r : withCandidates(r, similar);
            }
            return new Launching(tv, pkg).screenshot(screenshot).allowOnOwnScreen().run();
        }
    }

    private static final class Launching extends Action {
        private final String pkg;

        Launching(TvState tv, String pkg) {
            super(tv, "Launched " + pkg, new Settle(LAUNCH_QUIET_MS, LAUNCH_MAX_MS, pkg).acceptHandover().watchScreen());
            this.pkg = pkg;
        }

        @Override
        void act() throws Exception {
            if (tv.device.launch(pkg)) return;
            throw new ToolFailure(ToolResult.error(ErrorCode.APP_NOT_INSTALLED, "That app has no launcher activity, so it "
                    + "cannot be opened with tv_launch. Call tv_list_apps for apps that can."));
        }

        @Override
        void addTo(Map<String, Object> structured) {
            structured.put("package", pkg);
        }
    }

    static ToolResult withCandidates(ToolResult r, List<String> packages) {
        List<Object> c = new ArrayList<>();
        for (String p : packages) {
            if (c.size() == 10) break;
            c.add(Text.clip(p, 200));
        }
        return r.withDetails(Json.obj("candidates", c));
    }
}
