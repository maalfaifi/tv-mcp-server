package app.androidtv.mcpserver.core.relay;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import app.androidtv.mcpserver.core.Json;

/**
 * The relay settings in the app's private {@code files/relay/}: the paired TV's credentials (the device secret
 * wrapped by a {@link Cipher}, the Android Keystore on the TV), the "remote control enabled" flag and the relay URL
 * override. Nothing here is ever logged.
 */
public final class RelayStore {
    public static final String DIR = "relay";
    static final String CREDENTIALS = "credentials";
    static final String ENABLED = "enabled";
    static final String URL = "url";
    private static final Pattern TV_ID = Pattern.compile("tv_[A-Za-z0-9]{26}");
    private static final Pattern SECRET = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final int MAX_LABEL = 120;

    /** Wraps the device secret at rest. */
    public interface Cipher {
        byte[] wrap(byte[] plain) throws GeneralSecurityException;

        byte[] unwrap(byte[] wrapped) throws GeneralSecurityException;

        /** No wrapping (JVM tests). */
        Cipher NONE = new Cipher() {
            @Override
            public byte[] wrap(byte[] plain) {
                return plain.clone();
            }

            @Override
            public byte[] unwrap(byte[] wrapped) {
                return wrapped.clone();
            }
        };
    }

    /** What a successful pairing returns (protocol/relay.md section 1, {@code /tv/token} 200). */
    public static final class Credentials {
        public final String tvId;
        public final String deviceSecret;
        public final String name;
        public final String accountLabel;

        private Credentials(String tvId, String deviceSecret, String name, String accountLabel) {
            this.tvId = tvId;
            this.deviceSecret = deviceSecret;
            this.name = name;
            this.accountLabel = accountLabel;
        }

        /** From the relay's JSON (or the stored file's), or null if any field is missing or malformed. */
        static Credentials from(Map<String, Object> m, String secret) {
            Object id = m.get("tv_id");
            Object name = m.get("name");
            Object label = m.get("account_label");
            if (!(id instanceof String) || !TV_ID.matcher((String) id).matches()) return null;
            if (secret == null || !SECRET.matcher(secret).matches()) return null;
            if (!(name instanceof String) || !(label instanceof String)) return null;
            return new Credentials((String) id, secret, clip((String) name), clip((String) label));
        }

        /** The same TV under another name. */
        Credentials named(String newName) {
            return new Credentials(tvId, deviceSecret, clip(newName), accountLabel);
        }

        /** The {@code Authorization: Bearer} value. */
        public String bearer() {
            return tvId + "." + deviceSecret;
        }

        private static String clip(String s) {
            return s.length() <= MAX_LABEL ? s : s.substring(0, MAX_LABEL);
        }
    }

    private final File dir;
    private final Cipher cipher;

    public RelayStore(File filesDir, Cipher cipher) {
        this.dir = new File(filesDir, DIR);
        this.cipher = cipher;
    }

    /**
     * The relay base URL without a trailing slash, or null if not acceptable: https only (http only to
     * localhost, for tests), a host, no user info, query or fragment.
     */
    public static String checkUrl(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        URI u;
        try {
            u = new URI(raw.trim());
        } catch (URISyntaxException e) {
            return null;
        }
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
        String host = u.getHost();
        if (host == null || u.getRawUserInfo() != null || u.getRawQuery() != null || u.getRawFragment() != null) return null;
        boolean local = host.equals("127.0.0.1") || host.equalsIgnoreCase("localhost");
        if (!scheme.equals("https") && !(scheme.equals("http") && local)) return null;
        String s = u.toString();
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /** The override in {@code files/relay/url} if valid, else {@code buildDefault} if valid, else null. */
    public synchronized String url(String buildDefault) throws IOException {
        String override = checkUrl(read(URL));
        return override != null ? override : checkUrl(buildDefault);
    }

    /** Sets (or with null, removes) the URL override. Throws IllegalArgumentException for an unacceptable URL. */
    public synchronized void setUrlOverride(String url) throws IOException {
        if (url == null) {
            delete(URL);
            return;
        }
        String checked = checkUrl(url);
        if (checked == null) throw new IllegalArgumentException("not an https relay URL");
        write(URL, checked);
    }

    public synchronized boolean enabled() throws IOException {
        return "1".equals(read(ENABLED));
    }

    public synchronized void setEnabled(boolean on) throws IOException {
        if (on) write(ENABLED, "1");
        else delete(ENABLED);
    }

    /** The stored credentials, or null if none or unreadable (e.g. the Keystore key is gone). */
    @SuppressWarnings("unchecked")
    public synchronized Credentials credentials() throws IOException {
        String text = read(CREDENTIALS);
        if (text == null) return null;
        try {
            Object o = Json.parse(text);
            if (!(o instanceof Map)) return null;
            Map<String, Object> m = (Map<String, Object>) o;
            Object wrapped = m.get("secret");
            if (!(wrapped instanceof String)) return null;
            byte[] secret = cipher.unwrap(Base64.getDecoder().decode((String) wrapped));
            return Credentials.from(m, new String(secret, StandardCharsets.UTF_8));
        } catch (Json.JsonException | GeneralSecurityException | IllegalArgumentException e) {
            return null;
        }
    }

    public synchronized void saveCredentials(Credentials c) throws IOException {
        String wrapped;
        try {
            wrapped = Base64.getEncoder().encodeToString(cipher.wrap(c.deviceSecret.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IOException("cannot wrap the device secret", e);
        }
        write(CREDENTIALS, Json.write(Json.obj("tv_id", c.tvId, "name", c.name, "account_label", c.accountLabel,
                "secret", wrapped)));
    }

    public synchronized void deleteCredentials() throws IOException {
        delete(CREDENTIALS);
    }

    private String read(String name) throws IOException {
        File f = new File(dir, name);
        if (!f.isFile()) return null;
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
    }

    private void write(String name, String value) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + DIR);
        dir.setReadable(false, false);
        dir.setReadable(true, true);
        dir.setExecutable(false, false);
        dir.setExecutable(true, true);
        File tmp = new File(dir, name + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(value.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        if (!tmp.renameTo(new File(dir, name))) throw new IOException("cannot write " + name);
    }

    private void delete(String name) throws IOException {
        File f = new File(dir, name);
        if (f.exists() && !f.delete()) throw new IOException("cannot delete " + name);
    }
}
