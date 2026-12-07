package app.androidtv.mcpserver.core;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/** A parsed HTTP/1.x request. Header names are lower-cased; values keep their order. */
public final class HttpRequest {
    public final String method;
    /** The request target as sent, e.g. "/mcp?x=1". */
    public final String target;
    /** "HTTP/1.1" or "HTTP/1.0". */
    public final String version;
    public final Map<String, List<String>> headers;
    public final byte[] body;

    public HttpRequest(String method, String target, String version, Map<String, List<String>> headers, byte[] body) {
        this.method = method;
        this.target = target;
        this.version = version;
        this.headers = headers;
        this.body = body;
    }

    /** The target without its query string. */
    public String path() {
        int q = target.indexOf('?');
        return q < 0 ? target : target.substring(0, q);
    }

    /** All values of a header (case-insensitive name), possibly empty. */
    public List<String> headerValues(String name) {
        List<String> v = headers.get(name.toLowerCase(java.util.Locale.ROOT));
        return v == null ? Collections.<String>emptyList() : v;
    }

    /** The first value of a header, or null. */
    public String header(String name) {
        List<String> v = headerValues(name);
        return v.isEmpty() ? null : v.get(0);
    }

    /** HTTP/1.1 keeps the connection open unless "Connection: close"; HTTP/1.0 only with "keep-alive". */
    public boolean keepAlive() {
        String c = header("connection");
        String token = c == null ? "" : c.toLowerCase(java.util.Locale.ROOT);
        if ("HTTP/1.0".equals(version)) return token.contains("keep-alive");
        return !token.contains("close");
    }
}
