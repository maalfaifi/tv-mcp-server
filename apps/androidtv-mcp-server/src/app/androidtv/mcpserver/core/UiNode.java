package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.List;

/**
 * One accessibility node as plain Java, copied from AccessibilityNodeInfo by the Android layer so the whole
 * snapshot pipeline runs (and is tested) on the Mac JVM. Text of password/PIN fields is masked on the device
 * before it ever reaches this class ({@link #MASK}).
 */
public final class UiNode {
    /** What a non-empty sensitive field's text is replaced with, whatever its real length. */
    public static final String MASK = "••••";

    // Accessibility actions the node advertises (bit set).
    public static final int ACT_FOCUS = 1;
    public static final int ACT_CLICK = 2;
    public static final int ACT_LONG_CLICK = 4;
    public static final int ACT_SET_TEXT = 8;
    public static final int ACT_SCROLL_FORWARD = 16;
    public static final int ACT_SCROLL_BACKWARD = 32;
    /** The keyboard's enter key on this field (Android 11+; only while it has input focus). */
    public static final int ACT_IME_ENTER = 64;

    /**
     * Device-side identity of the node within its window: AccessibilityNodeInfo's source node id. Never derived
     * from bounds (fixed-focus carousels rebind the same slot to different items).
     */
    public String id = "";
    public String className = "";
    public String packageName;
    /** Full view id resource name ("pkg:id/name"), or null. */
    public String viewId;
    /** UNTRUSTED. Already masked for sensitive fields. */
    public String text;
    /** UNTRUSTED. */
    public String contentDesc;
    /** UNTRUSTED. */
    public String hint;
    /** UNTRUSTED. */
    public String paneTitle;
    /** left, top, right, bottom in screen pixels. */
    public int[] bounds = new int[4];
    public boolean focusable;
    public boolean focused;
    public boolean accessibilityFocused;
    public boolean clickable;
    public boolean longClickable;
    public boolean checkable;
    public boolean checked;
    public boolean selected;
    public boolean enabled = true;
    public boolean editable;
    public boolean password;
    public boolean scrollable;
    public boolean visible = true;
    public boolean heading;
    /** The text shown is the hint (field is empty). */
    public boolean showingHint;
    /** android.text.InputType bits, 0 if none. */
    public int inputType;
    /** The field's maximum text length, -1 if none. */
    public int maxLength = -1;
    public int actions;
    /** CollectionInfo row/column counts, -1 when the node is not a collection. */
    public int collectionRows = -1;
    public int collectionCols = -1;
    /** Has CollectionItemInfo. */
    public boolean collectionItem;
    /** RangeInfo present (slider / progress). */
    public boolean range;
    public final List<UiNode> children = new ArrayList<>();

    public int width() {
        return bounds[2] - bounds[0];
    }

    public int height() {
        return bounds[3] - bounds[1];
    }

    public boolean has(int action) {
        return (actions & action) != 0;
    }

    public boolean isCollection() {
        return collectionRows >= 0 || collectionCols >= 0;
    }

    /** Short class name: "android.widget.TextView" becomes "TextView". */
    public String shortClass() {
        String c = className == null ? "" : className;
        int dot = c.lastIndexOf('.');
        return dot >= 0 ? c.substring(dot + 1) : c;
    }

    // android.text.InputType
    static final int TYPE_MASK_CLASS = 0x0000000f;
    static final int TYPE_MASK_VARIATION = 0x00000ff0;
    static final int TYPE_CLASS_TEXT = 0x00000001;
    static final int TYPE_CLASS_NUMBER = 0x00000002;
    static final int TYPE_CLASS_PHONE = 0x00000003;
    static final int TYPE_TEXT_VARIATION_URI = 0x00000010;
    static final int TYPE_TEXT_VARIATION_EMAIL_ADDRESS = 0x00000020;
    static final int TYPE_TEXT_VARIATION_PASSWORD = 0x00000080;
    static final int TYPE_TEXT_VARIATION_VISIBLE_PASSWORD = 0x00000090;
    static final int TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS = 0x000000d0;
    static final int TYPE_TEXT_VARIATION_WEB_PASSWORD = 0x000000e0;
    static final int TYPE_NUMBER_VARIATION_PASSWORD = 0x00000010;
    static final int TYPE_TEXT_FLAG_MULTI_LINE = 0x00020000;

    /**
     * Password or PIN field: its value must never leave the TV. Besides the password flag and input types, an
     * editable field whose hint, description or view id names a PIN or password, a 4-6 digit number field (a
     * PIN pad), or one box of a split PIN ({@link #markSplitPins}) counts (protocol section 6.4). The field's text
     * is never looked at.
     */
    public boolean isSensitive() {
        if (password || isPasswordInputType(inputType)) return true;
        if (!editable) return false;
        if (splitPin) return true;
        if ((inputType & TYPE_MASK_CLASS) == TYPE_CLASS_NUMBER && maxLength >= 4 && maxLength <= 6) return true;
        return namesSecret(hint) || namesSecret(contentDesc) || namesSecret(viewIdName(viewId));
    }

