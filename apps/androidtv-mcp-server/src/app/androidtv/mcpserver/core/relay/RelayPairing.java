package app.androidtv.mcpserver.core.relay;

import java.io.IOException;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import app.androidtv.mcpserver.core.Json;
import app.androidtv.mcpserver.core.Log;

/**
 * The TV side of the device grant (protocol/relay.md section 1, RFC 8628): {@code /tv/init} for a code, shown to
 * the owner, then {@code /tv/token} every {@code interval} s ({@code slow_down} adds 5 s) until approved; an
 * expired code starts over while the code is on screen, else pairing ends (a TV left on it must not poll the relay
 * forever); a refusal stops. Network errors retry: {@code /tv/init} with backoff up to 60 s, polls at the next
 * interval.
 */
public final class RelayPairing {
    static final long SLOW_DOWN_MS = 5000;
    static final long INIT_RETRY_MIN_MS = 5000;
    static final long INIT_RETRY_MAX_MS = 60_000;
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

    /** The owner refused the pairing on the phone ({@code access_denied}). */
    public static final class Denied extends Exception {
        private static final long serialVersionUID = 1L;

        Denied() {
            super("pairing refused");
        }
    }

    private final RelayHttp http;
    private final Map<String, Object> device;
    private final Consumer<Code> onCode;
    private final BooleanSupplier showing;
    private final Sleeper sleeper;
    private final LongSupplier clockMs;
    private final Log log;

    /**
     * {@code device}: the {@code /tv/init} body (model, contract, server); {@code showing}: whether the code is on
     * screen, asked when one expires.
     */
    public RelayPairing(RelayHttp http, Map<String, Object> device, Consumer<Code> onCode, BooleanSupplier showing,
            Sleeper sleeper, LongSupplier clockMs, Log log) {
        this.http = http;
        this.device = device;
        this.onCode = onCode;
        this.showing = showing;
        this.sleeper = sleeper;
        this.clockMs = clockMs;
        this.log = log;
    }

    /** Pairs and returns the credentials (not yet stored); null when a code expired off screen. */
    public RelayStore.Credentials run() throws InterruptedException, Denied {
        while (true) {
            Code code = init();
            onCode.accept(code);
            RelayStore.Credentials c = poll(code);
            if (c != null) return c;
            if (!showing.getAsBoolean()) {
                log.info("relay pairing: the code expired off screen, stopping");
                return null;
            }
        }
    }

    private Code init() throws InterruptedException {
        long retry = INIT_RETRY_MIN_MS;
        while (true) {
            String why;
            try {
                RelayHttp.Response r = http.post("/tv/init", device, null);
                Code code = r.status == 200 && r.json != null ? parse(r.json) : null;
                if (code != null) return code;
                why = "HTTP " + r.status + (r.error() == null ? "" : " " + clip(r.error()));
            } catch (IOException e) {
                why = e.getClass().getSimpleName();
            }
            log.info("relay pairing: no code (" + why + "), retrying in " + retry / 1000 + " s");
            sleeper.sleep(retry);
            retry = Math.min(retry * 2, INIT_RETRY_MAX_MS);
        }
    }

    /** Polls until approved (credentials) or the code expired (null). */
    private RelayStore.Credentials poll(Code code) throws InterruptedException, Denied {
        long expiresAt = clockMs.getAsLong() + code.expiresInMs;
        long interval = code.intervalMs;
        while (true) {
            sleeper.sleep(interval);
            if (clockMs.getAsLong() >= expiresAt) return null;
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
                log.info("relay pairing: malformed credentials, starting over");
                return null;
            }
            String error = r.error();
            if ("slow_down".equals(error)) {
                interval += SLOW_DOWN_MS;
            } else if ("expired_token".equals(error)) {
                return null;
            } else if ("access_denied".equals(error)) {
                throw new Denied();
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
