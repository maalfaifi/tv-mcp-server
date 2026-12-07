package app.androidtv.mcpserver.core;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A small, strict JSON (RFC 8259) parser and serializer. Pure Java, no Android dependencies.
 *
 * <p>Parsed values map to: object = {@code LinkedHashMap<String, Object>} (key order kept), array =
 * {@code ArrayList<Object>}, string = {@code String}, true/false = {@code Boolean}, null = {@code null},
 * integer = {@code Long} (or {@code BigInteger} if it does not fit), other numbers = {@code Double}.
 *
 * <p>Strict means: no comments, no trailing commas, no leading zeros, no raw control characters in strings,
 * no unpaired surrogate escapes, no duplicate object keys, no trailing garbage, invalid UTF-8 is rejected.
 */
public final class Json {
    /** Deeper than anything the contract uses (the bundled tool list nests 19 levels). */
    static final int MAX_DEPTH = 128;

    private Json() {}

    /** Thrown for malformed input; {@link #position} is the char offset (or byte offset for bad UTF-8). */
    public static final class JsonException extends Exception {
        private static final long serialVersionUID = 1L;
        public final int position;

        JsonException(String message, int position) {
            super(message + " at offset " + position);
            this.position = position;
        }
    }

    // ------------------------------------------------------------------------------------------ parsing

