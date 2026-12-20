package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.androidtv.mcpserver.core.relay.RelayHttp;
import app.androidtv.mcpserver.core.relay.RelayPairing;
import app.androidtv.mcpserver.core.relay.RelayStore;

/** Scripted relay HTTP answers, by path; records every request. A missing answer is an IOException. */
final class FakeRelayHttp implements RelayHttp {
    static final String TV_ID = "tv_01HZY3ABCDEFGHJKMNPQRSTVWX";
    static final String SECRET = "s3cr3t-s3cr3t-s3cr3t-s3cr3t-s3cr3t-s3cr3t-a";

    /** A request as sent. */
    static final class Sent {
        final String path;
        final Map<String, Object> body;
        final String bearer;

        Sent(String path, Map<String, Object> body, String bearer) {
            this.path = path;
            this.body = body;
            this.bearer = bearer;
        }
    }

    private final Map<String, Deque<Object>> script = new HashMap<>();
    final List<Sent> sent = new ArrayList<>();

    /** Queues an answer: a {@link Response}, or an IOException to throw. */
    synchronized FakeRelayHttp on(String path, Object answer) {
        script.computeIfAbsent(path, p -> new ArrayDeque<>()).add(answer);
        return this;
    }

    @Override
    public synchronized Response post(String path, Map<String, Object> body, String bearer) throws IOException {
        sent.add(new Sent(path, body, bearer));
        Deque<Object> q = script.get(path);
        Object a = q == null ? null : q.poll();
        if (a instanceof IOException) throw (IOException) a;
        if (a == null) throw new IOException("no scripted answer for " + path);
        return (Response) a;
    }

    synchronized long count(String path) {
        return sent.stream().filter(s -> s.path.equals(path)).count();
    }

    static Response init(String userCode, long expiresIn, long interval) {
        return new Response(200, Json.obj("device_code", "dc-" + userCode, "user_code", userCode,
                "verification_uri", "https://relay.test/pair",
                "verification_uri_complete", "https://relay.test/pair?code=" + userCode.replace("-", ""),
                "expires_in", expiresIn, "interval", interval));
    }

    static Response error(int status, String code) {
        return new Response(status, Json.obj("error", code));
    }

    /** Credentials as a pairing returns them. */
    static RelayStore.Credentials credentials() throws Exception {
        FakeRelayHttp http = new FakeRelayHttp().on("/tv/init", init("BCDF-GHJK", 600, 1)).on("/tv/token", token());
        return new RelayPairing(http, Json.obj(), c -> { }, () -> true, ms -> { }, () -> 0, Log.NONE).run();
    }

    static Response token() {
        return new Response(200, Json.obj("tv_id", TV_ID, "device_secret", SECRET, "name", "Living Room",
                "account_label", "Sam"));
    }
}
