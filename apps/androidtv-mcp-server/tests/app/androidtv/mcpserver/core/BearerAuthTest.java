package app.androidtv.mcpserver.core;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

public class BearerAuthTest {
    private final BearerAuth auth = new BearerAuth(() -> "abc123");

    public void testAcceptsExactToken() {
        T.check(auth.accepts(Collections.singletonList("Bearer abc123")), "exact");
        T.check(auth.accepts(Collections.singletonList("bearer abc123")), "scheme is case-insensitive");
        T.check(auth.accepts(Collections.singletonList("  Bearer   abc123  ")), "extra spaces");
    }

    public void testRejects() {
        T.check(!auth.accepts(Collections.<String>emptyList()), "missing");
        T.check(!auth.accepts(Collections.singletonList("Bearer abc124")), "wrong");
        T.check(!auth.accepts(Collections.singletonList("Bearer abc12")), "prefix");
        T.check(!auth.accepts(Collections.singletonList("Bearer abc1234")), "longer");
        T.check(!auth.accepts(Collections.singletonList("Bearer ABC123")), "token is case-sensitive");
        T.check(!auth.accepts(Collections.singletonList("Basic abc123")), "other scheme");
        T.check(!auth.accepts(Collections.singletonList("abc123")), "no scheme");
        T.check(!auth.accepts(Collections.singletonList("Bearer")), "no token");
        T.check(!auth.accepts(Collections.singletonList("Bearer abc123 x")), "two tokens");
        T.check(!auth.accepts(Arrays.asList("Bearer abc123", "Bearer abc123")), "duplicate header");
    }

    public void testRejectsEverythingWithoutAToken() {
        BearerAuth none = new BearerAuth(() -> null);
        T.check(!none.accepts(Collections.singletonList("Bearer ")), "null token");
        BearerAuth empty = new BearerAuth(() -> "");
        T.check(!empty.accepts(Collections.singletonList("Bearer ")), "empty token");
    }

    public void testConstantTimeEquals() {
        byte[] a = "same".getBytes(StandardCharsets.UTF_8);
        T.check(BearerAuth.constantTimeEquals(a, "same".getBytes(StandardCharsets.UTF_8)), "equal");
        T.check(!BearerAuth.constantTimeEquals(a, "samf".getBytes(StandardCharsets.UTF_8)), "last byte");
        T.check(!BearerAuth.constantTimeEquals(new byte[0], a), "empty vs non-empty");
        T.check(!BearerAuth.constantTimeEquals(a, new byte[0]), "non-empty vs empty");
        T.check(BearerAuth.constantTimeEquals(new byte[0], new byte[0]), "both empty");
    }
}
