package app.androidtv.mcpserver.core;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** An HTTP response to write. Content-Length and Connection are added by the server. */
public final class HttpResponse {
    public final int status;
    public final Map<String, String> headers = new LinkedHashMap<>();
    public final byte[] body;
    /** Close the connection after writing, whatever the request asked for. */
    public boolean close;

    public HttpResponse(int status, byte[] body) {
        this.status = status;
        this.body = body == null ? new byte[0] : body;
    }

    public static HttpResponse empty(int status) {
        return new HttpResponse(status, null);
    }

    public static HttpResponse text(int status, String text) {
        return new HttpResponse(status, (text + "\n").getBytes(StandardCharsets.UTF_8))
                .header("Content-Type", "text/plain; charset=utf-8");
    }

    public static HttpResponse json(int status, Object value) {
        return new HttpResponse(status, Json.writeUtf8(value)).header("Content-Type", "application/json");
    }

    public HttpResponse header(String name, String value) {
        headers.put(name, value);
        return this;
    }

    public HttpResponse closing() {
        close = true;
        return this;
    }

    static String reason(int status) {
        switch (status) {
            case 100: return "Continue";
            case 200: return "OK";
            case 202: return "Accepted";
            case 400: return "Bad Request";
            case 401: return "Unauthorized";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            case 408: return "Request Timeout";
            case 411: return "Length Required";
            case 413: return "Payload Too Large";
            case 431: return "Request Header Fields Too Large";
            case 500: return "Internal Server Error";
            case 503: return "Service Unavailable";
            case 505: return "HTTP Version Not Supported";
            default: return "Status " + status;
        }
    }
}
