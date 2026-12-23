package android.view.inputmethod;

public final class SurroundingText {
    private final CharSequence text;
    private final int offset;

    public SurroundingText(CharSequence text, int start, int end, int offset) {
        this.text = text;
        this.offset = offset;
    }

    public CharSequence getText() {
        return text;
    }

    public int getOffset() {
        return offset;
    }
}
