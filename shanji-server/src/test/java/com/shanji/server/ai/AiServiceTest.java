package com.shanji.server.ai;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import static org.junit.jupiter.api.Assertions.*;

class AiServiceTest {
    @Test void explainsProviderBillingFailure() {
        var error = AiService.upstreamError(402, "test");
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatus());
        assertTrue(error.getMsg().contains("服务商账户余额"));
    }

    @Test void preservesAuthThrottlingAndGatewayStatus() {
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, AiService.upstreamError(401, "test").getStatus());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, AiService.upstreamError(429, "test").getStatus());
        assertEquals(HttpStatus.BAD_GATEWAY, AiService.upstreamError(500, "test").getStatus());
    }
}
