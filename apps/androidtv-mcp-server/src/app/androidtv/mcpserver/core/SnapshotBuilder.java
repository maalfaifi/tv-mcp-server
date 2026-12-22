package app.androidtv.mcpserver.core;

import app.androidtv.mcpserver.core.ScreenTree.Element;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Turns a captured {@link UiScreen} into the contract's Snapshot (protocol/README.md section 6), one step per class:
 * {@link ScreenWindows}, {@link ScreenTree}, {@link ScreenRows}, {@link ElementNamer}, refs and epochs from the
 * {@link RefRegistry}, {@link ElementSelection}, {@link SnapshotJson}, {@link Perception}, {@link SnapshotFacts}.
 * Pure Java.
 */
public final class SnapshotBuilder {
    /** Per-call options. */
    public static final class Options {
        public String region = "all";
        public int maxElements = InfoTool.MAX_ELEMENTS_DEFAULT;
        /** Launcher label of a package (UNTRUSTED), or null. */
        public Function<String, String> appLabel = p -> null;
        /** What works now where the tree does not help: hints only suggest that. */
        Sight sight = new Sight(false, false);
        /** The server's package, whose IME is the server keyboard; null if unknown. */
        public String ownPackage;
        /** Status of a screenshot taken with this snapshot, recorded as the epoch's capture; null if none. */
        public String captureStatus;
        /**
         * The server's package while its own screen is in front ({@link Device#ownScreen()}), else null. Then the
         * snapshot names it as the app and lists nothing: other windows' events and nodes would be stale.
         */
        public String ownScreen;
    }

    private SnapshotBuilder() {}

    /** Builds a snapshot. Holds the registry's monitor for the whole build. */
    public static Snapshot build(UiScreen screen, RefRegistry registry, Options options) {
        synchronized (registry) {
            return buildLocked(screen, registry, options);
        }
    }

    private static Snapshot buildLocked(UiScreen screen, RefRegistry registry, Options options) {
        // Split PINs (one digit per box) are masked before anything reads a box.
        for (UiScreen.Window w : screen.windows) UiNode.markSplitPins(w.root);
        ScreenWindows windows = new ScreenWindows(screen, options.ownScreen);
        String pkg = windows.foregroundPackage;
        String activity = pkg.equals(screen.eventPackage) ? screen.eventActivity : null;
        RefRegistry.Entered epoch = registry.enter(pkg, activity,
                windows.foreground == null ? null : windows.foreground.window.title);
        if (options.captureStatus != null) registry.capture(options.captureStatus);

        ScreenTree tree = new ScreenTree(screen, windows);
        ScreenRows rows = new ScreenRows(tree);
        ElementNamer namer = new ElementNamer(tree, screen.area());
        for (Element e : tree.elements) namer.name(e);
        boolean replaced = assignRefs(rows.reading, registry);
        registry.markDelivered();

        Element focus = tree.focused();
        ElementSelection selection = new ElementSelection(options.region, options.maxElements, windows, rows, focus);
        SnapshotJson lists = new SnapshotJson(screen, windows, tree, rows, selection);
        Perception perception = new Perception(tree.elements, focus != null, screen.area());
        long id = registry.nextSnapshotId();
        Map<String, Object> focusJson = lists.focus();
        Map<String, Object> json = Json.obj(
                "snapshot_id", id,
                "taken_at_ms", Math.max(0, screen.takenAtMs),
                "region", options.region,
                "epoch", Json.obj("id", epoch.id, "is_new", epoch.isNew, "reindexed", replaced && !epoch.isNew),
                "app", app(pkg, activity, options.appLabel),
                "screen", Json.obj("width", Math.max(1, screen.width), "height", Math.max(1, screen.height)),
                "windows", lists.windows,
                "ime", ime(screen, windows, focus, options.ownPackage),
                "focus", focusJson,
                "elements", lists.elements,
                "rows", lists.rows,
                "texts", lists.texts,
                "playback", null,
                "perception", perception.json(registry.capture(), options),
                "truncation", lists.truncation(options.maxElements));
        Snapshot snap = new Snapshot(json, id, epoch.id, pkg, activity, focusJson, lists.windowsById,
                windows.imeVisible(), perception.tree);
        SnapshotFacts.fill(snap, windows, tree, rows, focus, lists);
        return snap;
    }

    /**
     * Gives every element its ref, in reading order so new screens read 1, 2, 3... Returns true if most of what the
     * last snapshot of this epoch had is gone.
     */
    private static boolean assignRefs(List<Element> reading, RefRegistry registry) {
        Set<String> present = new HashSet<>();
        for (Element e : reading) {
            String identity = e.identity();
            e.ref = registry.ref(identity);
            if (!e.win.isIme()) present.add(identity);
        }
        return registry.present(present);
    }

    private static Map<String, Object> app(String pkg, String activity, Function<String, String> appLabel) {
        String label = pkg.isEmpty() ? null : appLabel.apply(pkg);
        return Json.obj("package", Text.clip(pkg, 200),
                "activity", activity == null ? null : Text.clip(shortActivity(pkg, activity), 200),
                "label", label == null ? null : Text.clip(Text.norm(label), Snapshot.LABEL_MAX));
    }

    private static String shortActivity(String pkg, String activity) {
        return activity.startsWith(pkg + ".") ? activity.substring(pkg.length()) : activity;
    }

    private static Map<String, Object> ime(UiScreen screen, ScreenWindows windows, Element focus, String ownPackage) {
        boolean visible = windows.imeVisible();
        boolean typing = visible && focus != null && "text_field".equals(focus.role);
        return Json.obj("visible", visible,
                "package", screen.imePackage == null ? null : Text.clip(screen.imePackage, 200),
                "tvmcp_ime", screen.imePackage != null && screen.imePackage.equals(ownPackage),
                "target", typing ? (Object) focus.ref : null);
    }
}
