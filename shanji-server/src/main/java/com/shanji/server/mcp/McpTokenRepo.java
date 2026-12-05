package com.shanji.server.mcp;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface McpTokenRepo extends JpaRepository<McpTokenEntity, String> {

    List<McpTokenEntity> findByUserIdOrderByCreatedAtDesc(Long userId);

    Optional<McpTokenEntity> findByTokenHashAndRevoked(String tokenHash, int revoked);
}
