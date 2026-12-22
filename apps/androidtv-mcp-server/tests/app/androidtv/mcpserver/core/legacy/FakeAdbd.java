package app.androidtv.mcpserver.core.legacy;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import app.androidtv.mcpserver.core.legacy.adb.AdbKeys;
import app.androidtv.mcpserver.core.legacy.adb.AdbMessage;

/**
 * A small adbd for tests: CNXN/AUTH (signature against the "authorized" public keys, else RSAPUBLICKEY and a
 * prompt the test answers), then services: "shell:echo X", "exec:big" (flow-controlled chunks), "shell:hang",
 * "cat:" (echoes what the client writes), anything else refused.
 */
final class FakeAdbd implements AutoCloseable {
    final ServerSocket server;
    final List<byte[]> authorized = new CopyOnWriteArrayList<>(); // encoded mincrypt structs
    final List<String> publicKeysReceived = new CopyOnWriteArrayList<>();
    final List<String> services = Collections.synchronizedList(new ArrayList<>());
    final AtomicInteger connections = new AtomicInteger();
    final AtomicInteger prompts = new AtomicInteger();
    /** null = no answer yet; true = allow (and remember); false = deny (close). */
    volatile Boolean answer;
    /** Like the MiTV's adbd: after "Allow", never send CNXN on the connection that asked. */
    volatile boolean silentAfterAllow;
    int maxPayload = 4096;
    int version = AdbMessage.VERSION;
    static final int BIG = 20_000;
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();
    private volatile boolean closed;