    /** Parses UTF-8 bytes; invalid UTF-8 and a byte-order mark are errors. */
    public static Object parse(byte[] utf8) throws JsonException {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(utf8)).toString();
        } catch (CharacterCodingException e) {
            throw new JsonException("invalid UTF-8", 0);
        }
        return parse(text);
    }

    public static Object parse(String text) throws JsonException {
        Parser p = new Parser(text);
        p.skipWs();
        Object v = p.value(0);
        p.skipWs();
        if (p.pos != text.length()) throw p.error("unexpected trailing data");
        return v;
    }

    private static final class Parser {
        final String s;
        int pos;

        Parser(String s) {
            this.s = s;
        }

        JsonException error(String msg) {
            return new JsonException(msg, pos);
        }

        void skipWs() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
                else break;
            }
        }

        Object value(int depth) throws JsonException {
            if (pos >= s.length()) throw error("unexpected end of input");
            char c = s.charAt(pos);
            switch (c) {
                case '{': return object(depth + 1);
                case '[': return array(depth + 1);
                case '"': return string();
                case 't': literal("true"); return Boolean.TRUE;
                case 'f': literal("false"); return Boolean.FALSE;
                case 'n': literal("null"); return null;
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) return number();
                    throw error("unexpected character '" + printable(c) + "'");
            }
        }

        void literal(String word) throws JsonException {
            if (!s.startsWith(word, pos)) throw error("invalid literal");
            pos += word.length();
        }

        Map<String, Object> object(int depth) throws JsonException {
            if (depth > MAX_DEPTH) throw error("nesting deeper than " + MAX_DEPTH);
            pos++; // '{'
            Map<String, Object> out = new LinkedHashMap<>();
            skipWs();
            if (peek() == '}') {
                pos++;
                return out;
            }
            while (true) {
                skipWs();
                if (peek() != '"') throw error("expected string key");
                int keyPos = pos;
                String key = string();
                if (out.containsKey(key)) throw new JsonException("duplicate key \"" + key + "\"", keyPos);
                skipWs();
                if (peek() != ':') throw error("expected ':'");
                pos++;
                skipWs();
                out.put(key, value(depth));
                skipWs();
                char c = peek();
                pos++;
                if (c == '}') return out;
                if (c != ',') {
                    pos--;
                    throw error("expected ',' or '}'");
                }
            }
        }

        List<Object> array(int depth) throws JsonException {
            if (depth > MAX_DEPTH) throw error("nesting deeper than " + MAX_DEPTH);
            pos++; // '['
            List<Object> out = new ArrayList<>();
            skipWs();
            if (peek() == ']') {
                pos++;
                return out;
            }
            while (true) {
                skipWs();
                out.add(value(depth));
                skipWs();
                char c = peek();
                pos++;
                if (c == ']') return out;
                if (c != ',') {
                    pos--;
                    throw error("expected ',' or ']'");
                }
            }
        }

        char peek() throws JsonException {
            if (pos >= s.length()) throw error("unexpected end of input");
            return s.charAt(pos);
        }

        String string() throws JsonException {
            pos++; // opening quote
            StringBuilder sb = null;
            int start = pos;
            while (true) {
                if (pos >= s.length()) throw error("unterminated string");
                char c = s.charAt(pos);
                if (c == '"') {
                    String out = sb == null ? s.substring(start, pos) : sb.append(s, start, pos).toString();
                    pos++;
                    return out;
                }
                if (c < 0x20) throw error("raw control character in string");
                if (c == '\\') {
                    if (sb == null) sb = new StringBuilder();
                    sb.append(s, start, pos);
                    escape(sb);
                    start = pos;
                    continue;
                }
                if (Character.isSurrogate(c)) {
                    // Raw surrogates can only appear as a valid pair (the UTF-8 decoder guarantees it for
                    // byte input; String input is checked here).
                    if (Character.isHighSurrogate(c) && pos + 1 < s.length()
                            && Character.isLowSurrogate(s.charAt(pos + 1))) {
                        pos += 2;
                        continue;
                    }
                    throw error("unpaired surrogate");
                }
                pos++;
            }
        }

        void escape(StringBuilder sb) throws JsonException {
            pos++; // backslash
            if (pos >= s.length()) throw error("unterminated escape");
            char c = s.charAt(pos++);
            switch (c) {
                case '"': sb.append('"'); return;
                case '\\': sb.append('\\'); return;
                case '/': sb.append('/'); return;
                case 'b': sb.append('\b'); return;
                case 'f': sb.append('\f'); return;
                case 'n': sb.append('\n'); return;
                case 'r': sb.append('\r'); return;
                case 't': sb.append('\t'); return;
                case 'u': {
                    char u = hex4();
                    if (Character.isHighSurrogate(u)) {
                        if (!s.startsWith("\\u", pos)) throw error("unpaired surrogate escape");
                        pos += 2;
                        char low = hex4();
                        if (!Character.isLowSurrogate(low)) throw error("unpaired surrogate escape");
                        sb.append(u).append(low);
                    } else if (Character.isLowSurrogate(u)) {
                        throw error("unpaired surrogate escape");
                    } else {
                        sb.append(u);
                    }
                    return;
                }
                default:
                    pos--;
                    throw error("invalid escape '\\" + printable(c) + "'");
            }
        }

        char hex4() throws JsonException {
            if (pos + 4 > s.length()) throw error("truncated \\u escape");
            int v = 0;
            for (int i = 0; i < 4; i++) {
                int d = Character.digit(s.charAt(pos), 16);
                if (d < 0 || s.charAt(pos) > 'f') throw error("bad hex digit in \\u escape");
                v = v * 16 + d;
                pos++;
            }
            return (char) v;
        }

        Object number() throws JsonException {
            int start = pos;
            if (s.charAt(pos) == '-') pos++;
            if (pos >= s.length()) throw error("truncated number");
            char c = s.charAt(pos);
            if (c == '0') {
                pos++;
                if (pos < s.length() && isDigit(s.charAt(pos))) throw error("leading zero in number");
            } else if (c >= '1' && c <= '9') {
                digits();
            } else {
                throw error("invalid number");
            }
            boolean integral = true;
            if (pos < s.length() && s.charAt(pos) == '.') {
                integral = false;
                pos++;
                if (pos >= s.length() || !isDigit(s.charAt(pos))) throw error("expected digit after '.'");
                digits();
            }
            if (pos < s.length() && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                integral = false;
                pos++;
                if (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) pos++;
                if (pos >= s.length() || !isDigit(s.charAt(pos))) throw error("expected digit in exponent");
                digits();
            }
            String lexeme = s.substring(start, pos);
            if (integral) {
                BigInteger big = new BigInteger(lexeme);
                return big.bitLength() < 64 ? (Object) big.longValue() : big;
            }
            double d = Double.parseDouble(lexeme);
            if (Double.isInfinite(d)) throw new JsonException("number out of range", start);
            return d;
        }

        void digits() {
            while (pos < s.length() && isDigit(s.charAt(pos))) pos++;
        }

        static boolean isDigit(char c) {
            return c >= '0' && c <= '9';
        }
    }

    private static String printable(char c) {
        return c < 0x20 ? String.format("\\u%04x", (int) c) : String.valueOf(c);
    }

    // ------------------------------------------------------------------------------------------ writing

    /** Serializes compactly. Non-ASCII text is written as-is (the caller encodes the string as UTF-8). */
    public static String write(Object value) {
        StringBuilder sb = new StringBuilder();
        write(value, sb);
        return sb.toString();
    }

    public static byte[] writeUtf8(Object value) {
        return write(value).getBytes(StandardCharsets.UTF_8);
    }

    @SuppressWarnings("unchecked")
    public static void write(Object v, StringBuilder sb) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof String) {
            quote((String) v, sb);
        } else if (v instanceof Boolean) {
            sb.append(((Boolean) v) ? "true" : "false");
        } else if (v instanceof Long || v instanceof Integer || v instanceof Short || v instanceof Byte
                || v instanceof BigInteger) {
            sb.append(v.toString());
        } else if (v instanceof Double || v instanceof Float) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) throw new IllegalArgumentException("JSON cannot hold " + d);
            if (d == Math.rint(d) && Math.abs(d) < 1e15) {
                sb.append((long) d).append(".0"); // keep it a JSON float, without exponent noise
            } else {
                sb.append(Double.toString(d));
            }
        } else if (v instanceof BigDecimal) {
            sb.append(((BigDecimal) v).toString());
        } else if (v instanceof Map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                if (!(e.getKey() instanceof String)) throw new IllegalArgumentException("JSON object key must be a String");
                if (!first) sb.append(',');
                first = false;
                quote((String) e.getKey(), sb);
                sb.append(':');
                write(e.getValue(), sb);
            }
            sb.append('}');
        } else if (v instanceof Collection) {
            sb.append('[');
            boolean first = true;
            for (Object item : (Collection<Object>) v) {
                if (!first) sb.append(',');
                first = false;
                write(item, sb);
            }
            sb.append(']');
        } else {
            throw new IllegalArgumentException("not a JSON value: " + v.getClass().getName());
        }
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    static void quote(String s, StringBuilder sb) {
        sb.append('"');
        int n = s.length();
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    boolean pairedSurrogate = Character.isHighSurrogate(c) && i + 1 < n
                            && Character.isLowSurrogate(s.charAt(i + 1));
                    if (pairedSurrogate) {
                        sb.append(c).append(s.charAt(++i));
                    } else if (c < 0x20 || Character.isSurrogate(c)) {
                        // Controls must be escaped; a lone surrogate cannot be encoded as UTF-8, so escape it
                        // rather than let the encoder turn it into '?'.
                        sb.append("\\u").append(HEX[c >> 12 & 0xf]).append(HEX[c >> 8 & 0xf])
                                .append(HEX[c >> 4 & 0xf]).append(HEX[c & 0xf]);
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }

    // ------------------------------------------------------------------------------------------ building

    /** Builds an ordered object from alternating keys and values: {@code obj("a", 1, "b", "x")}. */
    public static Map<String, Object> obj(Object... keysAndValues) {
        if (keysAndValues.length % 2 != 0) throw new IllegalArgumentException("odd number of arguments");
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) m.put((String) keysAndValues[i], keysAndValues[i + 1]);
        return m;
    }

    public static List<Object> arr(Object... items) {
        List<Object> out = new ArrayList<>(items.length);
        for (Object o : items) out.add(o);
        return out;
    }
}
