package app.tvpilot.daemon.core;

import java.io.File;
import java.nio.file.Files;

/** Loads real node dumps from tests/fixtures (test.sh passes the path as -Dtvpilot.fixtures). */
final class Dumps {
    private Dumps() {}

    static UiScreen load(String name) {
        String dir = System.getProperty("tvpilot.fixtures");
        if (dir == null) throw new IllegalStateException("run via test.sh: -Dtvpilot.fixtures is missing");
        try {
            return UiJson.read(Json.parse(Files.readAllBytes(new File(dir, name + ".json").toPath())));
        } catch (Exception e) {
            throw new IllegalStateException("fixture " + name, e);
        }
    }
}
