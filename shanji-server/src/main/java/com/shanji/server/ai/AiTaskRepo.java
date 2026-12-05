package com.shanji.server.ai;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AiTaskRepo extends JpaRepository<AiTaskEntity, String> {

    void deleteByCreatedAtLessThan(long cutoff);
}
