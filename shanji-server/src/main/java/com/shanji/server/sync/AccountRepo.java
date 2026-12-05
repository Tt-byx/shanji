package com.shanji.server.sync;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface AccountRepo extends JpaRepository<SyncEntities.AccountRecord, SyncEntities.UserObjKey> {

    @Query("select a from AccountRecord a where a.userId = :uid and a.updatedAt > :since")
    List<SyncEntities.AccountRecord> findSince(@Param("uid") Long uid, @Param("since") long since);

    /** 复合主键查询（P0）：按「当前用户 + id」取行，别的用户的同 id 行不可见也不可覆盖 */
    Optional<SyncEntities.AccountRecord> findByUserIdAndId(Long userId, String id);

    /** v1.27 MCP：列出未删除账户 */
    List<SyncEntities.AccountRecord> findByUserIdAndDeletedOrderBySortOrderAsc(Long userId, int deleted);

}
