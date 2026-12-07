package app.androidtv.mcpserver.core.relay;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;

import app.androidtv.mcpserver.core.Json;

/** JSON POSTs to the relay's {@code /tv/*} endpoints (protocol/relay.md section 1); tests fake it. */
public interface RelayHttp {
    Response post(String path, Map<String, Object> body, String bearer) throws IOException;

    /** Status and the parsed JSON object body (null when empty or not an object). */
    final class Response {
        public final int status;
        public final Map<String, Object> json;

        public Response(int status, Map<String, Object> json) {
            this.status = status;
            this.json = json;
        }

        /** The {@code error} code of an error body, or null. */
        public String error() {
            Object e = json == null ? null : json.get("error");
            return e instanceof String ? (String) e : null;
        }
    }

    /** Over {@link HttpURLConnection}. */
    final class Client implements RelayHttp {
        static final int TIMEOUT_MS = 15_000;
        private static final int MAX_BODY = 64 * 1024;

        private final String base;

        /** {@code base}: the relay URL as {@link RelayStore#checkUrl} returns it. */
        public Client(String base) {
            this.base = base;
        }

        @Override
        @SuppressWarnings("unchecked")
        public Response post(String path, Map<String, Object> body, String bearer) throws IOException {
            HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
            try {
                c.setConnectTimeout(TIMEOUT_MS);
                c.setReadTimeout(TIMEOUT_MS);
                c.setInstanceFollowRedirects(false);
                c.setUseCaches(false);
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("Accept", "application/json");
                if (bearer != null) c.setRequestProperty("Authorization", "Bearer " + bearer);
                byte[] b = Json.writeUtf8(body);
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(b.length);
                try (OutputStream o = c.getOutputStream()) {
                    o.write(b);
                }
                int status = c.getResponseCode();
                Object parsed = null;
                try (InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream()) {
                    byte[] text = in == null ? new byte[0] : readCapped(in);
                    if (text.length > 0) parsed = Json.parse(text);
                } catch (Json.JsonException e) {
                    parsed = null;
                }
                return new Response(status, parsed instanceof Map ? (Map<String, Object>) parsed : null);
            } finally {
                c.disconnect();
            }
        }

        private static byte[] readCapped(InputStream in) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (out.size() + n > MAX_BODY) throw new IOException("relay response too large");
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }
}
