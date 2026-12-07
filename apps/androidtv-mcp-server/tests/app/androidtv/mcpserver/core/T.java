package app.androidtv.mcpserver.core;

import java.util.Objects;

/** Minimal assertions for the main-based test runner (no JUnit: nothing may be downloaded). */
final class T {
    private T() {}

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static void eq(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected <" + expected + "> but got <" + actual + ">");
        }
    }

    static void contains(String haystack, String needle) {
        if (haystack == null || !haystack.contains(needle)) {
            throw new AssertionError("expected to contain <" + needle + "> but was <" + haystack + ">");
        }
    }

    interface Body {
        void run() throws Exception;
    }

    /** Asserts that body throws an exception of the given type and returns it. */
    static <E extends Throwable> E throwsA(Class<E> type, Body body) {
        try {
            body.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) return type.cast(t);
            throw new AssertionError("expected " + type.getSimpleName() + " but got " + t, t);
        }
        throw new AssertionError("expected " + type.getSimpleName() + " but nothing was thrown");
    }
}
