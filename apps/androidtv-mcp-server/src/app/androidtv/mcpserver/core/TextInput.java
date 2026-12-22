package app.androidtv.mcpserver.core;

/** A connection to the text field with input focus, as a keyboard has one. Text is never logged. */
public interface TextInput {
    /** The field the input is connected to, as its app describes it. */
    final class Editor {
        /** android.text.InputType bits. */
        public final int inputType;
        /** The editor's app package, or null if it did not say. */
        public final String packageName;

        public Editor(int inputType, String packageName) {
            this.inputType = inputType;
            this.packageName = packageName;
        }

        /** Why nothing may be typed here (a password or PIN editor, another app's editor), or null. */
        public String refusal(String expectedPackage) {
            if (UiNode.isPasswordInputType(inputType)) return "password";
            if (packageName == null || !packageName.equals(expectedPackage)) return "package";
            return null;
        }
    }

    /** True when connected to a field whose input started at or after sinceMs ({@link Device#uptimeMs()}). */
    boolean attached(long sinceMs);

    /** The connected field, or null when none. */
    Editor editor();

    /**
     * Types text into the connected field: append = at the end, else replacing all of it. False, with nothing typed,
     * when no field is connected or {@link Editor#refusal} refuses it (checked again here).
     */
    boolean commit(String text, boolean append, String expectedPackage);

    /** The field's editor action (search, go, done...), or ENTER when it has none. False as for {@link #commit}. */
    boolean submit(String expectedPackage);
}
