package app.androidtv.mcpserver.core;

/** Text helpers shared by everything that reports screen or device text. */
public final class Text {
    private Text() {}

    /** Collapses whitespace (newlines included) and trims; null stays null. */
    static String norm(String s) {
        if (s == null) return null;
        StringBuilder sb = new StringBuilder(s.length());
        boolean space = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                space = sb.length() > 0;
            } else {
                if (space) sb.append(' ');
                space = false;
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Cuts to at most max Unicode code points (the contract counts code points); null becomes "". */
    public static String clip(String s, int max) {
        if (s == null) return "";
        if (s.codePointCount(0, s.length()) <= max) return s;
        return s.substring(0, s.offsetByCodePoints(0, max));
    }
}
