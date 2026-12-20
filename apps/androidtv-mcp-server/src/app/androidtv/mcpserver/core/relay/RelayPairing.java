package app.androidtv.mcpserver.core.relay;

import java.io.IOException;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import app.androidtv.mcpserver.core.Json;
import app.androidtv.mcpserver.core.Log;

/**
 * One pairing attempt, the TV side of the device grant (protocol/relay.md section 1, RFC 8628): one {@code /tv/init}
 * for a code, shown to the owner, then {@code /tv/token} every {@code interval} s ({@code slow_down} adds 5 s) until
 * approved, refused or expired ({@link Ended}). The owner started it and asks again for another; nothing here retries
 * or renews. A failed poll is tried again at the next interval, until the code expires.
 */
public final class RelayPairing {
    static final long SLOW_DOWN_MS = 5000;
    private static final int MAX_TEXT = 300;

    /** Waits; tests advance a fake clock instead. */
    public interface Sleeper {
        void sleep(long ms) throws InterruptedException;
    }

    /** The code to show: big {@link #userCode}, {@link #verificationUri}, a QR of {@link #verificationUriComplete}. */
    public static final class Code {
        public final String userCode;
        public final String verificationUri;
        public final String verificationUriComplete;
        final String deviceCode;
        final long expiresInMs;
        final long intervalMs;

        private Code(String userCode, String verificationUri, String verificationUriComplete, String deviceCode,
                long expiresInMs, long intervalMs) {
            this.userCode = userCode;
            this.verificationUri = verificationUri;
            this.verificationUriComplete = verificationUriComplete;
            this.deviceCode = deviceCode;
            this.expiresInMs = expiresInMs;
            this.intervalMs = intervalMs;
        }
    }

    /** Pairing ended without credentials. */
    public static final class Ended extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Why {
            REFUSED("refused on the phone"), EXPIRED("code expired"), FAILED("could not reach the relay");

            /** For the screen. */
            public final String text;

            Why(String text) {
                this.text = text;
            }
        }

        public final Why why;

        Ended(Why why) {
            super(why.text);
            this.why = why;
        }
    }

    private final RelayHttp http;
    private final Map<String, Object> device;
    private final Consumer<Code> onCode;
    private final Sleeper sleeper;
    private final LongSupplier clockMs;
    private final Log log;

    /** {@code device}: the {@code /tv/init} body (model, contract, server). */
    public RelayPairing(RelayHttp http, Map<String, Object> device, Consumer<Code> onCode, Sleeper sleeper,
            LongSupplier clockMs, Log log) {
        this.http = http;
        this.device = device;
        this.onCode = onCode;
        this.sleeper = sleeper;
        this.clockMs = clockMs;
        this.log = log;
    }

    /** Gets one code, shows it and returns the credentials once approved (not yet stored). */
    public RelayStore.Credentials run() throws InterruptedException, Ended {
        Code code = init();
        onCode.accept(code);
        return poll(code);
    }

    private Code init() throws Ended {
        String why;
        try {
            RelayHttp.Response r = http.post("/tv/init", device, null);
            Code code = r.status == 200 && r.json != null ? parse(r.json) : null;
            if (code != null) return code;
            why = "HTTP " + r.status + (r.error() == null ? "" : " " + clip(r.error()));
        } catch (IOException e) {
            why = e.getClass().getSimpleName();
        }
        log.info("relay pairing: no code (" + why + ")");
        throw new Ended(Ended.Why.FAILED);
    }

    /** Polls until approved; an expired code or a refusal ends pairing. */
    private RelayStore.Credentials poll(Code code) throws InterruptedException, Ended {
        long expiresAt = clockMs.getAsLong() + code.expiresInMs;
        long interval = code.intervalMs;
        while (true) {
            sleeper.sleep(interval);
            if (clockMs.getAsLong() >= expiresAt) throw new Ended(Ended.Why.EXPIRED);
            RelayHttp.Response r;
            try {
                r = http.post("/tv/token", Json.obj("device_code", code.deviceCode), null);
            } catch (IOException e) {
                continue;
            }
            if (r.status == 200) {
                RelayStore.Credentials c = r.json == null ? null
                        : RelayStore.Credentials.from(r.json, secret(r.json));
                if (c != null) return c;
                log.info("relay pairing: malformed credentials");
                throw new Ended(Ended.Why.FAILED);
            }
            String error = r.error();
            if ("slow_down".equals(error)) {
                interval += SLOW_DOWN_MS;
            } else if ("expired_token".equals(error)) {
                throw new Ended(Ended.Why.EXPIRED);
            } else if ("access_denied".equals(error)) {
                throw new Ended(Ended.Why.REFUSED);
            }
            // authorization_pending, or a server error: poll again.
        }
    }

    private static String secret(Map<String, Object> m) {
        Object s = m.get("device_secret");
        return s instanceof String ? (String) s : null;
    }

    private static Code parse(Map<String, Object> m) {
        String deviceCode = text(m.get("device_code"));
        String userCode = text(m.get("user_code"));
        String uri = text(m.get("verification_uri"));
        String complete = text(m.get("verification_uri_complete"));
        Object expires = m.get("expires_in");
        Object interval = m.get("interval");
        if (deviceCode == null || userCode == null || uri == null || complete == null) return null;
        if (!(expires instanceof Long) || (Long) expires <= 0) return null;
        long intervalS = interval instanceof Long && (Long) interval > 0 ? (Long) interval : 5;
        return new Code(userCode, uri, complete, deviceCode, Math.min((Long) expires, 3600) * 1000,
                Math.min(intervalS, 60) * 1000);
    }

    private static String text(Object o) {
        return o instanceof String && !((String) o).isEmpty() && ((String) o).length() <= MAX_TEXT ? (String) o : null;
    }

    private static String clip(String s) {
        return s.length() <= 40 ? s : s.substring(0, 40);
    }
}
