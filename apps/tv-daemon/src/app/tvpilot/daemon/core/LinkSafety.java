package app.tvpilot.daemon.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The safety floor for tv_open_link (protocol/README.md section 9.2): classifies the URI and the package that
 * would handle it, and keeps the pending confirmations that a {@code confirmed: true} retry must match.
 * A floor, not a policy engine: keywords miss things and flag harmless things.
 */
public final class LinkSafety {
    public static final int EXPIRES_S = 120;

    /** A flagged link. */
    public static final class Flag {
        public final String category;
        public final List<String> matched;

        Flag(String category, List<String> matched) {
            this.category = category;
            this.matched = matched;
        }
    }

    private static final String[][] WORDS = {
        {"purchase", "buy", "rent", "purchase", "pay", "order", "checkout", "شراء", "اشتر", "استئجار", "ادفع", "دفع", "طلب"},
        {"subscription", "subscribe", "subscription", "free trial", "start trial", "upgrade", "join", "membership",
            "plan", "اشترك", "اشتراك", "تجربة مجانية", "ترقية", "عضوية"},
        {"sign_in_out", "sign in", "sign out", "signin", "signout", "log in", "log out", "login", "logout",
            "sign up", "signup", "register", "remove account", "تسجيل الدخول", "تسجيل الخروج", "إنشاء حساب"},
        {"account_switch", "switch account", "switch profile", "add account", "add profile", "manage profiles",
            "who's watching", "whos watching", "تبديل الحساب", "الملف الشخصي", "من يشاهد"},
    };
    private static final Pattern PRICE = Pattern.compile(
            "([$€£]\\s?\\d+([.,]\\d{1,2})?)|(\\b(sar|usd|eur|aed)\\s?\\d+)|(\\d+([.,٫]\\d{1,2})?\\s?(ر\\.س|sar|usd))"
                    + "|([٠-٩]+([٫,][٠-٩]{1,2})?\\s?ر\\.س)");
    /** System Settings packages, Android's and vendor equivalents. */
    static final List<String> SETTINGS_PACKAGES = Arrays.asList("com.android.tv.settings", "com.android.settings",
            "com.google.android.tv.settings", "com.xiaomi.mitv.settings", "com.mitv.settings");

    private final Map<String, Long> pending = new HashMap<>();

    /** The flag for this link, or null if it looks harmless. */
    public static Flag classify(String uri, String handler) {
        if (isSettings(uri, handler)) {
            return new Flag("settings", new ArrayList<>(Arrays.asList(handler == null ? "settings" : handler)));
        }
        String text = " " + words(decode(uri)) + " ";
        for (String[] group : WORDS) {
            List<String> matched = new ArrayList<>();
            for (int i = 1; i < group.length; i++) {
                String w = group[i];
                boolean arabic = w.codePointAt(0) > 0x0600;
                if (arabic ? text.contains(w) : text.contains(" " + w + " ")) matched.add(w);
                if (matched.size() == 5) break;
            }
            if (!matched.isEmpty()) return new Flag(group[0], matched);
        }
        Matcher m = PRICE.matcher(decode(uri).toLowerCase(Locale.ROOT));
        if (m.find()) return new Flag("purchase", new ArrayList<>(Arrays.asList(InfoTool.clip(m.group().trim(), 80))));
        return null;
    }

    static boolean isSettings(String uri, String handler) {
        if (handler != null && (SETTINGS_PACKAGES.contains(handler) || handler.endsWith(".settings"))) return true;
        String u = uri.toLowerCase(Locale.ROOT);
        return u.startsWith("settings:") || u.contains("android.settings.") || u.startsWith("package:");
    }

    /** Lower-cased words: letters and digits (any script), apostrophes kept, everything else a space. */
    static String words(String s) {
        StringBuilder sb = new StringBuilder();
        boolean space = true;
        String lower = s.toLowerCase(Locale.ROOT);
        for (int i = 0; i < lower.length(); ) {
            int cp = lower.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isLetterOrDigit(cp) || cp == '\'' || cp == '’') {
                sb.appendCodePoint(cp == '’' ? '\'' : cp);
                space = false;
            } else if (!space) {
                sb.append(' ');
                space = true;
            }
        }
        return sb.toString().trim();
    }

    /** Percent-decoding (UTF-8) with '+' as space; malformed escapes are kept as-is. */
    static String decode(String s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < b.length; i++) {
            if (b[i] == '+') {
                out.write(' ');
            } else if (b[i] == '%' && i + 2 < b.length && hex(b[i + 1]) >= 0 && hex(b[i + 2]) >= 0) {
                out.write(hex(b[i + 1]) * 16 + hex(b[i + 2]));
                i += 2;
            } else {
                out.write(b[i]);
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static int hex(byte c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }

    private static String key(String uri, String pkg) {
        return uri + "\n" + (pkg == null ? "" : pkg);
    }

    /** Records that needs-confirmation was returned for this link at nowMs. */
    public synchronized void ask(String uri, String pkg, long nowMs) {
        pending.entrySet().removeIf(e -> nowMs - e.getValue() > EXPIRES_S * 1000L);
        pending.put(key(uri, pkg), nowMs);
    }

    /** Consumes a matching, unexpired confirmation: one confirmation covers one activation. */
    public synchronized boolean confirm(String uri, String pkg, long nowMs) {
        Long at = pending.remove(key(uri, pkg));
        return at != null && nowMs - at <= EXPIRES_S * 1000L;
    }
}
