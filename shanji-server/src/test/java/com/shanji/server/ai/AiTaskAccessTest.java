package com.shanji.server.ai;

import java.lang.reflect.Proxy;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AiTaskAccessTest {
    private static final String ID = "a".repeat(32);
    @Test void cachedTasksRequireMatchingOwnerAndFreshness() {
        var t = new AiTaskService.StreamTask(ID, 19L, 12L);
        assertFalse(t.visibleTo(null, 15L));
        assertFalse(t.visibleTo(20L, 16L));
        assertTrue(t.visibleTo(19L, 15L));
        assertFalse(t.visibleTo(19L, 8L * 86_400_000));
        var guest = new AiTaskService.StreamTask(ID, null, 12L);
        assertTrue(guest.visibleTo(null, 15L));
        assertFalse(guest.visibleTo(1L, 15L));
    }

    @Test void restoredContentChecksOwnerBeforeMarkingInterrupted() {
        var entity = AiTaskEntity.builder().id(ID).userId(19L).content("test").done(0)
            .createdAt(System.currentTimeMillis()).build();
        var saves = new AtomicInteger();
        AiTaskRepo repo = (AiTaskRepo) Proxy.newProxyInstance(AiTaskRepo.class.getClassLoader(),
            new Class<?>[] {AiTaskRepo.class}, (proxy, method, args) -> switch (method.getName()) {
                case "findByIdAndUserIdAndCreatedAtGreaterThanEqual" -> Optional.of(entity);
                case "save" -> { saves.incrementAndGet(); yield entity; }
                case "deleteByCreatedAtLessThan" -> null;
                default -> throw new AssertionError(method.getName());
            });
        var service = new AiTaskService(null, repo);
        assertNull(service.get(ID, 20L));
        assertNull(service.get(ID, null));
        assertEquals(0, saves.get());
        var task = service.get(ID, 19L);
        assertNotNull(task);
        assertTrue(task.done);
        assertEquals(1, saves.get());
    }
}
