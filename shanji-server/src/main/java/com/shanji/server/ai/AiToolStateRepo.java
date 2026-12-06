package com.shanji.server.ai;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AiToolStateRepo extends JpaRepository<AiToolStateEntity, Long> {

    /** 表上有 (user_id, tool_name) 唯一键，所以最多一行；不存在 = 从没触发过熔断/恢复 */
    Optional<AiToolStateEntity> findByUserIdAndToolName(Long userId, String toolName);
}