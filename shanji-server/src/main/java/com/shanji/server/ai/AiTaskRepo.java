package com.shanji.server.ai;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AiTaskRepo extends JpaRepository<AiTaskEntity, String> {

    @org.springframework.transaction.annotation.Transactional
    void deleteByCreatedAtLessThan(long cutoff);

    java.util.Optional<AiTaskEntity> findByIdAndUserIdAndCreatedAtGreaterThanEqual(
        String id, Long userId, long createdAt);
}
