package app.androidtv.mcpserver.core;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The pairing token and the install id, each created once and kept in the app's private files directory
 * (protocol/README.md sections 4 and 5). Methods are synchronized so the Activity and the Service, which run
 * in one process, never create two different tokens.
 */
public final class Secrets {
    public static final String TOKEN_FILE = "auth_token";
    public static final String DEVICE_ID_FILE = "device_id";
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final Pattern UUID_TEXT = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private Secrets() {}

    /** 32 random bytes, base64url without padding (43 chars). */
    public static String newToken(SecureRandom random) {
        byte[] b = new byte[32];
        random.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    /** The stored token, or a new one stored first. A corrupt file is replaced. */
    public static synchronized String token(File dir) throws IOException {
        String t = read(new File(dir, TOKEN_FILE));
        if (t != null && TOKEN.matcher(t).matches()) return t;
        t = newToken(new SecureRandom());
        writeAtomically(new File(dir, TOKEN_FILE), t);
        return t;
    }

    /** Replaces the token, which invalidates every registered client. */
    public static synchronized String regenerateToken(File dir) throws IOException {
        String t = newToken(new SecureRandom());
        writeAtomically(new File(dir, TOKEN_FILE), t);
        return t;
    }

    /** A random UUID created at first start, stable across IP changes. */
    public static synchronized String deviceId(File dir) throws IOException {
        String id = read(new File(dir, DEVICE_ID_FILE));
        if (id != null && UUID_TEXT.matcher(id).matches()) return id;
        id = UUID.randomUUID().toString();
        writeAtomically(new File(dir, DEVICE_ID_FILE), id);
        return id;
    }

    private static String read(File f) throws IOException {
        if (!f.isFile()) return null;
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
    }

    private static void writeAtomically(File f, String value) throws IOException {
        File dir = f.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        File tmp = new File(dir, f.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(value.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        if (!tmp.renameTo(f)) throw new IOException("cannot rename " + tmp + " to " + f);
    }
}
