package app.androidtv.mcpserver.android;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;

/** Finds the TV's LAN IPv4 address to show on screen. */
final class Lan {
    private Lan() {}

    /** A site-local IPv4 address of an up, non-loopback interface (Wi-Fi/Ethernet first), or null. */
    static String ipv4() {
        String fallback = null;
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (InetAddress a : Collections.list(nif.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || !a.isSiteLocalAddress()) continue;
                    String name = nif.getName();
                    if (name.startsWith("wlan") || name.startsWith("eth")) return a.getHostAddress();
                    if (fallback == null) fallback = a.getHostAddress();
                }
            }
        } catch (SocketException | NullPointerException e) {
            // no interfaces: offline
        }
        return fallback;
    }
}
