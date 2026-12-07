package app.androidtv.mcpserver.core.relay;

import java.util.Arrays;

/**
 * A QR code (ISO/IEC 18004) for the pairing URL: byte mode, error correction level M, the smallest of versions 1
 * to {@link #MAX_VERSION} that fits (up to 213 bytes), the mask with the lowest penalty score. Draw it with a
 * quiet zone of 4 light modules.
 */
public final class QrCode {
    public static final int MAX_VERSION = 10;
    /** Level M, versions 1-10 (index 0 unused). */
    private static final int[] EC_PER_BLOCK = {0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26};
    private static final int[] BLOCKS = {0, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5};
    /** The format information's error-correction bits for level M. */
    private static final int LEVEL_M = 0;

    public final int version;
    public final int size;
    public final int mask;
    private final boolean[][] dark;
    private final boolean[][] function;

    private QrCode(int version, byte[] codewords, int forcedMask) {
        this.version = version;
        this.size = version * 4 + 17;
        this.dark = new boolean[size][size];
        this.function = new boolean[size][size];
        drawFunctionPatterns();
        drawCodewords(codewords);
        int best = forcedMask;
        int bestPenalty = Integer.MAX_VALUE;
        for (int m = 0; m < 8 && forcedMask < 0; m++) {
            applyMask(m);
            drawFormat(m);
            int p = penalty();
            if (p < bestPenalty) {
                best = m;
                bestPenalty = p;
            }
            applyMask(m); // XOR undoes it
        }
        this.mask = best;
        applyMask(best);
        drawFormat(best);
    }

    /** Encodes bytes; IllegalArgumentException if they do not fit version {@link #MAX_VERSION}. */
    public static QrCode encode(byte[] data) {
        return encode(data, -1);
    }

    /** {@code mask} 0-7 forces that mask (to compare with other encoders); -1 picks the one with the lowest penalty. */
    public static QrCode encode(byte[] data, int mask) {
        for (int v = 1; v <= MAX_VERSION; v++) {
            int capacity = dataCodewords(v) * 8;
            int countBits = v < 10 ? 8 : 16;
            if (4 + countBits + 8L * data.length > capacity) continue;
            Bits bits = new Bits(capacity);
            bits.append(0b0100, 4);
            bits.append(data.length, countBits);
            for (byte b : data) bits.append(b & 0xFF, 8);
            bits.append(0, Math.min(4, capacity - bits.length));
            bits.append(0, (8 - bits.length % 8) % 8);
            for (int pad = 0xEC; bits.length < capacity; pad ^= 0xEC ^ 0x11) bits.append(pad, 8);
            return new QrCode(v, interleave(bits.bytes, v), mask);
        }
        throw new IllegalArgumentException("too long for a version " + MAX_VERSION + " QR code: " + data.length + " bytes");
    }

    /** Module at column x, row y; true = dark. */
    public boolean get(int x, int y) {
        return dark[y][x];
    }

    // ----------------------------------------------------------------------------------- capacity, ECC

    static int rawCodewords(int v) {
        int modules = (16 * v + 128) * v + 64;
        if (v >= 2) {
            int align = v / 7 + 2;
            modules -= (25 * align - 10) * align - 55;
            if (v >= 7) modules -= 36;
        }
        return modules / 8;
    }

    static int dataCodewords(int v) {
        return rawCodewords(v) - EC_PER_BLOCK[v] * BLOCKS[v];
    }

    /** Splits the data into blocks, adds each block's Reed-Solomon codewords and interleaves them. */
    static byte[] interleave(byte[] data, int v) {
        int blocks = BLOCKS[v];
        int ecLen = EC_PER_BLOCK[v];
        int raw = rawCodewords(v);
        int shortBlocks = blocks - raw % blocks;
        int shortLen = raw / blocks;
        byte[] divisor = rsDivisor(ecLen);
        byte[][] b = new byte[blocks][];
        for (int i = 0, k = 0; i < blocks; i++) {
            int dataLen = shortLen - ecLen + (i < shortBlocks ? 0 : 1);
            byte[] d = Arrays.copyOfRange(data, k, k + dataLen);
            k += dataLen;
            b[i] = Arrays.copyOf(d, shortLen + 1);
            System.arraycopy(rsRemainder(d, divisor), 0, b[i], shortLen + 1 - ecLen, ecLen);
        }
        byte[] out = new byte[raw];
        for (int i = 0, k = 0; i <= shortLen; i++) {
            for (int j = 0; j < blocks; j++) {
                // Short blocks have no codeword at the padding position.
                if (i != shortLen - ecLen || j >= shortBlocks) out[k++] = b[j][i];
            }
        }
        return out;
    }