    FakeAdbd() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread t = new Thread(this::acceptLoop, "fake-adbd");
        t.setDaemon(true);
        t.start();
    }

    int port() {
        return server.getLocalPort();
    }

    void authorize(RSAPublicKey key) {
        authorized.add(AdbKeys.encodePublicKey(key));
    }

    /** Drops every client connection (like adbd restarting). */
    void dropAll() throws IOException {
        for (Socket s : sockets) s.close();
    }

    @Override
    public void close() throws IOException {
        closed = true;
        server.close();
        dropAll();
    }

    private void acceptLoop() {
        while (!closed) {
            try {
                Socket s = server.accept();
                sockets.add(s);
                connections.incrementAndGet();
                Thread t = new Thread(() -> serve(s), "fake-adbd-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                return;
            }
        }
    }

    private final class Conn {
        final InputStream in;
        final OutputStream out;
        final ArrayDeque<AdbMessage> stash = new ArrayDeque<>();

        Conn(Socket s) throws IOException {
            in = new BufferedInputStream(s.getInputStream());
            out = s.getOutputStream();
        }

        void send(int cmd, int a0, int a1, byte[] data) throws IOException {
            out.write(new AdbMessage(cmd, a0, a1, data).encode());
            out.flush();
        }

        AdbMessage next() throws IOException {
            AdbMessage m = stash.poll();
            return m != null ? m : AdbMessage.read(in, 1 << 20, true);
        }

        /** Waits for the client's OKAY on stream remote (false if it closed the stream), stashing the rest. */
        boolean awaitOkay(int remote) throws IOException {
            while (true) {
                AdbMessage m = AdbMessage.read(in, 1 << 20, true);
                if (m.command == AdbMessage.OKAY && m.arg1 == remote) return true;
                if (m.command == AdbMessage.CLSE && m.arg1 == remote) return false;
                stash.add(m);
            }
        }
    }

    private void serve(Socket s) {
        try {
            Conn c = new Conn(s);
            AdbMessage cnxn = c.next();
            if (cnxn.command != AdbMessage.CNXN) return;
            SecureRandom r = new SecureRandom();
            boolean ok = false;
            byte[] token = new byte[20];
            r.nextBytes(token);
            c.send(AdbMessage.AUTH, AdbMessage.AUTH_TOKEN, 0, token);
            while (!ok) {
                AdbMessage a = c.next();
                if (a.command != AdbMessage.AUTH) return;
                if (a.arg0 == AdbMessage.AUTH_SIGNATURE) {
                    ok = verify(token, a.data);
                    if (!ok) {
                        r.nextBytes(token);
                        c.send(AdbMessage.AUTH, AdbMessage.AUTH_TOKEN, 0, token);
                    }
                } else if (a.arg0 == AdbMessage.AUTH_RSAPUBLICKEY) {
                    String line = new String(a.data, StandardCharsets.UTF_8);
                    publicKeysReceived.add(line);
                    prompts.incrementAndGet();
                    while (answer == null) Thread.sleep(5);
                    if (!answer) {
                        s.close();
                        return;
                    }
                    authorized.add(Base64.getDecoder().decode(line.substring(0, line.indexOf(' '))));
                    if (silentAfterAllow) {
                        while (!s.isClosed()) Thread.sleep(5);
                        return;
                    }
                    ok = true;
                }
            }
            c.send(AdbMessage.CNXN, version, maxPayload, AdbMessage.cstring("device::ro.product.name=fake;features=shell_v2"));
            int nextRemote = 100;
            while (true) {
                AdbMessage m = c.next();
                if (m.command != AdbMessage.OPEN) {
                    if (m.command == AdbMessage.WRTE) { // only "cat:" streams write: echo and acknowledge
                        c.send(AdbMessage.OKAY, m.arg1, m.arg0, null);
                        c.send(AdbMessage.WRTE, m.arg1, m.arg0, m.data);
                        c.awaitOkay(m.arg1);
                    }
                    continue;
                }
                String service = new String(m.data, StandardCharsets.UTF_8).replace("\0", "");
                services.add(service);
                int local = m.arg0;
                int remote = nextRemote++;
                if (service.startsWith("shell:echo ")) {
                    c.send(AdbMessage.OKAY, remote, local, null);
                    c.send(AdbMessage.WRTE, remote, local, (service.substring(11) + "\n").getBytes(StandardCharsets.UTF_8));
                    c.awaitOkay(remote);
                    c.send(AdbMessage.CLSE, remote, local, null);
                } else if (service.equals("exec:big")) {
                    c.send(AdbMessage.OKAY, remote, local, null);
                    for (int off = 0; off < BIG; off += maxPayload) {
                        int n = Math.min(maxPayload, BIG - off);
                        byte[] chunk = new byte[n];
                        for (int i = 0; i < n; i++) chunk[i] = (byte) (off + i);
                        c.send(AdbMessage.WRTE, remote, local, chunk);
                        if (!c.awaitOkay(remote)) break;
                    }
                    c.send(AdbMessage.CLSE, remote, local, null);
                } else if (service.equals("shell:hang") || service.equals("cat:")) {
                    c.send(AdbMessage.OKAY, remote, local, null);
                } else {
                    c.send(AdbMessage.CLSE, 0, local, null);
                }
            }
        } catch (IOException | InterruptedException e) {
            // client went away
        } finally {
            try {
                s.close();
            } catch (IOException ignored) {
                // done
            }
        }
    }

    private boolean verify(byte[] token, byte[] sig) {
        for (Iterator<byte[]> it = authorized.iterator(); it.hasNext();) {
            RSAPublicKey key = decode(it.next());
            try {
                byte[] di = new byte[35];
                System.arraycopy(new byte[] {0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00,
                        0x04, 0x14}, 0, di, 0, 15);
                System.arraycopy(token, 0, di, 15, 20);
                Signature v = Signature.getInstance("NONEwithRSA");
                v.initVerify(key);
                v.update(di);
                if (v.verify(sig)) return true;
            } catch (Exception e) {
                // try the next key
            }
        }
        return false;
    }

    /** mincrypt struct back to a Java key (what adbd does with adb_keys). */
    static RSAPublicKey decode(byte[] enc) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(enc).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int words = b.getInt();
        b.getInt();
        java.math.BigInteger n = java.math.BigInteger.ZERO;
        for (int i = 0; i < words; i++) {
            n = n.or(java.math.BigInteger.valueOf(b.getInt() & 0xffffffffL).shiftLeft(32 * i));
        }
        b.position(b.position() + 4 * words);
        java.math.BigInteger e = java.math.BigInteger.valueOf(b.getInt());
        try {
            return (RSAPublicKey) java.security.KeyFactory.getInstance("RSA")
                    .generatePublic(new java.security.spec.RSAPublicKeySpec(n, e));
        } catch (Exception x) {
            throw new IllegalStateException(x);
        }
    }
}
