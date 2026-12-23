package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Everything the Android layer captured for one snapshot: the interactive windows with their node trees, plus
 * what the accessibility events said about the foreground activity. Pure data; the pipeline is
 * {@link SnapshotBuilder}.
 */
public final class UiScreen {
    /** One on-screen window. */
    public static final class Window {
        public int id;
        /** app, ime, system, overlay, divider or unknown (Android's AccessibilityWindowInfo type). */
        public String type = "app";
        /** Z-order; higher is on top. */
        public int layer;
        /** UNTRUSTED. */
        public String title;
        public boolean focused;
        public boolean active;
        public int[] bounds = new int[4];
        /** Package of the root node, or null when the window has no readable root. */
        public String packageName;
        /** Null when the window content could not be read. */
        public UiNode root;

        /** In pixels. */
        long area() {
            return (long) Math.max(0, bounds[2] - bounds[0]) * Math.max(0, bounds[3] - bounds[1]);
        }
    }

    public int width = 1920;
    public int height = 1080;
    public long takenAtMs;
    /** Last activity seen in a window-state event (package and class), or null if none seen yet. */
    public String eventPackage;
    public String eventActivity;
    /** Active input method package, or null. */
    public String imePackage;
    /** Windows in Android's order (top-most first). The server's own windows are already removed. */
    public final List<Window> windows = new ArrayList<>();

    /** In pixels, at least 1. */
    long area() {
        return (long) Math.max(1, width) * Math.max(1, height);
    }

    /** The top-most of these windows that covers at least half the screen, or null. */
    Window topMost(Predicate<Window> these) {
        Window top = null;
        for (Window w : windows) {
            if (w.area() * 2 < area() || !these.test(w)) continue;
            if (top == null || w.layer > top.layer) top = w;
        }
        return top;
    }
}
