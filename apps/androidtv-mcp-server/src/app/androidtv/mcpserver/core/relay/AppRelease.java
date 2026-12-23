package app.androidtv.mcpserver.core.relay;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Pattern;

/** The app the relay offers for download (protocol/relay.md section 4). */
public final class AppRelease {
    private static final int TIMEOUT_MS = 10_000;
    private static final Pattern VERSION = Pattern.compile("\\d{1,6}\\.\\d{1,6}\\.\\d{1,6}");

    private AppRelease() {}

    /** Where to download it: the Downloader app downloads only what ends in .apk. {@code base}: the relay URL as {@link RelayStore#checkUrl} returns it. */
    public static String url(String base) {
        return base + "/askremote.apk";
    }

    /** Its version, or null when the relay names none. Downloads nothing, and sends nothing about this TV. */
    public static String version(String base) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url(base)).openConnection();
        try {
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setRequestMethod("HEAD");
            c.setRequestProperty("User-Agent", "AskRemote"); // Android's own names the TV's model
            String v = c.getResponseCode() == 200 ? c.getHeaderField("X-App-Version") : null;
            return v != null && VERSION.matcher(v).matches() ? v : null;
        } finally {
            c.disconnect();
        }
    }

    /** Whether version comes after installed; false when either is not MAJOR.MINOR.PATCH. */
    public static boolean newer(String version, String installed) {
        if (version == null || installed == null) return false;
        if (!VERSION.matcher(version).matches() || !VERSION.matcher(installed).matches()) return false;
        String[] a = version.split("\\.");
        String[] b = installed.split("\\.");
        for (int i = 0; i < a.length; i++) {
            int d = Integer.compare(Integer.parseInt(a[i]), Integer.parseInt(b[i]));
            if (d != 0) return d > 0;
        }
        return false;
    }
}
