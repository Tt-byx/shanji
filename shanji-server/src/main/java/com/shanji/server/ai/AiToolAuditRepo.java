package com.shanji.server.ai;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AiToolAuditRepo extends JpaRepository<AiToolAuditEntity, Long> {

    /** 最近 N 条（给客户端的「服务端调用」列表用） */
    List<AiToolAuditEntity> findTop50ByUserIdOrderByAtDesc(Long userId);

    /** 老数据清理：按时间裁掉 */
    long deleteByAtLessThan(long cutoff);
}