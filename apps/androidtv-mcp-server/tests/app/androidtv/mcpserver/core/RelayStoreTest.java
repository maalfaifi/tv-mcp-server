package app.androidtv.mcpserver.core;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;

import app.androidtv.mcpserver.core.relay.RelayStore;

public class RelayStoreTest {
    /** Reverses the bytes: enough to show the file never holds the plain secret. */
    private static final RelayStore.Cipher REVERSE = new RelayStore.Cipher() {
        @Override
        public byte[] wrap(byte[] plain) {
            byte[] r = new byte[plain.length];
            for (int i = 0; i < r.length; i++) r[i] = plain[plain.length - 1 - i];
            return r;
        }

        @Override
        public byte[] unwrap(byte[] wrapped) {
            return wrap(wrapped);
        }
    };

    private static final RelayStore.Cipher BROKEN = new RelayStore.Cipher() {
        @Override
        public byte[] wrap(byte[] plain) {
            return plain;
        }

        @Override
        public byte[] unwrap(byte[] wrapped) throws GeneralSecurityException {
            throw new GeneralSecurityException("key gone");
        }
    };

    private static File tempDir() throws Exception {
        File d = Files.createTempDirectory("tvmcp-relay").toFile();
        d.deleteOnExit();
        return d;
    }

    public void testCredentialsRoundTripWrapped() throws Exception {
        File dir = tempDir();
        RelayStore store = new RelayStore(dir, REVERSE);
        T.eq(null, store.credentials());
        store.saveCredentials(FakeRelayHttp.credentials());
        String file = new String(Files.readAllBytes(new File(dir, "relay/credentials").toPath()), StandardCharsets.UTF_8);
        T.check(!file.contains(FakeRelayHttp.SECRET), "secret stored wrapped");
        RelayStore.Credentials c = new RelayStore(dir, REVERSE).credentials();
        T.eq(FakeRelayHttp.TV_ID + "." + FakeRelayHttp.SECRET, c.bearer());
        T.eq("Living Room", c.name);
        T.eq("Sam", c.accountLabel);
        store.deleteCredentials();
        T.eq(null, store.credentials());
    }

    public void testUnreadableCredentialsAreNone() throws Exception {
        File dir = tempDir();
        new RelayStore(dir, RelayStore.Cipher.NONE).saveCredentials(FakeRelayHttp.credentials());
        T.eq(null, new RelayStore(dir, BROKEN).credentials());
        Files.write(new File(dir, "relay/credentials").toPath(), "{not json".getBytes(StandardCharsets.UTF_8));
        T.eq(null, new RelayStore(dir, RelayStore.Cipher.NONE).credentials());
    }

    public void testEnabledFlagPersists() throws Exception {
        File dir = tempDir();
        RelayStore store = new RelayStore(dir, RelayStore.Cipher.NONE);
        T.check(!store.enabled(), "off by default");
        store.setEnabled(true);
        T.check(new RelayStore(dir, RelayStore.Cipher.NONE).enabled(), "on");
        store.setEnabled(false);
        T.check(!store.enabled(), "off again");
    }

    public void testUrlOverrideWinsOverTheBuildDefault() throws Exception {
        RelayStore store = new RelayStore(tempDir(), RelayStore.Cipher.NONE);
        T.eq(null, store.url(""));
        T.eq("https://relay.example.com", store.url("https://relay.example.com/"));
        store.setUrlOverride("https://other.example.com/base/");
        T.eq("https://other.example.com/base", store.url("https://relay.example.com"));
        T.throwsA(IllegalArgumentException.class, () -> store.setUrlOverride("http://relay.example.com"));
        store.setUrlOverride(null);
        T.eq("https://relay.example.com", store.url("https://relay.example.com"));
    }

    public void testOnlyHttpsUrlsExceptLocalhost() {
        T.eq("https://r.example.com", RelayStore.checkUrl(" https://r.example.com "));
        T.eq("https://r.example.com:8443", RelayStore.checkUrl("https://r.example.com:8443"));
        T.eq("http://127.0.0.1:8787", RelayStore.checkUrl("http://127.0.0.1:8787"));
        T.eq("http://localhost:8787", RelayStore.checkUrl("http://localhost:8787/"));
        T.eq(null, RelayStore.checkUrl("http://r.example.com"));
        T.eq(null, RelayStore.checkUrl("ws://r.example.com"));
        T.eq(null, RelayStore.checkUrl("https://user:pw@r.example.com"));
        T.eq(null, RelayStore.checkUrl("https://r.example.com/?q=1"));
        T.eq(null, RelayStore.checkUrl("https://r.example.com/#f"));
        T.eq(null, RelayStore.checkUrl("https:///nohost"));
        T.eq(null, RelayStore.checkUrl("not a url"));
        T.eq(null, RelayStore.checkUrl(null));
    }
}