    static byte[] rsDivisor(int degree) {
        byte[] r = new byte[degree];
        r[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                r[j] = (byte) gfMul(r[j] & 0xFF, root);
                if (j + 1 < degree) r[j] ^= r[j + 1];
            }
            root = gfMul(root, 2);
        }
        return r;
    }

    static byte[] rsRemainder(byte[] data, byte[] divisor) {
        byte[] r = new byte[divisor.length];
        for (byte b : data) {
            int factor = (b ^ r[0]) & 0xFF;
            System.arraycopy(r, 1, r, 0, r.length - 1);
            r[r.length - 1] = 0;
            for (int i = 0; i < r.length; i++) r[i] ^= gfMul(divisor[i] & 0xFF, factor);
        }
        return r;
    }

    /** Multiplication in GF(2^8) modulo x^8 + x^4 + x^3 + x^2 + 1. */
    private static int gfMul(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z;
    }

    /** 15 format bits for level M and the mask, BCH-protected and masked with 0x5412. */
    static int formatBits(int mask) {
        int data = LEVEL_M << 3 | mask;
        int rem = data;
        for (int i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        return (data << 10 | rem) ^ 0x5412;
    }

    /** 18 version bits (versions 7 and up), BCH-protected. */
    static int versionBits(int v) {
        int rem = v;
        for (int i = 0; i < 12; i++) rem = (rem << 1) ^ ((rem >>> 11) * 0x1F25);
        return v << 12 | rem;
    }

    // ------------------------------------------------------------------------------------------ drawing

    private void drawFunctionPatterns() {
        for (int i = 0; i < size; i++) {
            set(6, i, i % 2 == 0);
            set(i, 6, i % 2 == 0);
        }
        drawFinder(3, 3);
        drawFinder(size - 4, 3);
        drawFinder(3, size - 4);
        int[] align = alignmentPositions();
        int n = align.length;
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                boolean corner = (i == 0 && j == 0) || (i == 0 && j == n - 1) || (i == n - 1 && j == 0);
                if (!corner) drawAlignment(align[i], align[j]);
            }
        }
        drawFormat(0); // reserves the area; redrawn per mask
        if (version >= 7) {
            int bits = versionBits(version);
            for (int i = 0; i < 18; i++) {
                boolean bit = (bits >>> i & 1) != 0;
                int a = size - 11 + i % 3;
                int b = i / 3;
                set(a, b, bit);
                set(b, a, bit);
            }
        }
    }

    private int[] alignmentPositions() {
        if (version == 1) return new int[0];
        int n = version / 7 + 2;
        int step = (version * 4 + n * 2 + 1) / (n * 2 - 2) * 2;
        int[] p = new int[n];
        p[0] = 6;
        for (int i = n - 1, pos = size - 7; i >= 1; i--, pos -= step) p[i] = pos;
        return p;
    }

    private void drawFinder(int cx, int cy) {
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int x = cx + dx;
                int y = cy + dy;
                int d = Math.max(Math.abs(dx), Math.abs(dy));
                if (x >= 0 && x < size && y >= 0 && y < size) set(x, y, d != 2 && d != 4);
            }
        }
    }

    private void drawAlignment(int cx, int cy) {
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) set(cx + dx, cy + dy, Math.max(Math.abs(dx), Math.abs(dy)) != 1);
        }
    }

    private void drawFormat(int mask) {
        int bits = formatBits(mask);
        for (int i = 0; i <= 5; i++) set(8, i, bit(bits, i));
        set(8, 7, bit(bits, 6));
        set(8, 8, bit(bits, 7));
        set(7, 8, bit(bits, 8));
        for (int i = 9; i < 15; i++) set(14 - i, 8, bit(bits, i));
        for (int i = 0; i < 8; i++) set(size - 1 - i, 8, bit(bits, i));
        for (int i = 8; i < 15; i++) set(8, size - 15 + i, bit(bits, i));
        set(8, size - 8, true); // the dark module
    }

    /** Places the codewords in the zigzag order, right to left in column pairs, skipping function modules. */
    private void drawCodewords(byte[] codewords) {
        int i = 0;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            boolean upward = ((right + 1) & 2) == 0;
            for (int vert = 0; vert < size; vert++) {
                int y = upward ? size - 1 - vert : vert;
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    if (!function[y][x] && i < codewords.length * 8) {
                        dark[y][x] = (codewords[i >>> 3] >>> (7 - (i & 7)) & 1) != 0;
                        i++;
                    }
                }
            }
        }
    }

    private void applyMask(int m) {
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                boolean flip;
                switch (m) {
                    case 0: flip = (x + y) % 2 == 0; break;
                    case 1: flip = y % 2 == 0; break;
                    case 2: flip = x % 3 == 0; break;
                    case 3: flip = (x + y) % 3 == 0; break;
                    case 4: flip = (x / 3 + y / 2) % 2 == 0; break;
                    case 5: flip = x * y % 2 + x * y % 3 == 0; break;
                    case 6: flip = (x * y % 2 + x * y % 3) % 2 == 0; break;
                    default: flip = ((x + y) % 2 + x * y % 3) % 2 == 0; break;
                }
                if (flip && !function[y][x]) dark[y][x] = !dark[y][x];
            }
        }
    }

    // ------------------------------------------------------------------------------------------ penalty

    /** The standard's mask penalty: runs of 5+, 2x2 blocks, finder-like patterns, dark/light balance. */
    int penalty() {
        int p = 0;
        int darkCount = 0;
        for (int a = 0; a < size; a++) {
            int rowRun = 0;
            int colRun = 0;
            for (int b = 0; b < size; b++) {
                if (dark[a][b]) darkCount++;
                rowRun = b > 0 && dark[a][b] == dark[a][b - 1] ? rowRun + 1 : 1;
                colRun = b > 0 && dark[b][a] == dark[b - 1][a] ? colRun + 1 : 1;
                if (rowRun == 5) p += 3;
                else if (rowRun > 5) p++;
                if (colRun == 5) p += 3;
                else if (colRun > 5) p++;
                if (a + 1 < size && b + 1 < size && dark[a][b] == dark[a][b + 1] && dark[a][b] == dark[a + 1][b]
                        && dark[a][b] == dark[a + 1][b + 1]) {
                    p += 3;
                }
                if (finderLike(a, b, true)) p += 40;
                if (finderLike(a, b, false)) p += 40;
            }
        }
        int total = size * size;
        return p + Math.abs(darkCount * 2 - total) * 10 / total * 10;
    }

    /** 1:1:3:1:1 dark/light starting at (row a, column b), with 4 light modules (or the edge) before or after. */
    private boolean finderLike(int a, int b, boolean horizontal) {
        if (b + 7 > size) return false;
        int[] pattern = {1, 0, 1, 1, 1, 0, 1};
        for (int i = 0; i < 7; i++) {
            if (at(a, b + i, horizontal) != (pattern[i] == 1)) return false;
        }
        return light(a, b - 4, b, horizontal) || light(a, b + 7, b + 11, horizontal);
    }

    private boolean light(int a, int from, int to, boolean horizontal) {
        for (int i = Math.max(from, 0); i < Math.min(to, size); i++) {
            if (at(a, i, horizontal)) return false;
        }
        return true;
    }

    private boolean at(int a, int b, boolean horizontal) {
        return horizontal ? dark[a][b] : dark[b][a];
    }

    private void set(int x, int y, boolean isDark) {
        dark[y][x] = isDark;
        function[y][x] = true;
    }

    private static boolean bit(int x, int i) {
        return (x >>> i & 1) != 0;
    }

    /** A big-endian bit buffer of fixed capacity. */
    private static final class Bits {
        final byte[] bytes;
        int length;

        Bits(int capacityBits) {
            bytes = new byte[capacityBits / 8];
        }

        void append(int value, int count) {
            for (int i = count - 1; i >= 0; i--, length++) {
                if ((value >>> i & 1) != 0) bytes[length >>> 3] |= (byte) (0x80 >>> (length & 7));
            }
        }
    }
}
