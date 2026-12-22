package app.androidtv.mcpserver.core;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** What no compiler checks: ADB stays in the legacy packages, only the platform asks for the Android version. */
public class ArchitectureTest {
    private static final Pattern COMMENTS = Pattern.compile("/\\*.*?\\*/|(?m)(?<![:\"])//.*?$", Pattern.DOTALL);
    private static final Pattern ADB = Pattern.compile("adb|Adb|ADB|KeyServer|ImeSwitch|FullAccess|[Ll]egacy");
    private static final Pattern SDK = Pattern.compile("\\bSDK_INT\\b|\\.sdk\\(\\)");

    /** The capability's name in the client contract. */
    private static final Pattern WIRE_NAME = Pattern.compile("\\blocalAdb\\b|\"(, )?local_adb \"|\"local_adb\"");

    public void testAdbStaysInTheLegacyPackages() throws Exception {
        List<String> found = new ArrayList<>();
        for (Source s : sources()) {
            if (s.path.contains("/legacy/")) continue;
            if (s.path.equals("android/PlatformFactory.java")) continue; // the one place that builds the platform
            boolean namesTheCapability = s.path.equals("core/Platform.java") || s.path.equals("core/InfoTool.java");
            s.find(ADB, namesTheCapability ? WIRE_NAME : null, found);
        }
        T.eq(Collections.emptyList(), found);
    }

    public void testOnlyThePlatformAsksForTheAndroidVersion() throws Exception {
        List<String> found = new ArrayList<>();
        for (Source s : sources()) {
            if (s.path.startsWith("android/") || s.path.startsWith("core/Standard")) continue;
            s.find(SDK, null, found);
        }
        T.eq(Collections.emptyList(), found);
    }

    private static final class Source {
        final String path;
        final String code;

        Source(Path root, Path file) {
            path = root.relativize(file).toString();
            try {
                String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                code = COMMENTS.matcher(text).replaceAll("");
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        }

        void find(Pattern banned, Pattern allowed, List<String> found) {
            for (String line : code.split("\n")) {
                String checked = allowed == null ? line : allowed.matcher(line).replaceAll("");
                if (banned.matcher(checked).find()) found.add(path + ": " + line.trim());
            }
        }
    }

    private static List<Source> sources() throws IOException {
        // tests/fixtures -> apps/androidtv-mcp-server/src
        Path root = new File(System.getProperty("tvmcp.fixtures"), "../../src/app/androidtv/mcpserver").toPath();
        try (Stream<Path> files = Files.walk(root)) {
            List<Source> all = files.filter(f -> f.toString().endsWith(".java")).map(f -> new Source(root, f))
                    .collect(Collectors.toList());
            T.check(all.size() > 50, "found the sources");
            return all;
        }
    }
}