    /** One box of a split PIN (set by {@link #markSplitPins}): sensitive whatever it says about itself. */
    public boolean splitPin;

    /** A split PIN has this many one-character boxes side by side. */
    static final int SPLIT_PIN_MIN = 4;
    static final int SPLIT_PIN_MAX = 6;
    /** A box without a max length counts when it is about square and at most this wide (px). */
    static final int BOX_MAX_SIDE = 200;

    /**
     * Marks split PINs in the tree under root: 4-6 sibling one-character boxes (editable, max length 1, or
     * small and about square holding at most one character; each may sit alone in a wrapper view) are one PIN
     * entered a digit per box, which no single box reveals as a PIN. Each box becomes sensitive and its text is
     * masked here. Runs on every tree before it is used or written (the device masks one node at a time and
     * cannot see the group); idempotent.
     */
    public static void markSplitPins(UiNode root) {
        if (root == null) return;
        List<UiNode> boxes = new ArrayList<>();
        for (UiNode c : root.children) {
            if (isBox(c)) boxes.add(c);
            else if (c.children.size() == 1 && isBox(c.children.get(0))) boxes.add(c.children.get(0));
        }
        if (boxes.size() >= SPLIT_PIN_MIN && boxes.size() <= SPLIT_PIN_MAX) {
            for (UiNode b : boxes) {
                b.splitPin = true;
                b.text = b.showingHint ? b.text : mask(b.text);
            }
        }
        for (UiNode c : root.children) markSplitPins(c);
    }

    /** An editable one-character box (see {@link #markSplitPins}). */
    static boolean isBox(UiNode n) {
        if (!n.editable) return false;
        if (n.maxLength == 1) return true;
        if (n.maxLength >= 0) return false;
        int w = n.width();
        int h = n.height();
        boolean small = w > 0 && h > 0 && w <= BOX_MAX_SIDE && h <= BOX_MAX_SIDE && w * 2 <= h * 3 && h * 2 <= w * 3;
        boolean oneChar = n.showingHint || n.text == null || n.text.codePointCount(0, n.text.length()) <= 1
                || MASK.equals(n.text);
        return small && oneChar;
    }

    /** Words that name a secret field (in a hint, description or split view id). */
    private static final java.util.Set<String> SECRET_WORDS = new java.util.HashSet<>(java.util.Arrays.asList(
            "pin", "pincode", "passcode", "password", "passwd", "pwd", "passphrase"));
    /** Arabic phrases (normalized as SafetyFloor does) that name a password or PIN. */
    private static final String[] SECRET_AR = {"كلمه المرور", "كلمه السر", "الرمز السري", "رمز سري", "رمز المرور",
        "الرقم السري", "رقم سري"};

    /** True when text names a PIN or password: "Enter PIN", "pin_code", "كلمة المرور", "الرمز السري". */
    static boolean namesSecret(String text) {
        if (text == null || text.isEmpty()) return false;
        // camelCase and ALLCaps boundaries become word breaks: pinCode, enterPIN, PINEntry.
        String split = text.replaceAll("([a-z0-9])([A-Z])", "$1 $2").replaceAll("([A-Z]+)([A-Z][a-z])", "$1 $2");
        for (String w : SafetyFloor.words(split)) {
            if (SECRET_WORDS.contains(w.replaceAll("[0-9]+$", ""))) return true;
        }
        String n = String.join(" ", SafetyFloor.words(text));
        for (String p : SECRET_AR) if ((" " + n + " ").contains(" " + p)) return true;
        return false;
    }

    /** "pkg:id/pin_entry" to "pin_entry"; null stays null. */
    private static String viewIdName(String id) {
        if (id == null) return null;
        int slash = id.lastIndexOf('/');
        return slash >= 0 ? id.substring(slash + 1) : id;
    }

    public static boolean isPasswordInputType(int inputType) {
        int cls = inputType & TYPE_MASK_CLASS;
        int variation = inputType & TYPE_MASK_VARIATION;
        if (cls == TYPE_CLASS_TEXT) {
            return variation == TYPE_TEXT_VARIATION_PASSWORD || variation == TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    || variation == TYPE_TEXT_VARIATION_WEB_PASSWORD;
        }
        return cls == TYPE_CLASS_NUMBER && variation == TYPE_NUMBER_VARIATION_PASSWORD;
    }

    /** The text a sensitive node may carry: MASK when non-empty, "" when empty. */
    public static String mask(CharSequence real) {
        return real == null || real.length() == 0 ? "" : MASK;
    }
}
