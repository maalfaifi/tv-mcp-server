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
        public ToolResult call(Map<String, Object> arguments) {
            try {
                new Args("list_apps", arguments);
            } catch (TvState.Failure f) {
                return f.result;
            }
            List<Device.App> apps = sorted(tv.device);
            if (apps.size() > 300) apps = apps.subList(0, 300);
            List<Object> json = new ArrayList<>();
            StringBuilder inner = new StringBuilder();
            for (Device.App a : apps) {
                String label = InfoTool.clip(SnapshotBuilder.norm(a.label), 120);
                json.add(Json.obj("package", InfoTool.clip(a.packageName, 200), "label", label, "system", a.system));
                inner.append('"').append(label).append("\" ").append(a.packageName).append(a.system ? " (system)" : "").append('\n');
            }
            String fg = tv.foregroundPackage();
            String foreground = fg == null ? "" : InfoTool.clip(fg, 200);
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
            final String query;
            final boolean screenshot;
            try {
                Args a = new Args("launch", arguments, "app", "screenshot");
                query = a.string("app", true, 200).trim();
                screenshot = a.bool("screenshot", false);
            } catch (TvState.Failure f) {
                return f.result;
            }
            List<Device.App> apps = sorted(tv.device);
            String pkg = null;
            for (Device.App a : apps) if (a.packageName.equals(query)) pkg = a.packageName;
            if (pkg == null) {
                List<String> byLabel = new ArrayList<>();
                for (Device.App a : apps) {
                    if (SnapshotBuilder.norm(a.label).equalsIgnoreCase(query)) byLabel.add(a.packageName);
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
            final String target = pkg;
            return tv.action(new TvState.Run("Launched " + target).allowOnOwnScreen(), () -> tv.device.launch(target),
                    new TvState.Settle(LAUNCH_QUIET_MS, LAUNCH_MAX_MS, target).acceptHandover().watchScreen(), screenshot,
                    () -> ToolResult.error(ErrorCode.APP_NOT_INSTALLED, "That app has no launcher activity, so it "
                            + "cannot be opened with tv_launch. Call tv_list_apps for apps that can."),
                    sc -> sc.put("package", target));
        }
    }

    @SuppressWarnings("unchecked")
    static ToolResult withCandidates(ToolResult r, List<String> packages) {
        List<Object> c = new ArrayList<>();
        for (String p : packages) {
            if (c.size() == 10) break;
            c.add(InfoTool.clip(p, 200));
        }
        ((Map<String, Object>) r.structured.get("error")).put("details", Json.obj("candidates", c));
        return r;
    }
}
