package app.androidtv.mcpserver.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import app.androidtv.mcpserver.core.relay.RelayHttp;
import app.androidtv.mcpserver.core.relay.RelayPairing;
import app.androidtv.mcpserver.core.relay.RelayStore;

public class RelayPairingTest {
    private final FakeRelayHttp http = new FakeRelayHttp();
    private final List<RelayPairing.Code> codes = new ArrayList<>();
    private final List<Long> sleeps = new ArrayList<>();
    private long now;
    private boolean showing = true;

    private RelayPairing pairing() {
        return new RelayPairing(http, Json.obj("model", "MiTV-MOOQ0", "contract", "0.3.0", "server", "0.3.0"),
                codes::add, () -> showing, ms -> {
                    sleeps.add(ms);
                    now += ms;
                }, () -> now, Log.NONE);
    }

    public void testApprovedAfterPending() throws Exception {
        http.on("/tv/init", FakeRelayHttp.init("BCDF-GHJK", 600, 3))
                .on("/tv/token", FakeRelayHttp.error(400, "authorization_pending"))
                .on("/tv/token", FakeRelayHttp.error(400, "authorization_pending"))
                .on("/tv/token", FakeRelayHttp.token());
        RelayStore.Credentials c = pairing().run();
        T.eq(FakeRelayHttp.TV_ID, c.tvId);
        T.eq(FakeRelayHttp.TV_ID + "." + FakeRelayHttp.SECRET, c.bearer());
        T.eq("Living Room", c.name);
        T.eq("Sam", c.accountLabel);
        T.eq(1, codes.size());
        T.eq("BCDF-GHJK", codes.get(0).userCode);
        T.eq("https://relay.test/pair", codes.get(0).verificationUri);
        T.eq("https://relay.test/pair?code=BCDFGHJK", codes.get(0).verificationUriComplete);
        T.eq("[3000, 3000, 3000]", sleeps.toString());
        T.eq("{\"model\":\"MiTV-MOOQ0\",\"contract\":\"0.3.0\",\"server\":\"0.3.0\"}", Json.write(http.sent.get(0).body));
        T.eq("{\"device_code\":\"dc-BCDF-GHJK\"}", Json.write(http.sent.get(1).body));
        T.eq(null, http.sent.get(1).bearer);
    }

    public void testSlowDownAddsFiveSeconds() throws Exception {
        http.on("/tv/init", FakeRelayHttp.init("BCDF-GHJK", 600, 3))
                .on("/tv/token", FakeRelayHttp.error(400, "slow_down"))
                .on("/tv/token", FakeRelayHttp.error(400, "slow_down"))
                .on("/tv/token", FakeRelayHttp.token());
        pairing().run();
        T.eq("[3000, 8000, 13000]", sleeps.toString());
    }

    public void testExpiredTokenStartsOver() throws Exception {
        http.on("/tv/init", FakeRelayHttp.init("BCDF-GHJK", 600, 3))
                .on("/tv/init", FakeRelayHttp.init("LMNP-QRST", 600, 3))
                .on("/tv/token", FakeRelayHttp.error(400, "expired_token"))
                .on("/tv/token", FakeRelayHttp.token());
        pairing().run();
        T.eq(2, codes.size());
        T.eq("LMNP-QRST", codes.get(1).userCode);
        T.eq("{\"device_code\":\"dc-LMNP-QRST\"}", Json.write(http.sent.get(3).body));
    }

    public void testExpiryByTheClockStartsOverWithoutPolling() throws Exception {
        http.on("/tv/init", FakeRelayHttp.init("BCDF-GHJK", 5, 3))
                .on("/tv/init", FakeRelayHttp.init("LMNP-QRST", 600, 3))
                .on("/tv/token", FakeRelayHttp.error(400, "authorization_pending"))
                .on("/tv/token", FakeRelayHttp.token());
        pairing().run();
        T.eq(2, codes.size());
        // 3 s: pending; 6 s: past 5 s, a new code without polling the old one.
        T.eq(2L, http.count("/tv/token"));
        T.eq("{\"device_code\":\"dc-LMNP-QRST\"}", Json.write(http.sent.get(3).body));
    }

    public void testCodeExpiredOffScreenStops() throws Exception {
        http.on("/tv/init", FakeRelayHttp.init("BCDF-GHJK", 600, 3))
                .on("/tv/token", FakeRelayHttp.error(400, "expired_token"));
        showing = false;
        T.eq(null, pairing().run());
        T.eq(1, codes.size());
        T.eq(1L, http.count("/tv/init"));
    }

    public void testAccessDeniedStops() {
        http.on("/tv/init", FakeRelayHttp.init("BCDF-GHJK", 600, 3))
                .on("/tv/token", FakeRelayHttp.error(400, "access_denied"));
        T.throwsA(RelayPairing.Denied.class, () -> pairing().run());
        T.eq(1L, http.count("/tv/init"));
    }

    public void testInitFailuresBackOffAndPollErrorsKeepPolling() throws Exception {
        http.on("/tv/init", new IOException("offline"))
                .on("/tv/init", FakeRelayHttp.error(429, "slow_down"))
                .on("/tv/init", new RelayHttp.Response(200, Json.obj("user_code", "missing the rest")))
                .on("/tv/init", FakeRelayHttp.init("BCDF-GHJK", 600, 2))
                .on("/tv/token", new IOException("blip"))
                .on("/tv/token", FakeRelayHttp.error(500, "internal"))
                .on("/tv/token", FakeRelayHttp.token());
        pairing().run();
        T.eq("[5000, 10000, 20000, 2000, 2000, 2000]", sleeps.toString());
    }

    public void testMalformedCredentialsStartOver() throws Exception {
        http.on("/tv/init", FakeRelayHttp.init("BCDF-GHJK", 600, 3))
                .on("/tv/init", FakeRelayHttp.init("LMNP-QRST", 600, 3))
                .on("/tv/token", new RelayHttp.Response(200, Json.obj("tv_id", "tv_short", "device_secret", "x",
                        "name", "n", "account_label", "a")))
                .on("/tv/token", FakeRelayHttp.token());
        T.eq(FakeRelayHttp.TV_ID, pairing().run().tvId);
        T.eq(2, codes.size());
    }
}
