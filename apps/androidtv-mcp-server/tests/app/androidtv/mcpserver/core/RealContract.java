package app.androidtv.mcpserver.core;

import java.io.File;
import java.nio.file.Files;

import app.androidtv.mcpserver.core.legacy.FakeLocalAdb;

/** The real protocol bundle (protocol/bundle.py output), whose path test.sh passes as -Dtvmcp.bundle. */
final class RealContract {
    private RealContract() {}

    static Bundle bundle() throws Exception {
        String path = System.getProperty("tvmcp.bundle");
        if (path == null) throw new IllegalStateException("run via test.sh: -Dtvmcp.bundle=<bundle.py output> is missing");
        return Bundle.parse(Files.readAllBytes(new File(path).toPath()));
    }

    /** A fake MiTV like the one on the owner's network, (capabilities other than accessibility are off). */
    static DeviceInfo mitv() {
        DeviceInfo d = new DeviceInfo();
        d.id = "5f0c9a1e-7b2d-4c1a-9e8f-2d6b3a4c5e70";
        d.name = "Living Room TV";
        d.manufacturer = "Xiaomi";
        d.model = "MiTV-MOOQ0";
        d.androidRelease = "10";
        d.sdk = 29;
        d.screenWidth = 1920;
        d.screenHeight = 1080;
        d.launcher = "com.google.android.tvlauncher";
        d.serverPackage = "app.androidtv.mcpserver";
        d.serverVersion = "0.3.0";
        return d;
    }

    /** The real contract over a fake TV built from the recorded fixtures. */
    static McpServer server(FakeTv tv) throws Exception {
        ServerFactory.Local local = new ServerFactory.Local();
        local.adb = tv.adb;
        local.codec = tv.codec;
        return ServerFactory.mcpServer(bundle(), "0.3.0", RealContract::mitv, tv, local, Log.NONE);
    }

    /** The real contract over any fake device with a fake local ADB link (null: a build without one). */
    static McpServer server(Device device, FakeLocalAdb adb) throws Exception {
        ServerFactory.Local local = new ServerFactory.Local();
        local.adb = adb;
        return ServerFactory.mcpServer(bundle(), "0.3.0", RealContract::mitv, device, local, Log.NONE);
    }

    static McpServer server() throws Exception {
        return server(new FakeTv());
    }
}
