package app.androidtv.mcpserver.core;

/**
 * The accessibility service's own connection to the focused field ({@link InputBackend#textInput}, Android 13+). It
 * works next to the user's keyboard: nothing is switched, so there is nothing to restore.
 */
final class StandardKeyboard implements Keyboard {
    private final InputBackend input;

    StandardKeyboard(InputBackend input) {
        this.input = input;
    }

    /** Asked for every time: it comes and goes with the accessibility service. */
    private TextInput now() {
        return input == null ? null : input.textInput();
    }

    @Override
    public boolean available() {
        return now() != null;
    }

    @Override
    public void activate() throws Unsupported {
        if (!available()) throw new Unsupported("Typing like a keyboard", Platform.Gap.KEYBOARD);
    }

    @Override
    public boolean restore() {
        return true;
    }

    @Override
    public boolean recover() {
        return false;
    }

    @Override
    public boolean attached(long sinceMs) {
        TextInput t = now();
        return t != null && t.attached(sinceMs);
    }

    @Override
    public Editor editor() {
        TextInput t = now();
        return t == null ? null : t.editor();
    }

    @Override
    public boolean commit(String text, boolean append, String expectedPackage) {
        TextInput t = now();
        return t != null && t.commit(text, append, expectedPackage);
    }

    @Override
    public boolean submit(String expectedPackage) {
        TextInput t = now();
        return t != null && t.submit(expectedPackage);
    }
}
