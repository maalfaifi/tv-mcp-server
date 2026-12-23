package android.content.pm;

import android.content.ComponentName;

import java.util.HashSet;
import java.util.Set;

public class PackageManager {
    public static class NameNotFoundException extends Exception {}

    /** "package/class" of the installed activities. */
    public final Set<String> activities = new HashSet<>();

    public ActivityInfo getActivityInfo(ComponentName c, int flags) throws NameNotFoundException {
        if (!activities.contains(c.name)) throw new NameNotFoundException();
        return null;
    }
}
