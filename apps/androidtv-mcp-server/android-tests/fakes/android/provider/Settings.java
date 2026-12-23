package android.provider;

import android.content.ContentResolver;

public final class Settings {
    public static final class Secure {
        /** The user's keyboard. */
        public static String keyboard = "com.example.keyboard/.Ime";

        public static String getString(ContentResolver resolver, String name) {
            return "default_input_method".equals(name) ? keyboard : null;
        }
    }
}
