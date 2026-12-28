package com.shanji.server.config;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PublicServiceConfigTest {
    @Test void rejectInsecureProviderAndPreventRealKeyUseInLoopbackFixture() {
        assertTrue(PublicServiceConfig.validEndpoint("https://provider.invalid/api/v4", "secret"));
        for (String url : new String[]{"https://name@provider.invalid", "http://provider.invalid",
            "https://provider.invalid?q", "https://provider.invalid/#fragment", "http://127.0.0.1:18081/v4"}) {
            assertFalse(PublicServiceConfig.validEndpoint(url, "secret"));
        }
        assertTrue(PublicServiceConfig.validEndpoint("http://127.0.0.1:18081/v4", "local-fixture-only"));
    }

    @Test void invalidSettingsFailBeforeDatabaseUse() {
        var cfg = new PublicServiceConfig();
        assertThrows(IllegalStateException.class, () -> cfg.publicMigrations(false, "https://model.invalid", "", 5));
        assertThrows(IllegalStateException.class, () -> cfg.publicMigrations(true, "https://model.invalid", "", 0));
        assertThrows(IllegalStateException.class, () -> cfg.publicMigrations(true, "https://model.invalid", "", 1001));
    }
}
