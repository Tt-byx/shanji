package com.shanji.server.auth;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AuthProtectionTest {
    @Test void disabledRegistrationStopsBeforeAnyDatabaseAction() throws Exception {
        var controller = new AuthController(null, null, null);
        var enabled = AuthController.class.getDeclaredField("registrationEnabled");
        enabled.setAccessible(true);
        enabled.setBoolean(controller, false);
        var failure = assertThrows(com.shanji.server.common.BizException.class, () -> controller.register(null, null));
        assertEquals(403, failure.getStatus().value());
    }

    @Test void registrationAndLoginHaveIndependentWindows() {
        AuthRateLimit limit = new AuthRateLimit();
        for (int i = 0; i < 12; i++) assertTrue(limit.allow("a", false, 100));
        assertFalse(limit.allow("a", false, 60099));
        assertTrue(limit.allow("a", false, 60100));
        assertTrue(limit.allow("b", false, 60100));
        for (int i = 0; i < 8; i++) assertTrue(limit.allow("a", true, 60100));
        assertFalse(limit.allow("a", true, 60100));
        assertTrue(limit.allow("a", true, 660100));
    }

    @Test void onlyLocalProxyCanSupplyClientAddress() {
        assertEquals("192.0.2.4", AuthRateLimit.source("192.0.2.4", "192.0.2.10"));
        assertEquals("192.0.2.10", AuthRateLimit.source("127.0.0.1", "192.0.2.10"));
        assertEquals("::1", AuthRateLimit.source("::1", "not-an-address"));
        assertEquals("::1", AuthRateLimit.source("::1", null));
    }

    @Test void credentialsAreExcludedFromDiagnosticRepresentations() {
        var request = new AuthDtos.AuthRequest("demo", "test-password", "account", "test-code");
        var response = new AuthDtos.AuthResponse("test-bearer", 123L, "demo");
        assertFalse(request.toString().contains("test-password"));
        assertFalse(request.toString().contains("test-code"));
        assertFalse(response.toString().contains("test-bearer"));
    }
}
