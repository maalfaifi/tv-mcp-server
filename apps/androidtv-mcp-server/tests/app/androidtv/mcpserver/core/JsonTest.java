package app.androidtv.mcpserver.core;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

public class JsonTest {
    private static Object parse(String s) throws Json.JsonException {
        return Json.parse(s);
    }

    private static void rejects(String s) {
        T.throwsA(Json.JsonException.class, () -> Json.parse(s));
    }

    public void testScalars() throws Exception {
        T.eq(Boolean.TRUE, parse("true"));
        T.eq(Boolean.FALSE, parse(" false "));
        T.eq(null, parse("null"));
        T.eq(0L, parse("0"));
        T.eq(-42L, parse("-42"));
        T.eq(Long.MAX_VALUE, parse("9223372036854775807"));
        T.eq(new BigInteger("9223372036854775808"), parse("9223372036854775808"));
        T.eq(1.5, parse("1.5"));
        T.eq(-2.5e-3, parse("-2.5E-3"));
        T.eq(100.0, parse("1e2"));
        T.eq("", parse("\"\""));
    }

    public void testNestedKeepsOrder() throws Exception {
        @SuppressWarnings("unchecked")
        Map<String, Object> m = (Map<String, Object>) parse("{\"z\":1,\"a\":[true,null,{\"b\":\"c\"}],\"m\":{}}");
        T.eq("[z, a, m]", m.keySet().toString());
        List<?> a = (List<?>) m.get("a");
        T.eq(3, a.size());
        T.eq(null, a.get(1));
        T.eq("c", ((Map<?, ?>) a.get(2)).get("b"));
        T.eq("{\"z\":1,\"a\":[true,null,{\"b\":\"c\"}],\"m\":{}}", Json.write(m));
    }

    public void testEscapes() throws Exception {
        T.eq("a\"b\\c/d\b\f\n\r\t", parse("\"a\\\"b\\\\c\\/d\\b\\f\\n\\r\\t\""));
        T.eq("\u00e9", parse("\"\\u00E9\""));
        T.eq("\uD83D\uDE00", parse("\"\\ud83d\\ude00\""));
        T.eq("\"\\u0001\\u001f \\\\ \\\" \\n\"", Json.write("\u0001\u001f \\ \" \n"));
    }

    public void testArabicRoundTrip() throws Exception {
        String arabic = "ابحث عن أغاني هادئة ٣٫٩٩ ر.س";
        String json = Json.write(Json.obj("text", arabic, "emoji", "\uD83D\uDCFA"));
        // Non-ASCII is written raw, not \\u-escaped.
        T.contains(json, arabic);
        byte[] utf8 = json.getBytes(StandardCharsets.UTF_8);
        Map<?, ?> back = (Map<?, ?>) Json.parse(utf8);
        T.eq(arabic, back.get("text"));
        T.eq("\uD83D\uDCFA", back.get("emoji"));
        // Escaped Arabic parses to the same string.
        T.eq("ابحث", parse("\"\\u0627\\u0628\\u062d\\u062b\""));
    }

    public void testNumbersRoundTrip() throws Exception {
        T.eq("[1,-7,2.5,1.0,1.0E20,12345678901234567890]",
                Json.write(parse("[1,-7,2.5,1.0,1e20,12345678901234567890]")));
        T.eq("[1,2,3.0]", Json.write(Json.arr(1, 2L, 3.0f)));
        T.throwsA(IllegalArgumentException.class, () -> Json.write(Double.NaN));
    }

    public void testRejectsMalformed() {
        rejects("");
        rejects("   ");
        rejects("{");
        rejects("[1,]");
        rejects("{\"a\":1,}");
        rejects("{a:1}");
        rejects("{'a':1}");
        rejects("01");
        rejects("-");
        rejects("1.");
        rejects(".5");
        rejects("1e");
        rejects("+1");
        rejects("NaN");
        rejects("tru");
        rejects("nul");
        rejects("\"abc");
        rejects("\"a\nb\"");          // raw control character
        rejects("\"\\x\"");           // bad escape
        rejects("\"\\u12\"");         // short \\u
        rejects("\"\\u12g4\"");       // bad hex
        rejects("\"\\ud83d\"");       // lone high surrogate escape
        rejects("\"\\ude00\"");       // lone low surrogate escape
        rejects("{\"a\":1,\"a\":2}"); // duplicate key
        rejects("1 2");               // trailing data
        rejects("[1] x");
        rejects("// c\n1");
        rejects("1e400");
    }

    public void testRejectsBadUtf8AndBom() {
        T.throwsA(Json.JsonException.class, () -> Json.parse(new byte[] {'"', (byte) 0xC3, '"'}));
        T.throwsA(Json.JsonException.class, () -> Json.parse(new byte[] {'"', (byte) 0xED, (byte) 0xA0, (byte) 0x80, '"'}));
        T.throwsA(Json.JsonException.class, () -> Json.parse(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, '1'}));
    }

    public void testDepthLimit() throws Exception {
        StringBuilder ok = new StringBuilder();
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < Json.MAX_DEPTH; i++) ok.append('[');
        for (int i = 0; i < Json.MAX_DEPTH; i++) ok.append(']');
        Json.parse(ok.toString());
        for (int i = 0; i <= Json.MAX_DEPTH; i++) deep.append('[');
        for (int i = 0; i <= Json.MAX_DEPTH; i++) deep.append(']');
        T.throwsA(Json.JsonException.class, () -> Json.parse(deep.toString()));
    }

    public void testWriterEscapesLoneSurrogate() {
        T.eq("\"\\ud800x\"", Json.write("\uD800x"));
    }

    public void testWriterRejectsNonJson() {
        T.throwsA(IllegalArgumentException.class, () -> Json.write(new Object()));
    }
}
