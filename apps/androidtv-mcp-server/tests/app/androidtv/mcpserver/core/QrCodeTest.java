package app.androidtv.mcpserver.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

import app.androidtv.mcpserver.core.relay.QrCode;

/**
 * Vectors from another encoder: macOS Core Image's CIQRCodeGenerator (level M, byte mode), which chose mask 0 for
 * "hello" and the same masks as ours for the longer inputs. Our output also decodes with Core Image's detector.
 */
public class QrCodeTest {
    private static final String[] HELLO_MASK_0 = {
            "111111100110001111111",
            "100000101100001000001",
            "101110100101101011101",
            "101110100011001011101",
            "101110101100101011101",
            "100000100000101000001",
            "111111101010101111111",
            "000000000011100000000",
            "101010100101000010010",
            "001011000010001000011",
            "010100101110100011111",
            "110010000000001000010",
            "011010110010101010000",
            "000000001111010100111",
            "111111100011011100111",
            "100000100011110110000",
            "101110101011011100011",
            "101110100100001100110",
            "101110101110100010101",
            "100000100100001010010",
            "111111101110101100011",
    };

    private static String[] rows(QrCode q) {
        String[] r = new String[q.size];
        for (int y = 0; y < q.size; y++) {
            StringBuilder sb = new StringBuilder();
            for (int x = 0; x < q.size; x++) sb.append(q.get(x, y) ? '1' : '0');
            r[y] = sb.toString();
        }
        return r;
    }

    private static String sha256(String[] rows) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(String.join("\n", rows).getBytes(StandardCharsets.US_ASCII));
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b & 0xFF));
        return sb.toString();
    }

    private static byte[] repeat(String prefix, char c, int n) {
        char[] tail = new char[n];
        Arrays.fill(tail, c);
        return (prefix + new String(tail)).getBytes(StandardCharsets.US_ASCII);
    }

    public void testVersion1MatchesCoreImage() {
        QrCode q = QrCode.encode("hello".getBytes(StandardCharsets.US_ASCII), 0);
        T.eq(1, q.version);
        T.eq(21, q.size);
        T.eq(String.join("\n", HELLO_MASK_0), String.join("\n", rows(q)));
    }

    /** Version 7: version information blocks, 6 alignment patterns, 4 blocks; the mask Core Image chose too. */
    public void testVersion7MatchesCoreImage() throws Exception {
        QrCode q = QrCode.encode(repeat("https://example.org/", 'b', 90));
        T.eq(7, q.version);
        T.eq(2, q.mask);
        T.eq("e9537df736f2ac5269c3e43a5bdc09e17b6ecbde2280324e9139059e5eb8aa26", sha256(rows(q)));
    }

    /** Version 10, the largest: 16-bit length, 5 blocks of two lengths. */
    public void testVersion10MatchesCoreImage() throws Exception {
        QrCode q = QrCode.encode(repeat("", 'z', 213));
        T.eq(10, q.version);
        T.eq(1, q.mask);
        T.eq("f6862dc828d614e511c1aea5f5a112d3daed5599ae635fd3e675eb5a0f04fc3a", sha256(rows(q)));
    }

    public void testSmallestVersionThatFits() {
        T.eq(1, QrCode.encode(repeat("", 'a', 14)).version);
        T.eq(2, QrCode.encode(repeat("", 'a', 15)).version);
        T.eq(4, QrCode.encode("https://tvmcp-relay.someone.workers.dev/pair?code=BCDFGHJK".getBytes(StandardCharsets.US_ASCII)).version);
        T.throwsA(IllegalArgumentException.class, () -> QrCode.encode(repeat("", 'z', 214)));
    }
}
