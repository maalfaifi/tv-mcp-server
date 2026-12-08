package app.androidtv.mcpserver.core;

import java.io.File;
import java.util.HashSet;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * The Android manifest's compatibility declarations (targetSdk 34), which no other test exercises: the build
 * accepts their absence and only a device on a newer Android fails.
 */
final class ManifestTest {
    private static final String NS = "http://schemas.android.com/apk/res/android";

    private static Document manifest() throws Exception {
        // tests/fixtures -> apps/androidtv-mcp-server/AndroidManifest.xml
        File f = new File(System.getProperty("tvmcp.fixtures"), "../../AndroidManifest.xml");
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        return dbf.newDocumentBuilder().parse(f);
    }

    private static Set<String> permissions(Document d) {
        Set<String> out = new HashSet<>();
        NodeList l = d.getElementsByTagName("uses-permission");
        for (int i = 0; i < l.getLength(); i++) out.add(((Element) l.item(i)).getAttributeNS(NS, "name"));
        return out;
    }

    private static Element component(Document d, String tag, String name) {
        NodeList l = d.getElementsByTagName(tag);
        for (int i = 0; i < l.getLength(); i++) {
            Element e = (Element) l.item(i);
            if (name.equals(e.getAttributeNS(NS, "name"))) return e;
        }
        throw new AssertionError("no <" + tag + "> " + name);
    }

    /** Android 14+ refuses startForeground for a service without a type, its permission and a prerequisite. */
    public void testMcpServerServiceHasForegroundTypeAndPermissions() throws Exception {
        Document d = manifest();
        T.eq("connectedDevice", component(d, "service", ".android.McpServerService").getAttributeNS(NS, "foregroundServiceType"));
        Set<String> p = permissions(d);
        T.check(p.contains("android.permission.FOREGROUND_SERVICE"), "FOREGROUND_SERVICE");
        T.check(p.contains("android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE"), "FOREGROUND_SERVICE_CONNECTED_DEVICE");
        T.check(p.contains("android.permission.CHANGE_NETWORK_STATE"), "a connectedDevice prerequisite");
    }

    /** Android 11+ hides other packages: tv_list_apps, tv_launch, links and app labels need them all. */
    public void testSeesAllPackages() throws Exception {
        T.check(permissions(manifest()).contains("android.permission.QUERY_ALL_PACKAGES"), "QUERY_ALL_PACKAGES");
    }

    /** Discovery's default-network callback throws SecurityException without it. */
    public void testCanWatchTheNetwork() throws Exception {
        T.check(permissions(manifest()).contains("android.permission.ACCESS_NETWORK_STATE"), "ACCESS_NETWORK_STATE");
    }

    /** "Allow full access" holds a screen wake lock; without the permission acquire() throws. */
    public void testCanKeepTheScreenOn() throws Exception {
        T.check(permissions(manifest()).contains("android.permission.WAKE_LOCK"), "WAKE_LOCK");
    }
}
