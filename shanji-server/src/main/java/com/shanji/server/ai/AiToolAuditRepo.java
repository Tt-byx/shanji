package com.shanji.server.ai;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AiToolAuditRepo extends JpaRepository<AiToolAuditEntity, Long> {

    /** 最近 N 条（给客户端的「服务端调用」列表用） */
    List<AiToolAuditEntity> findTop50ByUserIdOrderByAtDesc(Long userId);

    /** 老数据清理：按时间裁掉 */
    long deleteByAtLessThan(long cutoff);

    // ------------------------------------------------ v1.33 外部工具健康度

    /**
     * 窗口内某工具的审计行（时间倒序）。
     * 方法名较长但派生查询能正确解析（userId + toolName + at >= since），
     * 不写 @Query 是为了和本仓库其它查询保持同一种风格。
     */
    List<AiToolAuditEntity> findByUserIdAndToolNameAndAtGreaterThanEqualOrderByAtDesc(Long userId, String toolName, long since);

    /** 窗口内调用次数（成功率的分母） */
    long countByUserIdAndToolNameAndAtGreaterThanEqual(Long userId, String toolName, long since);

    /** 窗口内成功次数（ok=1，成功率分子） */
    long countByUserIdAndToolNameAndOkAndAtGreaterThanEqual(Long userId, String toolName, int ok, long since);

    /**
     * 健康度面板需要按工具名分组，但派生查询不支持"前缀 LIKE"：
     * 一次取回该用户窗口内的全部行，在 Java 里筛 mcp_ 前缀再分组（工具数量很少，一次查询足够）。
     */
    List<AiToolAuditEntity> findByUserIdAndAtGreaterThanEqualOrderByAtDesc(Long userId, long since);
}
