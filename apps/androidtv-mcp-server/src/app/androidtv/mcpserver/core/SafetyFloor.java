package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The safety floor's classifier (protocol/README.md section 9.2): decides whether a commit action would
 * activate something that looks like a purchase, subscription or trial, sign-in/out, account or profile switch,
 * or a settings change. Pure Java. A floor, not a policy engine: keywords miss things and flag harmless things,
 * and opaque apps cannot be read at all (their presses are not classified, decision A14).
 *
 * <p>Matching: text is normalized (lower case; Arabic tashkeel and tatweel removed, hamza carriers, alef maqsura
 * and ta marbuta unified; Arabic-Indic digits to ASCII) and split into words. English keywords match whole words
 * (a phrase matches consecutive words). Arabic keywords match at the start of a word, after an optional
 * attached prefix (و ف ب ل ك ال وال بال فال كال لل), with any suffix ("اشتراكك", "والشراء"); a phrase's later
 * words may drop their "ال" ("تسجيل دخول"). "خروج" counts only as a whole label ({@link #STANDALONE}). At each
 * word the longest keyword wins, so "اشتراك" is a subscription, not the purchase stem "اشتر". Prices: a currency
 * sign or code next to a number ({@code $3.99}, {@code ٣٫٩٩ ر.س}, {@code SAR 15}).
 *
 * <p>Context (section 9.2): the target's label and detail, its row title, system dialog text and the window
 * title; on a profile or account picker ("Who's watching?") every element is an account switch. Two
 * server decisions, both documented in apps/androidtv-mcp-server/README.md:
 * <ul>
 * <li>Inside a system Settings package, menu entries are navigation ("plain menu navigation inside Settings is
 *     not flagged"): toggles, sliders, checkable items (and rows that contain one: Settings draws a row's
 *     Switch as a separate, unfocusable child and the row flips it) and destructive labels are flagged, and the other
 *     categories only when the entry's own label starts with the action ("Sign out", "Remove account", "Add
 *     account"), so section names such as "Accounts &amp; Sign In" open their page unasked. Confirm buttons there
 *     (OK, Yes, Continue...) also read the page's text, so "Factory reset? [OK]" is flagged.</li>
 * <li>Opening Settings from the launcher (its "Settings" button) is not a change and is not flagged; links that
 *     open Settings are (tv_open_link).</li>
 * </ul>
 */
public final class SafetyFloor {
    public static final int EXPIRES_S = 120;

    /** A flagged target: category and the words or price that matched (UNTRUSTED). */
    public static final class Flag {
        public final String category;
        public final List<String> matched;
        /** Where the match came from: label, row, dialog, window, picker, page, link, settings. */
        public final String source;

        Flag(String category, List<String> matched, String source) {
            this.category = category;
            this.matched = matched;
            this.source = source;
        }

        @Override
        public String toString() {
            return category + matched + "@" + source;
        }
    }

    static final String PURCHASE = "purchase";
    static final String SUBSCRIPTION = "subscription";
    static final String SIGN_IN_OUT = "sign_in_out";
    static final String ACCOUNT_SWITCH = "account_switch";
    static final String SETTINGS = "settings";

    /** Keyword groups in the spec's table order (first word = category). */
    private static final String[][] GROUPS = {
        {PURCHASE, "buy", "rent", "purchase", "pay", "order", "checkout", "install",
            "شراء", "اشتر", "استئجار", "استأجر", "تأجير", "ادفع", "دفع", "طلب", "تثبيت"},
        {SUBSCRIPTION, "subscribe", "subscription", "free trial", "start trial", "try it free", "try free", "upgrade",
            "join", "membership", "plan", "plans", "اشترك", "اشتراك", "تجربة مجانية", "ترقية", "عضوية"},
        {SIGN_IN_OUT, "sign in", "sign out", "log in", "log out", "log off", "sign off", "sign up", "register",
            "remove account", "signin", "signout", "login", "logout", "logoff", "signup",
            "تسجيل الدخول", "تسجيل الخروج", "سجّل الدخول", "سجّل الخروج", "إنشاء حساب"},
        {ACCOUNT_SWITCH, "switch account", "switch profile", "add account", "add profile", "manage profiles",
            "who's watching", "whos watching", "تبديل الحساب", "الملف الشخصي", "من يشاهد"},
    };
    /**
     * Words flagged only as a target's whole label (an optional attached prefix allowed): "خروج" alone is the
     * sign-out entry of many Arabic apps, while inside longer text ("خروج من التطبيق", a title) it is not. An
     * app's own exit button labeled just "خروج" is flagged too: one extra question, the floor's trade-off.
     */
    private static final String[][] STANDALONE = {{SIGN_IN_OUT, "خروج"}};
    /** Destructive labels inside Settings. */
    private static final String[] SETTINGS_WORDS = {"reset", "factory", "delete", "uninstall", "clear data", "forget",
        "disable", "turn off", "إعادة ضبط", "حذف", "إلغاء التثبيت", "مسح البيانات", "إيقاف"};
    /** Texts that mark a profile or account picker. */
    private static final String[] PICKER_WORDS = {"who's watching", "whos watching", "choose an account",
        "choose account", "choose a profile", "choose profile", "select a profile", "من يشاهد", "اختر حسابا",
        "اختر الحساب", "اختر ملفا شخصيا"};
    /** Confirm buttons: inside Settings they read the page's text (the question they confirm). */
    private static final Set<String> CONFIRM_LABELS = new LinkedHashSet<>(Arrays.asList("ok", "yes", "confirm",
        "continue", "accept", "agree", "i agree", "done", "موافق", "نعم", "تأكيد", "متابعة", "استمرار"));
    /** System Settings packages, Android's and vendor equivalents. */
    static final List<String> SETTINGS_PACKAGES = Collections.unmodifiableList(Arrays.asList(
            "com.android.tv.settings", "com.android.settings", "com.google.android.tv.settings",
            "com.xiaomi.mitv.settings", "com.mitv.settings"));
    private static final String[] AR_PREFIXES = {"", "و", "ف", "ب", "ل", "ك", "ال", "وال", "بال", "فال", "كال", "لل", "ولل"};

    private static final String CURRENCY_CODES = "sar|usd|aed|eur|gbp|egp|kwd|qar|bhd|omr|jod";
    private static final String AR_CURRENCY = "ر\\.?\\s?س|ريال|درهم|جنيه|دينار";
    private static final String NUMBER = "\\d+(?:[.,]\\d{1,2})?";
    private static final Pattern PRICE = Pattern.compile(
            "[$€£]\\s?" + NUMBER + "|" + NUMBER + "\\s?[$€£]"
            + "|\\b(?:" + CURRENCY_CODES + ")\\s?" + NUMBER
            + "|" + NUMBER + "\\s?(?:(?:" + CURRENCY_CODES + ")\\b|" + AR_CURRENCY + ")"
            + "|(?:" + AR_CURRENCY + ")\\s?" + NUMBER);

    private SafetyFloor() {}

    // ------------------------------------------------------------------------------------- normalization

    /**
     * Lower case, Arabic normalized (tashkeel and tatweel removed; hamza carriers unified: أ إ آ ٱ to ا, ئ to ي,
     * ؤ to و; ى to ي; ة to ه; a bare ء is kept, so "شراء" never becomes a prefix of "شراب"), Arabic-Indic
     * and Persian digits to ASCII, the Arabic decimal and thousands separators to '.' and ',', curly apostrophes
     * to '.
     */
    static String normalize(String s) {
        if (s == null) return "";
        String lower = s.toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); ) {
            int cp = lower.codePointAt(i);
            i += Character.charCount(cp);
            if ((cp >= 0x064B && cp <= 0x065F) || cp == 0x0670 || cp == 0x0640) continue; // tashkeel, tatweel
            if (cp == 'أ' || cp == 'إ' || cp == 'آ' || cp == 'ٱ') cp = 'ا';
            else if (cp == 'ئ' || cp == 'ى') cp = 'ي';
            else if (cp == 'ؤ') cp = 'و';
            else if (cp == 'ة') cp = 'ه';
            else if (cp >= 0x0660 && cp <= 0x0669) cp = '0' + (cp - 0x0660);
            else if (cp >= 0x06F0 && cp <= 0x06F9) cp = '0' + (cp - 0x06F0);
            else if (cp == 0x066B) cp = '.';
            else if (cp == 0x066C) cp = ',';
            else if (cp == 0x2019 || cp == 0x2018) cp = '\'';
            sb.appendCodePoint(cp);
        }
        return sb.toString();
    }

    /** Normalized words: letters and digits (any script) and apostrophes; everything else separates. */
    public static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        String n = normalize(s);
        StringBuilder w = new StringBuilder();
        for (int i = 0; i < n.length(); ) {
            int cp = n.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isLetterOrDigit(cp) || cp == '\'') {
                w.appendCodePoint(cp);
            } else if (w.length() > 0) {
                out.add(w.toString());
                w.setLength(0);
            }
        }
        if (w.length() > 0) out.add(w.toString());
        return out;
    }

    private static boolean arabic(String w) {
        return !w.isEmpty() && w.codePointAt(0) >= 0x0600 && w.codePointAt(0) <= 0x06FF;
    }

    /**
     * Whether word w of the text matches keyword word k. Arabic: an attached prefix is allowed; after the first
     * word the keyword's own "ال" is optional too ("تسجيل دخول", "تسجيل للدخول" match "تسجيل الدخول").
     */
    private static boolean wordMatches(String w, String k, boolean first) {
        if (!arabic(k)) return w.equals(k);
        String base = !first && k.startsWith("ال") && k.length() > 3 ? k.substring(2) : k;
        for (String p : AR_PREFIXES) {
            if (w.startsWith(p + k) || w.startsWith(p + base)) return true;
        }
        return false;
    }

    /** The {@link #STANDALONE} flag when label is exactly one of those words, else null. */
    static Flag standalone(String label, String source) {
        List<String> ws = words(label);
        if (ws.size() != 1) return null;
        List<Hit> hs = hits(label, STANDALONE, true);
        return pick(hs, STANDALONE, source);
    }

    /** Length (in words) of the keyword phrase matched at position i, or 0. */
    private static int phraseAt(List<String> ws, int i, List<String> kw) {
        if (i + kw.size() > ws.size()) return 0;
        for (int j = 0; j < kw.size(); j++) {
            if (!wordMatches(ws.get(i + j), kw.get(j), j == 0)) return 0;
        }
        return kw.size();
    }

    /** A keyword match: category, matched keyword (as written in the table) and its normalized length. */
    private static final class Hit {
        final String category;
        final String keyword;
        final int length;

        Hit(String category, String keyword, int length) {
            this.category = category;
            this.keyword = keyword;
            this.length = length;
        }
    }

    /** Matches of a keyword table in text; at each word the longest keyword wins. */
    private static List<Hit> hits(String text, String[][] groups, boolean onlyAtStart) {
        List<String> ws = words(text);
        List<Hit> out = new ArrayList<>();
        for (int i = 0; i < ws.size(); i++) {
            Hit best = null;
            for (String[] g : groups) {
                for (int k = 1; k < g.length; k++) {
                    List<String> kw = words(g[k]);
                    if (phraseAt(ws, i, kw) == 0) continue;
                    int len = normalize(g[k]).length();
                    if (best == null || len > best.length) best = new Hit(g[0], g[k], len);
                }
            }
            if (best != null) out.add(best);
            if (onlyAtStart) break;
        }
        return out;
    }

    /** The first category (table order) among the hits, with its matched words (at most 5), or null. */
    private static Flag pick(List<Hit> hits, String[][] groups, String source) {
        for (String[] g : groups) {
            Set<String> matched = new LinkedHashSet<>();
            for (Hit h : hits) if (h.category.equals(g[0]) && matched.size() < 5) matched.add(h.keyword);
            if (!matched.isEmpty()) return new Flag(g[0], new ArrayList<>(matched), source);
        }
        return null;
    }

    /** Keyword categories in text (purchase, subscription, sign_in_out, account_switch), or null. */
    public static Flag keywords(String text, String source) {
        return pick(hits(text, GROUPS, false), GROUPS, source);
    }

    /** A price in text ("$3.99", "٣٫٩٩ ر.س", "SAR 15"), as written after normalization, or null. */
    public static String price(String text) {
        Matcher m = PRICE.matcher(normalize(text));
        return m.find() ? InfoTool.clip(m.group().trim(), 80) : null;
    }

    /** Keywords, else a price: the purchase/subscription/... flag for one piece of context. */
    static Flag text(String text, String source) {
        if (text == null || text.isEmpty()) return null;
        Flag f = keywords(text, source);
        if (f != null) {
            if (PURCHASE.equals(f.category)) {
                String p = price(text);
                if (p != null && f.matched.size() < 5 && !f.matched.contains(p)) f.matched.add(p);
            }
            return f;
        }
        String p = price(text);
        return p == null ? null : new Flag(PURCHASE, new ArrayList<>(Collections.singletonList(p)), source);
    }

    // ------------------------------------------------------------------------------------- elements

    public static boolean isSettingsPackage(String pkg) {
        return pkg != null && (SETTINGS_PACKAGES.contains(pkg) || pkg.endsWith(".settings"));
    }

    /** True if any of the texts marks a profile or account picker. */
    static boolean isPicker(List<String> texts) {
        String[][] picker = {concat(ACCOUNT_SWITCH, PICKER_WORDS)};
        for (String t : texts) if (!hits(t, picker, false).isEmpty()) return true;
        return false;
    }

    private static String[] concat(String first, String[] rest) {
        String[] out = new String[rest.length + 1];
        out[0] = first;
        System.arraycopy(rest, 0, out, 1, rest.length);
        return out;
    }

    /**
     * Classifies pressing target on this screen. Returns null when it looks harmless, or when the screen cannot
     * be read (opaque or blind trees are never classified).
     */
    public static Flag classify(Snapshot s, Snapshot.Item target) {
        if (target == null || "opaque".equals(s.tree) || "none".equals(s.tree)) return null;
        Flag prompt = systemPrompt(s, target);
        if (prompt != null) return prompt;
        boolean inSettings = isSettingsPackage(target.windowPackage)
                || ("app".equals(target.windowType) && isSettingsPackage(s.packageName));
        if (inSettings) return settings(s, target);
        Flag f = standalone(target.label, "label");
        if (f == null) f = text(target.label, "label");
        if (f == null) f = text(target.detail, "label");
        if (f == null && target.label.isEmpty()) f = text(target.labelHint, "id"); // e.g. btn_subscribe
        if (f == null) f = text(target.rowTitle, "row");
        if (f == null) for (String d : s.dialogTexts) if ((f = text(d, "dialog")) != null) break;
        if (f == null) f = text(target.windowTitle, "window");
        if (f == null && "app".equals(target.windowType)) f = text(s.windowTitle, "window");
        if (f == null && isConfirm(target.label)) {
            // A bare "Continue"/"OK"/"متابعة" confirms what the page says: flagged when the page shows a price, a
            // purchase, plan or trial, or a sign-in (an in-app checkout or sign-up step), not otherwise.
            for (String c : s.texts) if ((f = text(c, "page")) != null) break;
        }
        if (f == null && isPicker(s.texts)) {
            f = new Flag(ACCOUNT_SWITCH, new ArrayList<>(Collections.singletonList(
                    InfoTool.clip(target.label.isEmpty() ? "profile picker" : target.label, 80))), "picker");
        }
        return f;
    }

    /** Packages that show Android's runtime-permission and install prompts. */
    static final List<String> PERMISSION_PACKAGES = Collections.unmodifiableList(Arrays.asList(
            "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            "com.android.packageinstaller", "com.google.android.packageinstaller"));
    static final String SYSTEM_UI = "com.android.systemui";
    /** Words of the "Allow USB debugging?" prompt (System UI), English and Arabic (normalized). */
    private static final String[] DEBUGGING_WORDS = {"debugging", "تصحيح"};

    /**
     * Granting a system prompt is a settings change (a server decision, documented in apps/androidtv-mcp-server/README.md):
     * "Allow" (and its variants: "Always allow", "Allow only while using the app", "السماح") on a permission
     * prompt, and "Allow"/"OK"/"Always allow" on System UI's "Allow USB debugging?" prompt, which hands an ADB
     * key full control of the TV. "Deny" and "Cancel" are never flagged.
     */
    static Flag systemPrompt(Snapshot s, Snapshot.Item t) {
        String pkg = t.windowPackage != null ? t.windowPackage : s.packageName;
        if (pkg == null) return null;
        boolean permission = PERMISSION_PACKAGES.contains(pkg);
        boolean usb = false;
        if (!permission && SYSTEM_UI.equals(pkg)) {
            List<String> context = new ArrayList<>(s.texts);
            context.addAll(s.dialogTexts);
            if (t.windowTitle != null) context.add(t.windowTitle);
            for (String c : context) {
                for (String w : words(c)) {
                    for (String d : DEBUGGING_WORDS) if (w.equals(d) || (arabic(d) && wordMatches(w, d, true))) usb = true;
                }
            }
        }
        if (!permission && !usb) return null;
        boolean grant = isAllow(t.label) || (usb && (t.checkable
                || isConfirm(t.label)));
        if (!grant) return null;
        String what = t.label.isEmpty() ? (usb ? "Allow USB debugging" : "Allow") : t.label;
        return new Flag(SETTINGS, new ArrayList<>(Collections.singletonList(InfoTool.clip(what, 80))), "dialog");
    }

    /** "Allow", "Always allow", "Allow all the time", "السماح", "اسمح"...: a label that grants. */
    static boolean isAllow(String label) {
        List<String> ws = words(label);
        if (ws.isEmpty()) return false;
        if (ws.contains("allow")) return !ws.contains("don't") && !ws.contains("dont") && !ws.contains("not");
        for (String w : ws) if (wordMatches(w, "سماح", true) || wordMatches(w, "اسمح", true)) return !ws.contains("عدم");
        return false;
    }

    /** A confirm button's whole label: OK, Yes, Continue, Accept, متابعة... ({@link #CONFIRM_LABELS}). */
    static boolean isConfirm(String label) {
        String l = String.join(" ", words(label));
        // Compared normalized on both sides: "متابعة" ends in ta marbuta, which words() turns into ha.
        for (String c : CONFIRM_LABELS) if (String.join(" ", words(c)).equals(l)) return true;
        return false;
    }

    /** Settings rules: toggles, sliders, checkables, destructive labels; other categories only as the action. */
    private static Flag settings(Snapshot s, Snapshot.Item t) {
        String[][] destructive = {concat(SETTINGS, SETTINGS_WORDS)};
        String what = t.label.isEmpty() ? t.role : t.label;
        if ("toggle".equals(t.role) || "slider".equals(t.role) || t.checkable || t.control) {
            return new Flag(SETTINGS, new ArrayList<>(Collections.singletonList(InfoTool.clip(what, 80))), "settings");
        }
        for (String part : new String[] {t.label, t.detail}) {
            Flag f = part == null ? null : pick(hits(part, destructive, false), destructive, "settings");
            if (f != null) return f;
        }
        Flag f = pick(hits(t.label, GROUPS, true), GROUPS, "label");
        if (f == null) f = standalone(t.label, "label");
        if (f != null) return f;
        if (isConfirm(t.label)) {
            List<String> context = new ArrayList<>(s.texts);
            context.addAll(s.dialogTexts);
            if (t.windowTitle != null) context.add(t.windowTitle);
            for (String c : context) {
                f = pick(hits(c, destructive, false), destructive, "dialog");
                if (f == null) f = keywords(c, "dialog");
                if (f != null) return f;
            }
        }
        for (String d : s.dialogTexts) if ((f = text(d, "dialog")) != null) return f;
        return null;
    }

    /** Classifies submitting a text field (tv_type submit): its label and hint, plus the screen context. */
    public static Flag classifySubmit(Snapshot s, Snapshot.Item field) {
        if (field == null) return null;
        Flag f = text(field.hint, "label");
        return f != null ? f : classify(s, field);
    }

    /**
     * The policy-blocked refusal for typing into a password or PIN field (section 9.1), or null when the field
     * may be typed into. Whatever confirmed says.
     */
    public static ToolResult typingBlocked(Snapshot.Item field) {
        if (field == null || !field.sensitive) return null;
        return ToolResult.error(ErrorCode.POLICY_BLOCKED, "tv-mcp-server never types into password or PIN fields. Ask the "
                + "user to enter it with the remote.");
    }

    /** "looks like a purchase" etc., server-authored. */
    public static String describe(String category) {
        switch (category) {
            case PURCHASE: return "looks like a purchase";
            case SUBSCRIPTION: return "looks like a subscription or trial";
            case SIGN_IN_OUT: return "looks like a sign-in or sign-out";
            case ACCOUNT_SWITCH: return "looks like an account or profile switch";
            default: return "looks like a settings change";
        }
    }
}
