package com.shanji.server.mcp;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class McpEndpointTest {
    @Test void mcpRequiresPublicHttpsUrlWithCredentialsSeparate() {
        for (String uri : new String[]{"http://example.invalid", "https://guest@example.invalid",
            "https://example.invalid#fragment", "https://localhost", "https://127.0.0.1",
            "https://[::1]", "https://100.96.0.2"}) {
            assertThrows(IllegalArgumentException.class, () -> McpUpstreamService.assertSafeUrl(uri));
        }
    }
}
