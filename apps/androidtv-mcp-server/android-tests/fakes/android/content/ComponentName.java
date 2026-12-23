package android.content;

public final class ComponentName {
    public final String name;

    public ComponentName(String pkg, String cls) {
        name = pkg + "/" + cls;
    }
}
