package com.shanji.server.mcp;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface McpUpstreamRepo extends JpaRepository<McpUpstreamEntity, String> {

    List<McpUpstreamEntity> findByUserIdOrderByCreatedAtDesc(Long userId);

    List<McpUpstreamEntity> findByUserIdAndEnabled(Long userId, int enabled);
}
