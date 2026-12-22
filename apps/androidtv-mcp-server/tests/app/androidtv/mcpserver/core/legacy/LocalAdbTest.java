package app.androidtv.mcpserver.core.legacy;

import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyPair;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import app.androidtv.mcpserver.core.Log;
import app.androidtv.mcpserver.core.T;
import app.androidtv.mcpserver.core.legacy.adb.AdbConnection;
import app.androidtv.mcpserver.core.legacy.adb.AdbException;
import app.androidtv.mcpserver.core.legacy.adb.AdbKeyStore;
import app.androidtv.mcpserver.core.legacy.adb.AdbKeys;
import app.androidtv.mcpserver.core.legacy.adb.LocalAdbLink;

/** The ADB client and the lazy local link against a fake adbd on a real socket. */
public class LocalAdbTest {
    private final AtomicLong offset = new AtomicLong();
    private final LocalAdbLink.Clock clock = () -> System.currentTimeMillis() + offset.get();

    private static File tempDir() throws IOException {
        File d = Files.createTempDirectory("tvmcp-adb").toFile();
        d.deleteOnExit();
        return d;
    }

    private LocalAdbLink link(FakeAdbd adbd, File dir) {
        return new LocalAdbLink("127.0.0.1", adbd.port(), new AdbKeyStore(dir), "tvmcp@test", Log.NONE, clock);
    }

    private static void await(LocalAdbLink l, String state) throws InterruptedException {
        long end = System.currentTimeMillis() + 10_000;
        while (!state.equals(l.status().state)) {
            if (System.currentTimeMillis() > end) throw new AssertionError("never reached " + state + ", is " + l.status().state);
            Thread.sleep(5);
        }
    }

    private static String run(LocalAdb l, String service) throws IOException {
        return new String(l.run(service, 3000, 1 << 20), StandardCharsets.UTF_8);
    }

    public void testFirstConnectAsksOnceThenReconnectsWithTheSameKey() throws Exception {
        File dir = tempDir();
        try (FakeAdbd adbd = new FakeAdbd()) {
            LocalAdbLink l = link(adbd, dir);
            T.eq(LocalAdb.UNAVAILABLE, l.status().state);
            l.connectInBackground();
            await(l, LocalAdb.WAITING_FOR_USER);
            // Polling while the prompt is up never starts another AUTH attempt.
            for (int i = 0; i < 20; i++) l.connectInBackground();
            T.throwsA(LocalAdb.NotConnected.class, () -> l.run("shell:echo x", 1000, 100));
            Thread.sleep(200);
            T.check(adbd.connections.get() <= 2, "at most one silent probe per interval");
            T.eq(1, adbd.prompts.get());
            String line = adbd.publicKeysReceived.get(0);
            KeyPair stored = new AdbKeyStore(dir).load();
            T.eq(AdbKeys.publicKeyLine((RSAPublicKey) stored.getPublic(), "tvmcp@test") + "\0", line);

            adbd.answer = true;
            await(l, LocalAdb.CONNECTED);
            T.eq("hi\n", run(l, "shell:echo hi"));

            adbd.dropAll(); // adbd restarts: the next run reconnects silently
            await(l, LocalAdb.UNAVAILABLE);
            int before = adbd.connections.get();
            T.eq("again\n", run(l, "shell:echo again"));
            T.eq(1, adbd.prompts.get());
            T.eq(before + 1, adbd.connections.get());

            // A server restart loads the same key: no prompt.
            l.close();
            LocalAdbLink l2 = link(adbd, dir);
            T.eq("third\n", run(l2, "shell:echo third"));
            T.eq(1, adbd.prompts.get());
            l2.close();
        }
    }

    public void testAllowNoticedByASilentProbeWhenAdbdNeverAnswersTheWaitingConnection() throws Exception {
        try (FakeAdbd adbd = new FakeAdbd()) {
            adbd.silentAfterAllow = true;
            LocalAdbLink l = link(adbd, tempDir());
            l.connectInBackground();
            await(l, LocalAdb.WAITING_FOR_USER);
            // Probes while the user has not answered: signature only, so no second prompt.
            l.connectInBackground();
            long end = System.currentTimeMillis() + 5000;
            while (adbd.connections.get() < 2 && System.currentTimeMillis() < end) Thread.sleep(5);
            Thread.sleep(100);
            T.eq(LocalAdb.WAITING_FOR_USER, l.status().state);
            T.eq(1, adbd.prompts.get());
            adbd.answer = true;
            while (adbd.authorized.isEmpty()) Thread.sleep(5);
            Thread.sleep(100); // let an earlier probe finish
            offset.addAndGet(6000); // next probe interval
            l.connectInBackground();
            await(l, LocalAdb.CONNECTED);
            T.eq("ok\n", run(l, "shell:echo ok"));
            T.eq(1, adbd.prompts.get());
            l.close();
        }
    }

