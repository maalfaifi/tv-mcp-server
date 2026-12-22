package app.androidtv.mcpserver.core.legacy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;
import java.util.Base64;

import app.androidtv.mcpserver.core.T;
import app.androidtv.mcpserver.core.legacy.adb.AdbKeys;
import app.androidtv.mcpserver.core.legacy.adb.AdbMessage;

/** ADB message framing, checksums, the mincrypt public-key encoding and the AUTH signature. */
public class AdbWireTest {
    /** One 2048-bit key for the whole suite: generation takes a moment. */
    static final KeyPair KEY;

    static {
        try {
            KEY = AdbKeys.generate(new SecureRandom());
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static ByteBuffer le(byte[] b) {
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    public void testCommandConstantsSpellTheirNames() {
        T.eq("CNXN", AdbMessage.name(AdbMessage.CNXN));
        T.eq("AUTH", AdbMessage.name(AdbMessage.AUTH));
        T.eq("OPEN", AdbMessage.name(AdbMessage.OPEN));
        T.eq("OKAY", AdbMessage.name(AdbMessage.OKAY));
        T.eq("CLSE", AdbMessage.name(AdbMessage.CLSE));
        T.eq("WRTE", AdbMessage.name(AdbMessage.WRTE));
        T.eq("0x00000001", AdbMessage.name(1));
    }

    public void testHeaderLayoutAndChecksum() {
        byte[] payload = AdbMessage.cstring("host::");
        byte[] wire = new AdbMessage(AdbMessage.CNXN, AdbMessage.VERSION, AdbMessage.MAX_PAYLOAD, payload).encode();
        T.eq(24 + 7, wire.length);
        ByteBuffer b = le(wire);
        T.eq(AdbMessage.CNXN, b.getInt());
        T.eq(0x01000000, b.getInt());
        T.eq(1024 * 1024, b.getInt());
        T.eq(7, b.getInt());
        T.eq('h' + 'o' + 's' + 't' + ':' + ':' + 0, b.getInt());
        T.eq(0xb1a7b1bc, b.getInt()); // ~CNXN
        T.eq("host::", new String(wire, 24, 6, StandardCharsets.US_ASCII));
        T.eq(0, (int) wire[30]);
        // Bytes count as unsigned.
        T.eq(255 * 3, AdbMessage.checksum(new byte[] {-1, -1, -1}, 0, 3));
    }

    public void testRoundTrip() throws IOException {
        byte[] data = new byte[300_000];
        new SecureRandom().nextBytes(data);
        byte[] wire = new AdbMessage(AdbMessage.WRTE, 7, 9, data).encode();
        AdbMessage m = AdbMessage.read(new ByteArrayInputStream(wire), AdbMessage.MAX_PAYLOAD_LIMIT, true);
        T.eq(AdbMessage.WRTE, m.command);
        T.eq(7, m.arg0);
        T.eq(9, m.arg1);
        T.check(Arrays.equals(data, m.data), "payload survives");
        T.eq("WRTE(7, 9, 300000 bytes)", m.toString());
    }

    public void testReadRejectsCorruption() {
        byte[] wire = new AdbMessage(AdbMessage.OKAY, 1, 2, new byte[] {1, 2, 3}).encode();
        byte[] badMagic = wire.clone();
        badMagic[20] ^= 1;
        T.contains(T.throwsA(IOException.class, () -> AdbMessage.read(new ByteArrayInputStream(badMagic), 4096, true))
                .getMessage(), "magic");
        byte[] badSum = wire.clone();
        badSum[24] = 9;
        T.contains(T.throwsA(IOException.class, () -> AdbMessage.read(new ByteArrayInputStream(badSum), 4096, false))
                .getMessage(), "checksum");
        T.contains(T.throwsA(IOException.class, () -> AdbMessage.read(new ByteArrayInputStream(wire), 2, true))
                .getMessage(), "too large");
        T.throwsA(IOException.class, () -> AdbMessage.read(new ByteArrayInputStream(Arrays.copyOf(wire, 26)), 4096, true));
    }

    public void testZeroChecksumOnlyAfterSkipChecksumVersion() throws IOException {
        byte[] wire = new AdbMessage(AdbMessage.WRTE, 1, 2, new byte[] {5}).encode();
        le(wire).putInt(16, 0); // peers at version 0x01000001 leave data_check at 0
        T.eq(1, AdbMessage.read(new ByteArrayInputStream(wire), 4096, false).data.length);
        T.throwsA(IOException.class, () -> AdbMessage.read(new ByteArrayInputStream(wire), 4096, true));
    }

    public void testPublicKeyStruct() {
        RSAPublicKey pub = (RSAPublicKey) KEY.getPublic();
        byte[] enc = AdbKeys.encodePublicKey(pub);
        T.eq(524, enc.length);
        ByteBuffer b = le(enc);
        T.eq(64, b.getInt());
        long n0inv = b.getInt() & 0xffffffffL;
        BigInteger n = words(b);
        BigInteger rr = words(b);
        T.eq(65537, b.getInt());
        T.eq(pub.getModulus(), n);
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        // n0inv * n[0] == -1 (mod 2^32)
        T.eq(r32.subtract(BigInteger.ONE), BigInteger.valueOf(n0inv).multiply(n.mod(r32)).mod(r32));
        T.eq(BigInteger.ONE.shiftLeft(4096).mod(n), rr);
    }

    private static BigInteger words(ByteBuffer b) {
        BigInteger v = BigInteger.ZERO;
        for (int i = 0; i < 64; i++) v = v.or(BigInteger.valueOf(b.getInt() & 0xffffffffL).shiftLeft(32 * i));
        return v;
    }

    public void testPublicKeyLineLooksLikeAdbkeyPub() {
        RSAPublicKey pub = (RSAPublicKey) KEY.getPublic();
        String line = AdbKeys.publicKeyLine(pub, AdbKeys.keyName("MiTV MOOQ0"));
        String[] parts = line.split(" ");
        T.eq(2, parts.length);
        T.eq(700, parts[0].length()); // base64 of 524 bytes, like ~/.android/adbkey.pub
        T.check(Arrays.equals(AdbKeys.encodePublicKey(pub), Base64.getDecoder().decode(parts[0])), "base64 of the struct");
        T.eq("tvmcp@MiTV_MOOQ0", parts[1]);
        byte[] payload = AdbKeys.publicKeyPayload(pub, "tvmcp@x");
        T.eq(0, (int) payload[payload.length - 1]);
        T.eq(700 + 1 + "tvmcp@x".length() + 1, payload.length);
    }

    public void testSignatureIsPkcs1OverSha1DigestInfo() throws Exception {
        byte[] token = new byte[20];
        new SecureRandom().nextBytes(token);
        byte[] sig = AdbKeys.sign(KEY.getPrivate(), token);
        T.eq(256, sig.length);
        // What adbd's RSA_verify(NID_sha1, token, ...) recovers: 00 01 FF.. 00 DigestInfo(SHA-1) token.
        RSAPublicKey pub = (RSAPublicKey) KEY.getPublic();
        byte[] em = new BigInteger(1, sig).modPow(pub.getPublicExponent(), pub.getModulus()).toByteArray();
        // toByteArray drops the leading 00.
        T.eq(255, em.length);
        T.eq(1, (int) em[0]);
        int i = 1;
        while (em[i] == (byte) 0xff) i++;
        T.eq(255 - 1 - 35 - 1, i - 1); // padding fills all but 0x00 0x01 ... 0x00 and the 35-byte DigestInfo
        T.eq(0, (int) em[i]);
        byte[] tail = Arrays.copyOfRange(em, i + 1, em.length);
        T.eq(35, tail.length);
        T.eq("3021300906052b0e03021a05000414", hex(Arrays.copyOf(tail, 15)));
        T.check(Arrays.equals(token, Arrays.copyOfRange(tail, 15, 35)), "token is the digest");
        // And the standard verifier agrees.
        Signature v = Signature.getInstance("NONEwithRSA");
        v.initVerify(pub);
        v.update(tail);
        T.check(v.verify(sig), "verifies");
    }

    public void testSignRejectsWrongTokenSize() {
        T.throwsA(java.security.GeneralSecurityException.class, () -> AdbKeys.sign(KEY.getPrivate(), new byte[16]));
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }
}
