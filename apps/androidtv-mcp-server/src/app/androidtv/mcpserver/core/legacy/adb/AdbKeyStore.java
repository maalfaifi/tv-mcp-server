package app.androidtv.mcpserver.core.legacy.adb;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;

/**
 * The server's ADB key pair, generated once and kept in the app's private files directory (PKCS#8 and X.509
 * DER), so the TV's "Allow USB debugging?" prompt appears only once. The key material is never logged or
 * returned to a client.
 */
public final class AdbKeyStore {
    public static final String DIR = "adb";
    static final String PRIVATE = "adbkey.pk8";
    static final String PUBLIC = "adbkey.x509";

    private final File dir;
    private KeyPair cached;

    public AdbKeyStore(File filesDir) {
        this.dir = new File(filesDir, DIR);
    }

    /** The stored key, or a new one stored first. A corrupt or mismatched pair is replaced. */
    public synchronized KeyPair load() throws IOException, GeneralSecurityException {
        if (cached != null) return cached;
        KeyPair kp = read();
        if (kp == null) {
            kp = AdbKeys.generate(new SecureRandom());
            write(kp);
        }
        cached = kp;
        return kp;
    }

    /** True if a key pair has been stored. */
    public boolean exists() {
        return new File(dir, PRIVATE).isFile() && new File(dir, PUBLIC).isFile();
    }

    private KeyPair read() {
        try {
            File priv = new File(dir, PRIVATE);
            File pub = new File(dir, PUBLIC);
            if (!priv.isFile() || !pub.isFile()) return null;
            KeyFactory f = KeyFactory.getInstance("RSA");
            PrivateKey p = f.generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(priv.toPath())));
            PublicKey q = f.generatePublic(new X509EncodedKeySpec(Files.readAllBytes(pub.toPath())));
            if (!(q instanceof RSAPublicKey) || ((RSAPublicKey) q).getModulus().bitLength() != AdbKeys.KEY_BITS) return null;
            if (p instanceof java.security.interfaces.RSAPrivateKey
                    && !((java.security.interfaces.RSAPrivateKey) p).getModulus().equals(((RSAPublicKey) q).getModulus())) {
                return null;
            }
            return new KeyPair(q, p);
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            return null;
        }
    }

    private void write(KeyPair kp) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create the key directory");
        dir.setReadable(false, false);
        dir.setReadable(true, true);
        dir.setExecutable(false, false);
        dir.setExecutable(true, true);
        // Public half last: exists() and read() need both, so a crash in between regenerates.
        writeAtomically(new File(dir, PRIVATE), kp.getPrivate().getEncoded());
        writeAtomically(new File(dir, PUBLIC), kp.getPublic().getEncoded());
    }

    private static void writeAtomically(File f, byte[] data) throws IOException {
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(data);
            o.getFD().sync();
        }
        tmp.setReadable(false, false);
        tmp.setReadable(true, true);
        if (!tmp.renameTo(f)) throw new IOException("cannot store the key");
    }
}
