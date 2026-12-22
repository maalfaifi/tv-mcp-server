package app.androidtv.mcpserver.core.legacy.adb;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * One ADB wire message (system/core/adb/protocol.txt): a 24-byte little-endian header (command, arg0, arg1,
 * data length, data checksum, magic = command ^ 0xffffffff) followed by the payload.
 */
public final class AdbMessage {
    public static final int CNXN = 0x4e584e43;
    public static final int AUTH = 0x48545541;
    public static final int OPEN = 0x4e45504f;
    public static final int OKAY = 0x59414b4f;
    public static final int CLSE = 0x45534c43;
    public static final int WRTE = 0x45545257;

    /** Protocol version that needs payload checksums. */
    public static final int VERSION = 0x01000000;
    /** From this version on, peers may leave data_check at 0 and must not verify it. */
    public static final int VERSION_SKIP_CHECKSUM = 0x01000001;
    /**
     * What we offer in CNXN (adbd's own MAX_PAYLOAD since Android 9, 1 MiB); the peer's answer caps it. Large
     * payloads matter for screenshots: every WRTE waits for our OKAY, so 8 MB in 256 KiB pieces is 32 round trips.
     */
    public static final int MAX_PAYLOAD = 1024 * 1024;
    /** Largest payload ever accepted from a peer (adb's own upper bound is 1 MiB). */
    public static final int MAX_PAYLOAD_LIMIT = 1024 * 1024;

    public static final int AUTH_TOKEN = 1;
    public static final int AUTH_SIGNATURE = 2;
    public static final int AUTH_RSAPUBLICKEY = 3;

    public static final int HEADER_SIZE = 24;

    public final int command;
    public final int arg0;
    public final int arg1;
    public final byte[] data;

    public AdbMessage(int command, int arg0, int arg1, byte[] data) {
        this.command = command;
        this.arg0 = arg0;
        this.arg1 = arg1;
        this.data = data == null ? new byte[0] : data;
    }

    /** Sum of the payload bytes as unsigned values (the version 0x01000000 "checksum"). */
    public static int checksum(byte[] data, int off, int len) {
        int sum = 0;
        for (int i = off; i < off + len; i++) sum += data[i] & 0xff;
        return sum;
    }

    /** Header plus payload, with the checksum always filled in (harmless for peers that skip it). */
    public byte[] encode() {
        ByteBuffer b = ByteBuffer.allocate(HEADER_SIZE + data.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(command).putInt(arg0).putInt(arg1).putInt(data.length)
                .putInt(checksum(data, 0, data.length)).putInt(~command);
        b.put(data);
        return b.array();
    }

    /**
     * Reads one message. verifyChecksum: the negotiated version needs checksums; when false a non-zero
     * data_check is still verified (some peers send it anyway), a zero one is accepted.
     */
    public static AdbMessage read(InputStream in, int maxPayload, boolean verifyChecksum) throws IOException {
        byte[] h = new byte[HEADER_SIZE];
        readFully(in, h);
        ByteBuffer b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        int command = b.getInt();
        int arg0 = b.getInt();
        int arg1 = b.getInt();
        int length = b.getInt();
        int check = b.getInt();
        int magic = b.getInt();
        if (magic != ~command) throw new IOException("bad ADB header magic");
        if (length < 0 || length > maxPayload) throw new IOException("ADB payload too large: " + (length & 0xffffffffL));
        byte[] data = new byte[length];
        readFully(in, data);
        if ((verifyChecksum || check != 0) && checksum(data, 0, length) != check) {
            throw new IOException("bad ADB payload checksum");
        }
        return new AdbMessage(command, arg0, arg1, data);
    }

    static void readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) throw new EOFException("ADB connection closed");
            off += n;
        }
    }

    /** A NUL-terminated UTF-8 string payload (service names, connection banners). */
    public static byte[] cstring(String s) {
        byte[] u = s.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[u.length + 1];
        System.arraycopy(u, 0, out, 0, u.length);
        return out;
    }

    /** Command name for logs and errors (e.g. "CNXN"). */
    public static String name(int command) {
        byte[] c = {(byte) command, (byte) (command >> 8), (byte) (command >> 16), (byte) (command >> 24)};
        for (byte x : c) if (x < 'A' || x > 'Z') return String.format("0x%08x", command);
        return new String(c, StandardCharsets.US_ASCII);
    }

    @Override
    public String toString() {
        return name(command) + "(" + arg0 + ", " + arg1 + ", " + data.length + " bytes)";
    }
}
