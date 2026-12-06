package app.tvpilot.daemon.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The safety floor for tv_open_link (protocol/README.md section 9.2): classifies the URI and the package that
 * would handle it (keywords and prices as {@link SafetyFloor} matches them on screen), and keeps the pending
 * confirmations that a {@code confirmed: true} retry must match.
 */
public final class LinkSafety {
    public static final int EXPIRES_S = SafetyFloor.EXPIRES_S;

    /** A flagged link. */
    public static final class Flag {
        public final String category;
        public final List<String> matched;

        Flag(String category, List<String> matched) {
            this.category = category;
            this.matched = matched;
        }
    }

    /** System Settings packages, Android's and vendor equivalents. */
    static final List<String> SETTINGS_PACKAGES = SafetyFloor.SETTINGS_PACKAGES;

    private final Map<String, Long> pending = new HashMap<>();

    /** The flag for this link, or null if it looks harmless. */
    public static Flag classify(String uri, String handler) {
        if (isSettings(uri, handler)) {
            return new Flag("settings", new ArrayList<>(Arrays.asList(handler == null ? "settings" : handler)));
        }
        SafetyFloor.Flag f = SafetyFloor.text(decode(uri), "link");
        return f == null ? null : new Flag(f.category, f.matched);
    }

    static boolean isSettings(String uri, String handler) {
        if (handler != null && (SETTINGS_PACKAGES.contains(handler) || handler.endsWith(".settings"))) return true;
        String u = uri.toLowerCase(Locale.ROOT);
        return u.startsWith("settings:") || u.contains("android.settings.") || u.startsWith("package:");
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
