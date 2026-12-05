package com.shanji.server.sync;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface BudgetRepo extends JpaRepository<SyncEntities.BudgetRecord, SyncEntities.UserObjKey> {

    @Query("select b from BudgetRecord b where b.userId = :uid and b.updatedAt > :since")
    List<SyncEntities.BudgetRecord> findSince(@Param("uid") Long uid, @Param("since") long since);

    /** 复合主键查询（P0）：按「当前用户 + id」取行，预算 id total/cat_* 每用户各持一行 */
    Optional<SyncEntities.BudgetRecord> findByUserIdAndId(Long userId, String id);

    /** v1.27 MCP：列出未删除预算 */
    List<SyncEntities.BudgetRecord> findByUserIdAndDeleted(Long userId, int deleted);

}
