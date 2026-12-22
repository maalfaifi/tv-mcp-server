package app.androidtv.mcpserver.core.legacy.adb;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;

/**
 * ADB's RSA key formats. The public key travels as Android's mincrypt {@code RSAPublicKey} struct (what
 * {@code ~/.android/adbkey.pub} holds, base64): int32 len (modulus words), uint32 n0inv (-1/n[0] mod 2^32),
 * uint32 n[len] and uint32 rr[len] (R^2 mod n, R = 2^(32*len)), both least significant word first, and int32
 * exponent, all little-endian. adbd checks the AUTH signature with {@code RSA_verify(NID_sha1, token, 20)}, so
 * the 20-byte token is signed as if it were a SHA-1 digest: PKCS#1 v1.5 over the SHA-1 DigestInfo prefix plus
 * the token.
 */
public final class AdbKeys {
    public static final int KEY_BITS = 2048;
    public static final int WORDS = KEY_BITS / 32;
    /** Size of the encoded RSAPublicKey struct for a 2048-bit key: 4 + 4 + 256 + 256 + 4. */
    public static final int ENCODED_SIZE = 4 + 4 + 4 * WORDS + 4 * WORDS + 4;
    /** DER DigestInfo prefix for SHA-1 (RFC 8017 section 9.2, note 1). */
    static final byte[] SHA1_DIGEST_INFO = {
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};
    public static final int TOKEN_SIZE = 20;

    private AdbKeys() {}

    public static KeyPair generate(SecureRandom random) throws GeneralSecurityException {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(KEY_BITS, random);
        return g.generateKeyPair();
    }

    /** The mincrypt RSAPublicKey struct. */
    public static byte[] encodePublicKey(RSAPublicKey key) {
        BigInteger n = key.getModulus();
        if (n.bitLength() != KEY_BITS) throw new IllegalArgumentException("ADB keys are " + KEY_BITS + "-bit RSA");
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n0inv = r32.subtract(n.mod(r32).modInverse(r32));
        BigInteger rr = BigInteger.ONE.shiftLeft(KEY_BITS * 2).mod(n);
        ByteBuffer b = ByteBuffer.allocate(ENCODED_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(WORDS);
        b.putInt(n0inv.intValue());
        putWords(b, n);
        putWords(b, rr);
        b.putInt(key.getPublicExponent().intValue());
        return b.array();
    }

    private static void putWords(ByteBuffer b, BigInteger v) {
        BigInteger mask = BigInteger.ONE.shiftLeft(32).subtract(BigInteger.ONE);
        for (int i = 0; i < WORDS; i++) b.putInt(v.shiftRight(32 * i).and(mask).intValue());
    }

    /** The adbkey.pub line: base64 of the struct, a space and the key's name (e.g. "tvmcp@MiTV-MOOQ0"). */
    public static String publicKeyLine(RSAPublicKey key, String name) {
        return Base64.getEncoder().encodeToString(encodePublicKey(key)) + " " + name;
    }

    /** AUTH RSAPUBLICKEY payload: the adbkey.pub line, NUL-terminated. */
    public static byte[] publicKeyPayload(RSAPublicKey key, String name) {
        return AdbMessage.cstring(publicKeyLine(key, name));
    }

    /** AUTH SIGNATURE payload: PKCS#1 v1.5 (block type 1) over SHA-1 DigestInfo || token. */
    public static byte[] sign(PrivateKey key, byte[] token) throws GeneralSecurityException {
        if (token.length != TOKEN_SIZE) throw new GeneralSecurityException("ADB auth token must be 20 bytes");
        byte[] digestInfo = new byte[SHA1_DIGEST_INFO.length + token.length];
        System.arraycopy(SHA1_DIGEST_INFO, 0, digestInfo, 0, SHA1_DIGEST_INFO.length);
        System.arraycopy(token, 0, digestInfo, SHA1_DIGEST_INFO.length, token.length);
        Signature s = Signature.getInstance("NONEwithRSA");
        s.initSign(key);
        s.update(digestInfo);
        return s.sign();
    }

    /** Name of the key as the prompt and adb_keys see it. */
    public static String keyName(String host) {
        return "tvmcp@" + host.replaceAll("[^A-Za-z0-9._-]", "_");
    }
}