    public void testDeniedPromptIsUnauthorizedAndBacksOff() throws Exception {
        try (FakeAdbd adbd = new FakeAdbd()) {
            adbd.answer = false;
            LocalAdbLink l = link(adbd, tempDir());
            l.connectInBackground();
            await(l, LocalAdb.UNAUTHORIZED);
            T.contains(l.status().reason, "without allowing");
            for (int i = 0; i < 10; i++) l.connectInBackground();
            T.eq(1, adbd.connections.get());
            offset.addAndGet(61_000);
            adbd.answer = true;
            l.connectInBackground();
            await(l, LocalAdb.CONNECTED);
            T.eq(2, adbd.connections.get());
            T.eq(2, adbd.prompts.get());
            l.close();
        }
    }

    public void testClosedPortIsUnavailable() throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        LocalAdbLink l = new LocalAdbLink("127.0.0.1", port, new AdbKeyStore(tempDir()), "tvmcp@test", Log.NONE, clock);
        LocalAdb.NotConnected e = T.throwsA(LocalAdb.NotConnected.class, () -> l.run("shell:echo x", 1000, 100));
        T.eq(LocalAdb.UNAVAILABLE, e.status.state);
        T.contains(e.status.reason, "network debugging is off");
    }

    public void testStreams() throws Exception {
        try (FakeAdbd adbd = new FakeAdbd()) {
            File dir = tempDir();
            adbd.authorize((RSAPublicKey) new AdbKeyStore(dir).load().getPublic());
            LocalAdbLink l = link(adbd, dir);
            // Flow-controlled output in 4 KiB chunks.
            byte[] big = l.run("exec:big", 3000, 1 << 20);
            T.eq(FakeAdbd.BIG, big.length);
            for (int i = 0; i < big.length; i++) if (big[i] != (byte) i) throw new AssertionError("byte " + i);
            T.check(T.throwsA(AdbException.class, () -> l.run("exec:big", 3000, 1000)).getMessage().contains("too large"), "cap");
            AdbException refused = T.throwsA(AdbException.class, () -> l.run("nope:", 3000, 100));
            T.check(!refused.started, "refused service never started");
            AdbException hang = T.throwsA(AdbException.class, () -> l.run("shell:hang", 200, 100));
            T.check(hang.started && hang.timedOut, "timeout after start");
            // Many concurrent streams on one connection.
            List<Thread> threads = new ArrayList<>();
            final List<String> results = java.util.Collections.synchronizedList(new ArrayList<>());
            for (int i = 0; i < 16; i++) {
                final int n = i;
                Thread t = new Thread(() -> {
                    try {
                        results.add(run(l, "shell:echo " + n));
                    } catch (IOException e) {
                        results.add("error " + e);
                    }
                });
                threads.add(t);
                t.start();
            }
            for (Thread t : threads) t.join(10_000);
            T.eq(16, results.size());
            for (int i = 0; i < 16; i++) T.check(results.contains(i + "\n"), "result " + i + " in " + results);
            T.eq(1, adbd.connections.get());
            // An interactive stream: writes are chunked to the peer's max payload and wait for OKAY.
            AdbConnection.Stream s = l.openStream("cat:", 2000);
            byte[] data = new byte[10_000];
            Arrays.fill(data, (byte) 'z');
            long deadline = System.nanoTime() + 3_000_000_000L;
            s.write(data, deadline);
            byte[] back = new byte[10_000];
            int got = 0;
            while (got < back.length) got += s.read(back, got, back.length - got, deadline);
            T.check(Arrays.equals(data, back), "echoed");
            s.close();
            l.close();
            T.eq(LocalAdb.UNAVAILABLE, l.status().state);
        }
    }

    public void testKeyStoreKeepsOneKey() throws Exception {
        File dir = tempDir();
        T.check(!new AdbKeyStore(dir).exists(), "no key yet");
        KeyPair a = new AdbKeyStore(dir).load();
        KeyPair b = new AdbKeyStore(dir).load();
        T.check(Arrays.equals(a.getPrivate().getEncoded(), b.getPrivate().getEncoded()), "same key after reload");
        T.check(new File(dir, "adb").listFiles().length == 2, "two files, no leftovers");
        Files.write(new File(dir, "adb/adbkey.x509").toPath(), new byte[] {1, 2, 3});
        KeyPair c = new AdbKeyStore(dir).load();
        T.check(!Arrays.equals(a.getPublic().getEncoded(), c.getPublic().getEncoded()), "corrupt pair replaced");
    }
}
