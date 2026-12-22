package app.androidtv.mcpserver.core.legacy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

/** A local ADB link for tests: a settable state, a log of the services run, and scripted outputs. */
public final class FakeLocalAdb implements LocalAdb {
    public volatile Status status = new Status(CONNECTED, "connected to 127.0.0.1:5555");
    /** Services run, except read-only dumpsys reads (kept in {@link #reads}). */
    public final List<String> ran = Collections.synchronizedList(new ArrayList<>());
    public final List<String> reads = Collections.synchronizedList(new ArrayList<>());
    public int connectCalls;
    /** Output per service; default empty. May throw an AdbException via {@link #failure}. */
    public Function<String, byte[]> output = s -> new byte[0];
    public IOException failure;

    @Override
    public Status status() {
        return status;
    }

    @Override
    public synchronized void connectInBackground() {
        connectCalls++;
    }

    @Override
    public byte[] run(String service, long timeoutMs, int maxBytes) throws IOException {
        if (!status.connected()) throw new NotConnected(status);
        if (service.startsWith("exec:dumpsys ")) {
            reads.add(service);
            return output.apply(service);
        }
        ran.add(service);
        if (failure != null) throw failure;
        return output.apply(service);
    }

    /** Opens a pipe served by pipeHandler (null: the service is refused). */
    public Function<String, FakePipe> pipes = s -> null;

    @Override
    public Pipe open(String service, long timeoutMs) throws IOException {
        if (!status.connected()) throw new NotConnected(status);
        ran.add(service);
        FakePipe p = pipes.apply(service);
        if (p == null) throw new app.androidtv.mcpserver.core.legacy.adb.AdbException("refused", false, false);
        return p;
    }

    /** A scripted pipe: what the helper prints first, and its answer to each written line. */
    public static final class FakePipe implements Pipe {
        final StringBuilder toRead = new StringBuilder();
        public final List<String> written = new ArrayList<>();
        public Function<String, String> reply = line -> "ok\n";
        boolean closed;

        public FakePipe(String greeting) {
            toRead.append(greeting);
        }

        @Override
        public synchronized void write(byte[] data, long timeoutMs) throws IOException {
            if (closed) throw new app.androidtv.mcpserver.core.legacy.adb.AdbException("closed", true, false);
            String line = new String(data, StandardCharsets.UTF_8);
            written.add(line.trim());
            String r = reply.apply(line.trim());
            if (r == null) closed = true;
            else toRead.append(r);
        }

        @Override
        public synchronized int read(byte[] b, int off, int len, long timeoutMs) throws IOException {
            if (toRead.length() == 0) {
                if (closed) return -1;
                throw new app.androidtv.mcpserver.core.legacy.adb.AdbException("timed out", true, true);
            }
            byte[] d = toRead.toString().getBytes(StandardCharsets.UTF_8);
            int n = Math.min(len, d.length);
            System.arraycopy(d, 0, b, off, n);
            toRead.delete(0, n);
            return n;
        }

        @Override
        public synchronized boolean isClosed() {
            return closed;
        }

        @Override
        public synchronized void close() {
            closed = true;
        }
    }

    public String last() {
        return ran.isEmpty() ? null : ran.get(ran.size() - 1);
    }

    public static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
