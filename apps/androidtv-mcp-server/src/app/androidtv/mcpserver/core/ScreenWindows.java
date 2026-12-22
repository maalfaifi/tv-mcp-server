package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The windows a snapshot reports, with their contract types, and which app is in front. */
final class ScreenWindows {
    /** App windows of these packages are system dialogs (permission prompts, "Allow debugging", installers). */
    private static final Set<String> DIALOG_PACKAGES = new HashSet<>(Arrays.asList(
            "android", "com.android.systemui", "com.android.permissioncontroller",
            "com.google.android.permissioncontroller", "com.android.packageinstaller",
            "com.google.android.packageinstaller"));

    static final class Win {
        final UiScreen.Window window;
        /** Contract window type: app, ime, system_dialog, system, overlay. */
        final String type;
        /** Normalized and clipped, or null (UNTRUSTED). */
        final String title;

        private Win(UiScreen.Window window, String type) {
            this.window = window;
            this.type = type;
            this.title = window.title == null ? null : Text.clip(Text.norm(window.title), Snapshot.LABEL_MAX);
        }

        boolean isIme() {
            return "ime".equals(type);
        }

        boolean isDialog() {
            return "system_dialog".equals(type);
        }
    }

    /** Top-most first. */
    final List<Win> all = new ArrayList<>();
    /** The window of the app in front, or null. */
    final Win foreground;
    /** Package of the app in front, "" when unknown. */
    final String foregroundPackage;

    /** ownScreen: see {@link SnapshotBuilder.Options#ownScreen}. */
    ScreenWindows(UiScreen screen, String ownScreen) {
        List<UiScreen.Window> sorted = ownScreen != null ? new ArrayList<>() : new ArrayList<>(screen.windows);
        sorted.sort((a, b) -> Integer.compare(b.layer, a.layer));
        UiScreen.Window front = foregroundWindow(sorted, screen.area());
        foregroundPackage = ownScreen != null ? ownScreen
                : front != null && front.packageName != null ? front.packageName
                : screen.eventPackage != null ? screen.eventPackage : "";
        Win foreground = null;
        for (UiScreen.Window w : sorted) {
            Win win = new Win(w, type(w, front));
            all.add(win);
            if (w == front) foreground = win;
        }
        this.foreground = foreground;
    }

    boolean imeVisible() {
        for (Win win : all) if (win.isIme()) return true;
        return false;
    }

    /** The top-most app window that is not a system dialog and covers most of the screen, else any app window. */
    private static UiScreen.Window foregroundWindow(List<UiScreen.Window> windows, long screenArea) {
        UiScreen.Window any = null;
        for (UiScreen.Window w : windows) {
            if (!"app".equals(w.type) || w.packageName == null || DIALOG_PACKAGES.contains(w.packageName)) continue;
            long area = (long) Math.max(0, w.bounds[2] - w.bounds[0]) * Math.max(0, w.bounds[3] - w.bounds[1]);
            if (area * 2 >= screenArea) return w;
            if (any == null) any = w;
        }
        if (any != null) return any;
        for (UiScreen.Window w : windows) if ("app".equals(w.type)) return w;
        return null;
    }

    private String type(UiScreen.Window w, UiScreen.Window front) {
        switch (w.type) {
            case "ime":
                return "ime";
            case "overlay":
                return "overlay";
            case "app":
                if (w.packageName != null && DIALOG_PACKAGES.contains(w.packageName)) return "system_dialog";
                if (w != front && w.packageName != null && !w.packageName.equals(foregroundPackage)) return "overlay";
                return "app";
            case "system":
                return "android".equals(w.packageName) ? "system_dialog" : "system";
            default:
                return "system";
        }
    }
}
