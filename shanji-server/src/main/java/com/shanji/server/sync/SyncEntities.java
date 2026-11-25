package com.shanji.server.sync;

import jakarta.persistence.*;
import lombok.*;

public class SyncEntities {

    /**
     * 账户/预算的复合主键 (user_id, id)（P0，见 V3 迁移）：
     * 客户端默认账户 id 硬编码 acc_*、预算 id 硬编码 total/cat_*，
     * 单列全局主键会让第二个用户起的同 id 行永远推不上来（ownedByOther 静默跳过）。
     */
    public static class UserObjKey implements java.io.Serializable {
        private Long userId;
        private String id;

        public UserObjKey() {}
        public UserObjKey(Long userId, String id) { this.userId = userId; this.id = id; }

        public Long getUserId() { return userId; }
        public String getId() { return id; }
        public void setUserId(Long userId) { this.userId = userId; }
        public void setId(String id) { this.id = id; }

        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof UserObjKey k)) return false;
            return java.util.Objects.equals(userId, k.userId) && java.util.Objects.equals(id, k.id);
        }
        @Override public int hashCode() { return java.util.Objects.hash(userId, id); }
    }

    @Entity(name = "TxRecord")
    @Table(name = "user_tx")
    @Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
    public static class TxRecord {
        @Id
        @Column(length = 36)
        private String id;

        @Column(name = "user_id", nullable = false)
        private Long userId;

        private String type;
        private double amount;
        private String merchant = "";
        private String category = "";
        private String note = "";
        private long ts;
        private String source = "manual";

        @Column(name = "account_id")
        private String accountId = "acc_cash";

        @Column(name = "to_account_id")
        private String toAccountId = "";

        /** 手续费（A9/room v7）：转账、提现、购汇另扣的那笔 */
        private double fee;

        @Column(name = "updated_at")
        private long updatedAt;

        private int deleted;
    }

    @Entity(name = "AccountRecord")
    @Table(name = "user_account")
    @IdClass(UserObjKey.class)
    @Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
    public static class AccountRecord {
        @Id
        @Column(name = "user_id", nullable = false)
        private Long userId;

        @Id
        @Column(length = 36)
        private String id;

        private String name;
        private String type;
        @Column(name = "initial_balance")
        private double initialBalance;

        @Column(name = "is_default")
        private int isDefault;

        @Column(name = "sort_order")
        private int sortOrder;

        @Column(name = "updated_at")
        private long updatedAt;

        private int deleted;
    }

    @Entity(name = "BudgetRecord")
    @Table(name = "user_budget")
    @IdClass(UserObjKey.class)
    @Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
    public static class BudgetRecord {
        @Id
        @Column(name = "user_id", nullable = false)
        private Long userId;

        @Id
        @Column(length = 36)
        private String id;

        private String scope;
        private String category;
        private double amount;

        @Column(name = "updated_at")
        private long updatedAt;

        private int deleted;
    }

    /** 固定支出（F8：订阅/周期规则进云同步；与客户端 recurring 表字段一一对应） */
    @Entity(name = "FixedRecord")
    @Table(name = "user_fixed")
    @Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
    public static class FixedRecord {
        @Id
        @Column(length = 36)
        private String id;

        @Column(name = "user_id", nullable = false)
        private Long userId;

        private String type;
        private double amount;
        private String merchant = "";
        private String category = "";

        @Column(name = "account_id")
        private String accountId = "acc_cash";

        @Column(name = "day_of_month")
        private int dayOfMonth;

        private int enabled;

        @Column(name = "last_run_date")
        private String lastRunDate = "";

        private String cycle = "monthly";
        private int dueMonth;
        @Column(name = "auto_record")
        private int autoRecord = 1;
        private String source = "manual";

        @Column(name = "updated_at")
        private long updatedAt;

        private int deleted;
    }
}
