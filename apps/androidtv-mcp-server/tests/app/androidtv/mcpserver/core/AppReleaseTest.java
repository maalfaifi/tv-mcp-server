package app.androidtv.mcpserver.core;

import java.util.ArrayList;
import java.util.List;

import app.androidtv.mcpserver.core.relay.AppRelease;

/** The update check, against this server's own HttpServer on loopback. */
public class AppReleaseTest {
    private final List<HttpRequest> seen = new ArrayList<>();

    private String ask(HttpResponse answer) throws Exception {
        HttpServer.Config c = new HttpServer.Config();
        c.bindHost = "127.0.0.1";
        c.port = 0;
        c.threads = 1;
        HttpServer s = new HttpServer(c, request -> {
            synchronized (seen) {
                seen.add(request);
            }
            return answer;
        }, Log.NONE);
        s.start();
        try {
            return AppRelease.version("http://127.0.0.1:" + s.getPort());
        } finally {
            s.stop();
        }
    }

    public void testAsksForTheVersionOnly() throws Exception {
        T.eq("0.4.2", ask(HttpResponse.empty(200).header("X-App-Version", "0.4.2")));
        T.eq(1, seen.size());
        T.eq("HEAD", seen.get(0).method);
        T.eq("/askremote.apk", seen.get(0).target);
        T.eq("AskRemote", seen.get(0).header("user-agent"));
        T.eq(null, seen.get(0).header("authorization"));
    }

    public void testNoVersion() throws Exception {
        T.eq(null, ask(HttpResponse.empty(200))); // a relay that does not name one
        T.eq(null, ask(HttpResponse.empty(200).header("X-App-Version", "soon")));
        T.eq(null, ask(HttpResponse.empty(404).header("X-App-Version", "0.4.2")));
    }

    public void testNewerComparesNumbers() {
        T.eq(true, AppRelease.newer("0.4.10", "0.4.9"));
        T.eq(true, AppRelease.newer("1.0.0", "0.9.9"));
        T.eq(false, AppRelease.newer("0.4.1", "0.4.1"));
        T.eq(false, AppRelease.newer("0.3.9", "0.4.0"));
        T.eq(false, AppRelease.newer("0.4.2", "unknown"));
        T.eq(false, AppRelease.newer(null, "0.4.1"));
    }
}
