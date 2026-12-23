package app.androidtv.mcpserver.core;

import java.util.Objects;

/** Minimal assertions for the main-based test runner (no JUnit: nothing may be downloaded). */
public final class T {
    /** Put in a tools/call's params to get a success's structuredContent too (protocol/README.md section 7.2). */
    public static final String DATA = "\"_meta\":{\"tvmcp/structured\":true},";

    private T() {}

    public static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void eq(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected <" + expected + "> but got <" + actual + ">");
        }
    }

    public static void contains(String haystack, String needle) {
        if (haystack == null || !haystack.contains(needle)) {
            throw new AssertionError("expected to contain <" + needle + "> but was <" + haystack + ">");
        }
    }

    public interface Body {
        void run() throws Exception;
    }

    /** Asserts that body throws an exception of the given type and returns it. */
    public static <E extends Throwable> E throwsA(Class<E> type, Body body) {
        try {
            body.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) return type.cast(t);
            throw new AssertionError("expected " + type.getSimpleName() + " but got " + t, t);
        }
        throw new AssertionError("expected " + type.getSimpleName() + " but nothing was thrown");
    }
}
