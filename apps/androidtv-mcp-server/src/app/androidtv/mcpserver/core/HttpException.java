package app.androidtv.mcpserver.core;

/** A request that cannot be parsed or accepted; the server answers with {@link #status} and closes. */
public final class HttpException extends Exception {
    private static final long serialVersionUID = 1L;
    public final int status;

    public HttpException(int status, String message) {
        super(message);
        this.status = status;
    }
}
