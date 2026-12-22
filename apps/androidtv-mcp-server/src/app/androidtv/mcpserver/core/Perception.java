package app.androidtv.mcpserver.core;

import app.androidtv.mcpserver.core.ScreenTree.Element;

import java.util.List;
import java.util.Map;

/** How well the tree describes the screen, and what to do where it does not. */
final class Perception {
    /** good, partial, opaque or none. */
    final String tree;
    private final boolean hasFocus;
    private int labeled;
    private int unlabeled;
    private int hinted;

    Perception(List<Element> elements, boolean hasFocus, long screenArea) {
        this.hasFocus = hasFocus;
        Element last = null;
        for (Element e : elements) {
            if (e.win.isIme()) continue;
            // An unlabeled element with a view-id hint can be told apart and acted on by ref: it counts as labeled.
            if (e.labelHint != null) hinted++;
            if (e.label.isEmpty() && e.labelHint == null) unlabeled++;
            else labeled++;
            last = e;
        }
        int total = labeled + unlabeled;
        boolean blindSurface = total == 1 && labeled == 0
                && (long) last.node.width() * last.node.height() * 10 >= screenArea * 9;
        if (total == 0 || blindSurface) tree = "none";
        else if (labeled * 10 >= total * 8 && hasFocus) tree = "good";
        else if (labeled * 10 >= total * 3) tree = "partial";
        else tree = "opaque";
    }

    /** $defs/Perception. capture: this epoch's last screenshot status. */
    Map<String, Object> json(String capture, SnapshotBuilder.Options options) {
        String hint = options.ownScreen != null ? OwnScreen.MESSAGE : treeHint(options.sight.advice(capture));
        return Json.obj("tree", tree, "capture", capture, "labeled_focusables", labeled,
                "unlabeled_focusables", unlabeled, "hint", withIdHint(hint, options.sight.screenshots));
    }

    /** Server-authored advice; never contains screen text. Only suggests what works now. */
    private String treeHint(String sight) {
        switch (tree) {
            case "none":
                return "This screen exposes no usable elements (a video surface or a blind app): " + sight
                        + ". Say so if the task needs sight.";
            case "opaque":
                return "Tree is opaque: most elements are unlabeled and refs here are not meaningful targets; "
                        + sight + ".";
            case "partial":
                return hasFocus ? "Some elements are unlabeled." : "Some elements are unlabeled and nothing has focus.";
            default:
                return null;
        }
    }

    private String withIdHint(String hint, boolean screenshots) {
        if (hinted == 0 || "opaque".equals(tree) || "none".equals(tree)) return hint;
        String ids = hinted + " element" + (hinted == 1 ? " has" : "s have") + " no label, only a view-id hint (label_hint, "
                + "the app's internal name): a guess at what it is"
                + (screenshots ? ", so check with a screenshot before pressing." : ".");
        return hint == null ? ids : hint + " " + ids;
    }
}
