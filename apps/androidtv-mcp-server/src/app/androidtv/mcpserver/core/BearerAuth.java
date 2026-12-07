package app.androidtv.mcpserver.core;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Supplier;

/** Checks {@code Authorization: Bearer <token>} against the pairing token in constant time. */
public final class BearerAuth {
    private final Supplier<String> token;

    /** The supplier is read on every request so a regenerated token takes effect at once. */
    public BearerAuth(Supplier<String> token) {
        this.token = token;
    }

    /** True only for exactly one Authorization header carrying the current token. */
    public boolean accepts(List<String> authorizationHeaders) {
        String expected = token.get();
        if (expected == null || expected.isEmpty() || authorizationHeaders.size() != 1) return false;
        String presented = bearerToken(authorizationHeaders.get(0));
        if (presented == null) return false;
        return constantTimeEquals(presented.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8));
    }

    /** The token from "Bearer <token>" (scheme case-insensitive), or null. */
    static String bearerToken(String header) {
        if (header == null) return null;
        String h = header.trim();
        if (h.length() < 7 || !h.regionMatches(true, 0, "Bearer ", 0, 7)) return null;
        String t = h.substring(7).trim();
        return t.isEmpty() || t.indexOf(' ') >= 0 ? null : t;
    }

    /** Runs in time that depends only on the expected length, not on where the inputs differ. */
    static boolean constantTimeEquals(byte[] presented, byte[] expected) {
        int diff = presented.length ^ expected.length;
        for (int i = 0; i < expected.length; i++) {
            byte p = i < presented.length ? presented[i] : 0;
            diff |= p ^ expected[i];
        }
        return diff == 0;
    }
}
