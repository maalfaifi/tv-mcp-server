package app.tvpilot.daemon.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

/** A local ADB link for tests: a settable state, a log of the services run, and scripted outputs. */
final class FakeLocalAdb implements LocalAdb {
    volatile Status status = new Status(CONNECTED, "connected to 127.0.0.1:5555");
    final List<String> ran = Collections.synchronizedList(new ArrayList<>());
    int connectCalls;
    /** Output per service; default empty. May throw an AdbException via {@link #failure}. */
    Function<String, byte[]> output = s -> new byte[0];
    IOException failure;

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
        ran.add(service);
        if (failure != null) throw failure;
        return output.apply(service);
    }

    String last() {
        return ran.isEmpty() ? null : ran.get(ran.size() - 1);
    }

    static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
