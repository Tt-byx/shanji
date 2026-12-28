package com.shanji.server.auth;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PublicIdentityTest {
    private static void set(JwtService service, String name, Object value) throws ReflectiveOperationException {
        var field = JwtService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(service, value);
    }

    @Test void publicTokenRemainsBoundToAccountAfterSameNameRegistration() throws Exception {
        var jwt = new JwtService();
        set(jwt, "secret", UUID.randomUUID().toString());
        set(jwt, "kid", "test-key");
        set(jwt, "expireDays", 7L);
        jwt.guardSecret();
        for (long uid : new long[]{1L, 5_000_000_001L}) {
            var identity = jwt.parse(jwt.issue("owner", uid));
            assertNotNull(identity);
            assertEquals("owner", identity.username());
            assertTrue(JwtAuthFilter.matchesAccount(identity, uid, true));
            assertFalse(JwtAuthFilter.matchesAccount(identity, uid + 1, true));
            assertFalse(JwtAuthFilter.matchesAccount(identity, uid + 1, false));
        }
    }

    @Test void onlyPrivateProfileAcceptsLegacySessions() {
        var identity = new JwtService.Identity("legacy", null);
        assertFalse(JwtAuthFilter.matchesAccount(identity, 1L, true));
        assertTrue(JwtAuthFilter.matchesAccount(identity, 1L, false));
    }

    @Test void personalAuthInputIsNeverPrinted() {
        assertFalse(new PublicAccountController.Confirmation("password").toString().contains("password"));
    }
}
