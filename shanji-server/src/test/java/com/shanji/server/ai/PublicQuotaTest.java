package com.shanji.server.ai;

import com.shanji.server.common.BizException;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.PostMapping;
import static org.junit.jupiter.api.Assertions.*;

class PublicQuotaTest {
    @Test void dayResetsAtMidnightInShanghaiEvenWhenHostRunsUtc() {
        long last = Instant.parse("2026-12-31T15:59:59.999Z").toEpochMilli();
        var day = PublicQuota.day(last);
        assertEquals(last + 1, day.end());
        assertEquals(day.end(), PublicQuota.day(last + 1).start());
        assertEquals(86_400_000L, day.end() - day.start());
    }

    @Test void requestIdsAreCanonicalAndBounded() {
        String id = UUID.randomUUID().toString();
        assertEquals(id, PublicQuota.requestKey(id.toUpperCase()));
        assertNotEquals(PublicQuota.requestKey(null), PublicQuota.requestKey(null));
        for (String invalid : new String[]{"", "a", "1-1-1-1-1", "b".repeat(500)}) {
            assertThrows(BizException.class, () -> PublicQuota.requestKey(invalid));
        }
    }

    @Test void privateProfileRemainsUnmeteredAndSupportsGuests() {
        var meter = new GenerationMeter(Optional.empty(), null);
        assertEquals("ok", meter.sync(null, () -> "ok"));
        String id = meter.submit(null, refund -> { refund.run(); return "id"; });
        assertEquals("id", id);
    }

    @Test void feedbackIsRedactedAndQuotaHasDistinctErrorCode() {
        assertFalse(new PublicAiController.Feedback("private").toString().contains("private"));
        var ctl = new AiController(null, null, null, null, null);
        var err = ctl.handleBiz(new PublicQuota.Exhausted());
        assertEquals(429, err.getStatusCode().value());
        assertEquals("AI_QUOTA", err.getBody().getErrorCode());
    }

    @Test void allGenerationRoutesRefuseAnonymousPublicCallsBeforeProviderAccess() throws Exception {
        var quota = new PublicQuota(null);
        var meter = new GenerationMeter(Optional.of(quota), null);
        var ctl = new AiController(meter, null, null, null, null);
        var covered = new java.util.HashSet<String>();
        for (var method : AiController.class.getDeclaredMethods()) {
            var mapping = method.getAnnotation(PostMapping.class);
            if (mapping == null || method.getName().equals("resetTool")) continue;
            var failure = assertThrows(java.lang.reflect.InvocationTargetException.class,
                () -> method.invoke(ctl, new Object[method.getParameterCount()]));
            assertEquals(401, assertInstanceOf(BizException.class, failure.getCause()).getStatus().value());
            covered.add(mapping.value()[0]);
        }
        assertEquals(Set.of("/parse","/chat","/vision","/insight","/chat/task","/subscribe-scan",
            "/duplicate-scan","/classify-batch","/search-plan"), covered);
    }
}
