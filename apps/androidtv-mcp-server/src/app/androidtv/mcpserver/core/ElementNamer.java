package app.androidtv.mcpserver.core;

import app.androidtv.mcpserver.core.ScreenTree.Element;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** What an element is called and what it is: label, view-id hint, detail and role. Needs the rows arranged. */
final class ElementNamer {
    private static final int DETAIL_MAX = 200;
    /** Between the texts of one label or detail. */
    static final String JOIN = " · ";
    /** Texts joined into one label or detail. */
    private static final int DESCENDANT_TEXTS_MAX = 8;

    /** Leading view-id words that only name the widget type (iv_play, tv_title, ll_bar): dropped from hints. */
    private static final Set<String> WIDGET_WORDS = new HashSet<>(Arrays.asList("iv", "tv", "ic", "img", "ll", "rl",
            "fl", "cl", "lay", "layout", "view", "id"));
    /** View ids that say nothing about the element. */
    private static final Set<String> GENERIC_IDS = new HashSet<>(Arrays.asList("content", "container", "root",
            "main container", "item", "layout", "view", "frame", "parent"));

    private final ScreenTree tree;
    private final long screenArea;

    ElementNamer(ScreenTree tree, long screenArea) {
        this.tree = tree;
        this.screenArea = screenArea;
    }

    void name(Element e) {
        e.label = label(e.node);
        // Hints are for buttons and cards, not for full-screen surfaces (a player's or a web app's view).
        boolean small = (long) e.node.width() * e.node.height() * 4 < screenArea;
        e.labelHint = e.label.isEmpty() && small ? idWords(e.node.viewId) : null;
        e.detail = detail(e.node);
        e.role = role(e);
    }

    private String label(UiNode n) {
        String own;
        if (n.editable) {
            own = Text.norm(n.contentDesc);
            if (own == null || own.isEmpty()) own = Text.norm(n.hint);
            if ((own == null || own.isEmpty()) && n.showingHint && !n.isSensitive()) own = Text.norm(n.text);
        } else {
            own = ScreenTree.ownText(n);
        }
        if (own == null || own.isEmpty()) own = String.join(JOIN, descendantTexts(n));
        return Text.clip(own, Snapshot.LABEL_MAX);
    }

    /** Secondary text inside an element that has its own label (subtitle, badge, progress). */
    private String detail(UiNode n) {
        String own = n.editable ? "" : ScreenTree.ownText(n);
        if (own.isEmpty()) return null;
        Set<String> rest = descendantTexts(n);
        rest.remove(own);
        return rest.isEmpty() ? null : Text.clip(String.join(JOIN, rest), DETAIL_MAX);
    }

    /** Texts below n, not descending into other elements, de-duplicated, in tree order. */
    private Set<String> descendantTexts(UiNode n) {
        Set<String> out = new LinkedHashSet<>();
        collectTexts(n, out);
        return out;
    }

    private void collectTexts(UiNode n, Set<String> out) {
        for (UiNode c : n.children) {
            if (!c.visible || tree.isElement(c)) continue;
            String t = ScreenTree.ownText(c);
            if (!t.isEmpty()) out.add(t);
            if (out.size() >= DESCENDANT_TEXTS_MAX) return;
            collectTexts(c, out);
        }
    }

    /**
     * The view id resource name in words, for unlabeled elements: "pkg:id/search_btn" becomes "search btn",
     * "tv_meidaTrack" "meida track", "ll_bottom_controller_more" "bottom controller more". Null when there is no
     * id or it says nothing (content, container, ...). UNTRUSTED: the app chose it.
     */
    static String idWords(String viewId) {
        if (viewId == null || viewId.isEmpty()) return null;
        int slash = viewId.indexOf(":id/");
        String name = slash >= 0 ? viewId.substring(slash + 4) : viewId.substring(viewId.lastIndexOf('/') + 1);
        name = name.replaceAll("([a-z0-9])([A-Z])", "$1 $2").replaceAll("([A-Z]+)([A-Z][a-z])", "$1 $2");
        List<String> words = new ArrayList<>();
        for (String w : name.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) if (!w.isEmpty()) words.add(w);
        if (words.size() > 1 && WIDGET_WORDS.contains(words.get(0))) words.remove(0); // once: ivTvGuide is "tv guide"
        String out = String.join(" ", words);
        if (out.isEmpty() || out.matches("[0-9 ]+") || GENERIC_IDS.contains(out.replaceAll("( [0-9]+)+$", ""))) return null;
        return Text.clip(out, 60);
    }

    private String role(Element e) {
        UiNode n = e.node;
        String cls = n.shortClass().toLowerCase(Locale.ROOT);
        if (e.win.isIme()) return "keyboard_key";
        if (n.editable) return "text_field";
        if (n.range || cls.contains("seekbar") || cls.contains("slider")) return "slider";
        if (n.checkable || cls.contains("switch") || cls.contains("checkbox") || cls.contains("radiobutton")
                || cls.contains("toggle")) return "toggle";
        if (cls.endsWith("tab") || cls.contains("tabview") || cls.contains("tabitem") || idHas(n, "tab")
                || idHas(tree.parent(n), "tab")) return "tab";
        if (cls.contains("menuitem") || idHas(n, "menu_item")) return "menu_item";
        if (cls.contains("button")) return "button";
        if (e.row != null && e.row.node != null) return e.row.orientation == Snapshot.Orientation.VERTICAL ? "list_item" : "card";
        if (cls.contains("image")) return n.clickable || n.focusable ? "button" : "image";
        if (n.clickable) return "button";
        return "view";
    }

    /** The view id names this part: one of its words, or anywhere in it when part is several words. */
    static boolean idHas(UiNode n, String part) {
        if (n == null || n.viewId == null) return false;
        String name = idName(n.viewId).toLowerCase(Locale.ROOT);
        for (String token : name.split("_")) if (token.equals(part) || token.equals(part + "s")) return true;
        return name.contains(part) && part.contains("_");
    }

    /** "pkg:id/name" to "name"; anything else stays as it is. */
    static String idName(String viewId) {
        int slash = viewId.indexOf(":id/");
        return slash >= 0 ? viewId.substring(slash + 4) : viewId;
    }
}
