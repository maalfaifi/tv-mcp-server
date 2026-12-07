package app.androidtv.mcpserver.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import app.androidtv.mcpserver.core.relay.RelayHttp;

/** The real HTTP client against this server's own HttpServer on loopback. */
public class RelayHttpTest {
    private final List<HttpRequest> seen = new ArrayList<>();

    private HttpServer start() throws Exception {
        HttpServer.Config c = new HttpServer.Config();
        c.bindHost = "127.0.0.1";
        c.port = 0;
        c.threads = 2;
        HttpServer s = new HttpServer(c, request -> {
            synchronized (seen) {
                seen.add(request);
            }
            switch (request.path()) {
                case "/tv/init": return HttpResponse.json(200, Json.obj("user_code", "BCDF-GHJK"));
                case "/tv/token": return HttpResponse.json(400, Json.obj("error", "authorization_pending"));
                case "/tv/unpair": return HttpResponse.empty(204);
                default: return HttpResponse.text(500, "not json");
            }
        }, Log.NONE);
        s.start();
        return s;
    }

    public void testPostsJsonAndReadsJsonAnswers() throws Exception {
        HttpServer s = start();
        try {
            RelayHttp http = new RelayHttp.Client("http://127.0.0.1:" + s.getPort());
            RelayHttp.Response ok = http.post("/tv/init", Json.obj("model", "M", "contract", "0.3.0"), null);
            T.eq(200, ok.status);
            T.eq("BCDF-GHJK", ok.json.get("user_code"));
            T.eq(null, ok.error());
            HttpRequest r = seen.get(0);
            T.eq("POST", r.method);
            T.eq("application/json", r.header("content-type"));
            T.eq(null, r.header("authorization"));
            T.eq("{\"model\":\"M\",\"contract\":\"0.3.0\"}", new String(r.body, StandardCharsets.UTF_8));

            RelayHttp.Response pending = http.post("/tv/token", Json.obj("device_code", "d"), null);
            T.eq(400, pending.status);
            T.eq("authorization_pending", pending.error());

            RelayHttp.Response gone = http.post("/tv/unpair", Json.obj(), "tv_x.secret");
            T.eq(204, gone.status);
            T.eq(null, gone.json);
            T.eq("Bearer tv_x.secret", seen.get(2).header("authorization"));

            RelayHttp.Response broken = http.post("/other", Json.obj(), null);
            T.eq(500, broken.status);
            T.eq(null, broken.json);
        } finally {
            s.stop();
        }
    }
}
