package com.shanji.server.sync;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface TxRepo extends JpaRepository<SyncEntities.TxRecord, String> {

    @Query("select t from TxRecord t where t.userId = :uid and t.updatedAt > :since")
    List<SyncEntities.TxRecord> findSince(@Param("uid") Long uid, @Param("since") long since);

    /** v1.28：服务端读类工具用——该用户未删除的全部账单，按时间倒序 */
    List<SyncEntities.TxRecord> findByUserIdAndDeletedOrderByTsDesc(Long userId, int deleted);
}
