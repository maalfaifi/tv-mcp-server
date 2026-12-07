package app.androidtv.mcpserver.core;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.Base64;

public class SecretsTest {
    private static File tempDir() throws Exception {
        File d = Files.createTempDirectory("tvmcp-secrets").toFile();
        d.deleteOnExit();
        return d;
    }

    public void testNewTokenShape() {
        String t = Secrets.newToken(new SecureRandom());
        T.eq(43, t.length());
        T.check(t.matches("[A-Za-z0-9_-]{43}"), "base64url without padding: " + t);
        T.eq(32, Base64.getUrlDecoder().decode(t).length);
        T.check(!t.equals(Secrets.newToken(new SecureRandom())), "random");
    }

    public void testTokenIsCreatedOnceAndReused() throws Exception {
        File dir = tempDir();
        String first = Secrets.token(dir);
        T.eq(first, Secrets.token(dir));
        T.eq(first, new String(Files.readAllBytes(new File(dir, Secrets.TOKEN_FILE).toPath()), StandardCharsets.UTF_8));
        String second = Secrets.regenerateToken(dir);
        T.check(!first.equals(second), "regenerated");
        T.eq(second, Secrets.token(dir));
    }

    public void testCorruptTokenIsReplaced() throws Exception {
        File dir = tempDir();
        Files.write(new File(dir, Secrets.TOKEN_FILE).toPath(), "short".getBytes(StandardCharsets.UTF_8));
        String t = Secrets.token(dir);
        T.eq(43, t.length());
    }

    public void testDeviceIdIsStable() throws Exception {
        File dir = tempDir();
        String id = Secrets.deviceId(dir);
        T.check(id.matches("[0-9a-f-]{36}"), id);
        T.eq(id, Secrets.deviceId(dir));
    }

    public void testClaudeCommand() {
        T.eq("claude mcp add --transport http tv http://192.168.8.102:8765/mcp --header \"Authorization: Bearer abc\"",
                Pairing.claudeCommand("192.168.8.102", 8765, "abc"));
    }
}
