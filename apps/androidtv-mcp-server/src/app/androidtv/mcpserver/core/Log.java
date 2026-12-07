package app.androidtv.mcpserver.core;

/** Logging seam: Android routes it to logcat, tests to nothing. Never log tokens or tool arguments. */
public interface Log {
    void info(String message);

    void warn(String message, Throwable error);

    Log NONE = new Log() {
        @Override
        public void info(String message) {}

        @Override
        public void warn(String message, Throwable error) {}
    };
}
