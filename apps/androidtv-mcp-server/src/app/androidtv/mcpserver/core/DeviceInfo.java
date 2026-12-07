package app.androidtv.mcpserver.core;

/** Facts about the TV and the server for tv_info, gathered by the Android layer. */
public final class DeviceInfo {
    public String id = "";
    /** UNTRUSTED: user-set device name. */
    public String name = "";
    public String manufacturer = "";
    public String model = "";
    public String androidRelease = "";
    public int sdk = 1;
    public int screenWidth = 1;
    public int screenHeight = 1;
    /** Home launcher package, or null if unknown. */
    public String launcher;
    public String serverPackage = "";
    public String serverVersion = "";

    /** What works right now; a false entry makes the tools needing it fail. Stage 1 implements none. */
    public boolean accessibility;
    public boolean localAdb;
    public boolean ime;
    public boolean mediaSession;
    public boolean screenshot;
}
