package app.androidtv.mcpserver.core;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Comparator;

import app.androidtv.mcpserver.core.legacy.AdbWireTest;
import app.androidtv.mcpserver.core.legacy.AdbSetupTest;
import app.androidtv.mcpserver.core.legacy.ImeSwitchTest;
import app.androidtv.mcpserver.core.legacy.KeyServerClientTest;
import app.androidtv.mcpserver.core.legacy.LegacyPlatformTest;
import app.androidtv.mcpserver.core.legacy.LocalAdbTest;
import app.androidtv.mcpserver.core.legacy.MediaDumpTest;
import app.androidtv.mcpserver.core.legacy.ScreencapTest;

/**
 * Runs every public no-arg {@code test*} method of the listed test classes, prints one line per test and exits
 * non-zero if any failed. Each test gets a fresh instance of its class.
 */
public final class TestMain {
    private static final Class<?>[] SUITES = {
            JsonTest.class,
            BearerAuthTest.class,
            McpServerTest.class,
            ActivityGlowTest.class,
            HttpServerTest.class,
            SecretsTest.class,
            ToolsTest.class,
            ToolErrorsTest.class,
            UiJsonTest.class,
            SnapshotTest.class,
            DeviceToolsTest.class,
            RealDumpsTest.class,
            AdbWireTest.class,
            LocalAdbTest.class,
            KeyToolTest.class,
            KeyServerClientTest.class,
            ScreenshotTest.class,
            ScreencapTest.class,
            StandardScreenshotsTest.class,
            SafetyFloorTest.class,
            NavigatorTest.class,
            SearchNavigationTest.class,
            FocusToolsTest.class,
            PageChangeTest.class,
            MediaDumpTest.class,
            PlaybackTest.class,
            MediaToolTest.class,
            VolumeToolTest.class,
            PlatformPathTest.class,
            LegacyPlatformTest.class,
            ToolBehaviorTest.class,
            ArchitectureTest.class,
            TypeToolTest.class,
            ImeSwitchTest.class,
            HandoffTest.class,
            ScreenStillTest.class,
            ManifestTest.class,
            MdnsKeeperTest.class,
            WebSocketClientTest.class,
            RelayHttpTest.class,
            AppReleaseTest.class,
            RelayPairingTest.class,
            RelayStoreTest.class,
            RelayLinkTest.class,
            HomePageTest.class,
            QrCodeTest.class,
            AdbSetupTest.class,
            OwnScreenTest.class,
    };

    public static void main(String[] args) throws Exception {
        run(SUITES);
    }

    /** Runs these suites; exits when a test failed. */
    public static void run(Class<?>... suites) throws Exception {
        int passed = 0;
        int failed = 0;
        for (Class<?> suite : suites) {
            Method[] methods = suite.getDeclaredMethods();
            Arrays.sort(methods, Comparator.comparing(Method::getName));
            for (Method m : methods) {
                if (!m.getName().startsWith("test") || m.getParameterCount() != 0
                        || Modifier.isStatic(m.getModifiers())) {
                    continue;
                }
                String name = suite.getSimpleName() + "." + m.getName();
                try {
                    m.setAccessible(true);
                    m.invoke(suite.getDeclaredConstructor().newInstance());
                    passed++;
                    System.out.println(name + " ... ok");
                } catch (InvocationTargetException e) {
                    failed++;
                    System.out.println(name + " ... FAIL");
                    e.getCause().printStackTrace(System.out);
                }
            }
        }
        System.out.println();
        System.out.println("Ran " + (passed + failed) + " tests: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
