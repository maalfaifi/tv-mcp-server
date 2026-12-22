package app.androidtv.mcpserver.core;

import app.androidtv.mcpserver.core.ScreenTree.Element;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** One element as the contract's $defs/Element, its text field included. */
final class ElementJson {
    private ElementJson() {}

    /** row: the element's index in the snapshot's rows, or null. */
    static Map<String, Object> of(Element e, Integer row, boolean focused, UiScreen screen) {
        UiNode n = e.node;
        Map<String, Object> m = Json.obj("ref", e.ref, "role", e.role, "label", e.label, "detail", e.detail,
                "window", e.win.window.id, "row", row,
                "bounds", Json.arr(n.bounds[0], n.bounds[1], n.bounds[2], n.bounds[3]),
                "states", states(n, focused, screen), "actions", actions(n));
        if (e.labelHint != null) m.put("label_hint", e.labelHint);
        if ("text_field".equals(e.role)) m.put("field", field(n));
        m.put("class_name", Text.clip(n.shortClass(), 80));
        m.put("resource_id", n.viewId == null || n.viewId.isEmpty() ? null
                : Text.clip(ElementNamer.idName(n.viewId), 120));
        return m;
    }

    /**
     * A text field's own value: "" when it shows its hint. Section 6.4: a sensitive value is exactly the mask when
     * non-empty, whatever reached us.
     */
    static String value(UiNode n) {
        String v = n.showingHint || n.text == null ? "" : n.text;
        return n.isSensitive() ? UiNode.mask(v) : v;
    }

    /** Normalized and clipped; null when there is none. */
    static String hint(UiNode n) {
        String hint = Text.norm(n.hint);
        return hint == null || hint.isEmpty() ? null : Text.clip(hint, Snapshot.LABEL_MAX);
    }

    private static List<Object> states(UiNode n, boolean focused, UiScreen screen) {
        List<Object> states = new ArrayList<>();
        if (focused) states.add("focused");
        if (n.selected) states.add("selected");
        if (n.checkable) states.add(n.checked ? "checked" : "unchecked");
        if (!n.enabled) states.add("disabled");
        if (n.editable) states.add("editable");
        if (n.scrollable) states.add("scrollable");
        if (n.editable && n.isSensitive()) states.add("sensitive");
        if (n.bounds[0] < 0 || n.bounds[1] < 0 || n.bounds[2] > screen.width || n.bounds[3] > screen.height) {
            states.add("offscreen");
        }
        return states;
    }

    private static List<Object> actions(UiNode n) {
        List<Object> actions = new ArrayList<>();
        if (n.has(UiNode.ACT_FOCUS)) actions.add("focus");
        if (n.has(UiNode.ACT_CLICK)) actions.add("click");
        if (n.has(UiNode.ACT_LONG_CLICK)) actions.add("long_click");
        if (n.has(UiNode.ACT_SET_TEXT)) actions.add("set_text");
        if (n.has(UiNode.ACT_SCROLL_FORWARD)) actions.add("scroll_forward");
        if (n.has(UiNode.ACT_SCROLL_BACKWARD)) actions.add("scroll_backward");
        return actions;
    }

    private static Map<String, Object> field(UiNode n) {
        return Json.obj("value", Text.clip(value(n), 500), "hint", hint(n), "sensitive", n.isSensitive(),
                "input_type", inputType(n));
    }

    private static String inputType(UiNode n) {
        int cls = n.inputType & UiNode.TYPE_MASK_CLASS;
        int variation = n.inputType & UiNode.TYPE_MASK_VARIATION;
        if (n.isSensitive()) return cls == UiNode.TYPE_CLASS_NUMBER ? "pin" : "password";
        if (cls == UiNode.TYPE_CLASS_NUMBER) return "number";
        if (cls == UiNode.TYPE_CLASS_PHONE) return "phone";
        if (cls == UiNode.TYPE_CLASS_TEXT) {
            if (variation == UiNode.TYPE_TEXT_VARIATION_URI) return "uri";
            if (variation == UiNode.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                    || variation == UiNode.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS) return "email";
            if ((n.inputType & UiNode.TYPE_TEXT_FLAG_MULTI_LINE) != 0) return "multiline";
        }
        boolean search = n.shortClass().toLowerCase(Locale.ROOT).contains("search") || ElementNamer.idHas(n, "search");
        return search ? "search" : "text";
    }
}
