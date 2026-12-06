package com.shanji.app.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/* DB 1 → 2：新增 accounts 表 + txs 增加账户列 + 4 条默认账户 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `accounts` (" +
                    "`id` TEXT NOT NULL, `name` TEXT NOT NULL, `type` TEXT NOT NULL, " +
                    "`initialBalance` REAL NOT NULL, `isDefault` INTEGER NOT NULL, " +
                    "`sortOrder` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                    "`deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        )
        db.execSQL("ALTER TABLE `txs` ADD COLUMN `accountId` TEXT NOT NULL DEFAULT 'acc_cash'")
        db.execSQL("ALTER TABLE `txs` ADD COLUMN `toAccountId` TEXT NOT NULL DEFAULT ''")

        val now = System.currentTimeMillis()
        val defaults = listOf(
            Triple("acc_wechat", "微信", 0),
            Triple("acc_alipay", "支付宝", 1),
            Triple("acc_cash", "现金", 2),
            Triple("acc_bank", "银行卡", 3)
        )
        defaults.forEach { (id, name, sort) ->
            db.execSQL(
                "INSERT INTO accounts (id, name, type, initialBalance, isDefault, sortOrder, updatedAt, deleted) " +
                        "VALUES ('$id', '$name', '${when (id) {
                            "acc_wechat" -> "wechat"
                            "acc_alipay" -> "alipay"
                            "acc_bank" -> "bank"
                            else -> "cash"
                        }}', 0, ${if (id == "acc_cash") 1 else 0}, $sort, $now, 0)"
            )
        }
    }
}

/* DB 2 → 3：新增 budgets 表 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `budgets` (" +
                    "`id` TEXT NOT NULL, `scope` TEXT NOT NULL, `category` TEXT NOT NULL, " +
                    "`amount` REAL NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                    "`deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        )
    }
}

/* DB 3 → 4：新增 recurring 周期记账表 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `recurring` (" +
                    "`id` TEXT NOT NULL, `type` TEXT NOT NULL, `amount` REAL NOT NULL, " +
                    "`merchant` TEXT NOT NULL, `category` TEXT NOT NULL, " +
                    "`accountId` TEXT NOT NULL, `dayOfMonth` INTEGER NOT NULL, " +
                    "`enabled` INTEGER NOT NULL, `lastRunDate` TEXT NOT NULL, " +
                    "`updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`))"
        )
    }
}

/* DB 4 → 5：聊天会话 + 消息（记忆与对话管理） */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `conversations` (" +
                    "`id` TEXT NOT NULL, `title` TEXT NOT NULL, `summary` TEXT NOT NULL, " +
                    "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                    "`deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `chat_messages` (" +
                    "`id` TEXT NOT NULL, `conversationId` TEXT NOT NULL, " +
                    "`role` TEXT NOT NULL, `content` TEXT NOT NULL, " +
                    "`createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_conversationId` ON `chat_messages` (`conversationId`)")
    }
}

/* DB 5 → 6：recurring 升级为「固定支出」单表（F8/F23）——
 * 增加 周期/到期月份/是否自动记账/来源 列，存量周期规则默认 autoRecord=1；
 * 订阅数据从 SharedPreferences 首次启动时导入（见 RecurringStore，属数据迁移非 schema） */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `recurring` ADD COLUMN `cycle` TEXT NOT NULL DEFAULT 'monthly'")
        db.execSQL("ALTER TABLE `recurring` ADD COLUMN `dueMonth` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `recurring` ADD COLUMN `autoRecord` INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE `recurring` ADD COLUMN `source` TEXT NOT NULL DEFAULT 'manual'")
    }
}

/* DB 6 → 7：手续费 + 预算按月快照（A9/A20）
 * - txs.fee：转账/提现/购汇的手续费挂在主账单上，不再另记一笔「其他」污染消费统计
 * - budget_snapshot：预算原来只有「当前值」，改一次就把历史覆盖，无法做月度对比与结转
 * 存量账单：fee 默认 0，不影响历史数据；快照表上线后由 BudgetStore 按需补齐。 */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `txs` ADD COLUMN `fee` REAL NOT NULL DEFAULT 0")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `budget_snapshot` (" +
                    "`id` TEXT NOT NULL, `ym` TEXT NOT NULL, `scope` TEXT NOT NULL, " +
                    "`category` TEXT NOT NULL, `amount` REAL NOT NULL, " +
                    "`updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`))"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_budget_snapshot_ym` ON `budget_snapshot` (`ym`)")
    }
}

/* DB 7 → 8：AI 建议留痕（N3「可纠正」的可验证版）
 * - ai_suggestions：AI 说 X、用户最终改成 Y，按自然月统计采纳率；
 * - 不做云同步：本机行为数据，丢了只影响统计，同步反增冲突面；
 * - id 自增（AUTOINCREMENT），与 Room 生成的 schema 必须一致。 */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `ai_suggestions` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`merchant` TEXT NOT NULL, `amount` REAL NOT NULL, " +
                    "`fieldName` TEXT NOT NULL, `suggested` TEXT NOT NULL, " +
                    "`finalValue` TEXT NOT NULL, `accepted` INTEGER NOT NULL, " +
                    "`source` TEXT NOT NULL, `txId` TEXT NOT NULL, " +
                    "`at` INTEGER NOT NULL, `ym` TEXT NOT NULL)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_suggestions_at` ON `ai_suggestions` (`at`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_suggestions_merchant` ON `ai_suggestions` (`merchant`)")
    }
}

/* DB 8 → 9：工具调用审计日志（v1.25 地基 D）
 * - tool_calls：模型在何时、用哪个工具、拿什么参数、动了什么、结果如何；
 * - 不做云同步：本机行为数据，丢了只影响「Agent 建议准确率」统计。 */
/* DB 9 → 10：月结锁定（v1.26 账务底座） */
/* DB 10 → 11：对账差额复核队列（v1.26 账务底座） */
/* DB 11 → 12：目标实体（v1.26） */
/* DB 12 → 13：Agent 技能 / Playbook（v1.29，调研 §三 机会 5）
 * - skill：内置技能（页面/提示词两种）+ 用户自建 + 导入的分享技能；
 * - 不做云同步：技能是流程配置，丢了可重建，且分享走文本而不是账号。 */
val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `skill` (" +
                "`id` TEXT NOT NULL, `name` TEXT NOT NULL, `icon` TEXT NOT NULL, " +
                "`desc` TEXT NOT NULL, `kind` TEXT NOT NULL, `route` TEXT NOT NULL, " +
                "`prompt` TEXT NOT NULL, `source` TEXT NOT NULL, `trigger` TEXT NOT NULL, " +
                "`enabled` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, " +
                "`runCount` INTEGER NOT NULL, `lastRunAt` INTEGER NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                "`deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_skill_source` ON `skill` (`source`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_skill_sortOrder` ON `skill` (`sortOrder`)")
    }
}

/* DB 13 → 14：技能支持「定时自动跑」
 * - 两列都带 DEFAULT，是因为 ALTER TABLE 在 NOT NULL 表上必须给旧行一个值；
 *   默认 -1 = 未设定时，正是旧技能该有的语义（不能替用户凭空开一个每天执行的技能）。
 * - 不做通知表/历史表：每次执行结果落在会话消息里（ChatStore），通知只是入口。 */
val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `skill` ADD COLUMN `schedHour` INTEGER NOT NULL DEFAULT -1")
        db.execSQL("ALTER TABLE `skill` ADD COLUMN `schedMinute` INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `goal` (" +
                "`id` TEXT NOT NULL, `name` TEXT NOT NULL, `target` REAL NOT NULL, " +
                "`deadline` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL, `done` INTEGER NOT NULL, " +
                "`deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        )
    }
}

val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `reconcile` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`accountId` TEXT NOT NULL, `accountName` TEXT NOT NULL, `ym` TEXT NOT NULL, " +
                "`kind` TEXT NOT NULL, `expected` REAL NOT NULL, `actual` REAL NOT NULL, " +
                "`diff` REAL NOT NULL, `status` TEXT NOT NULL, `note` TEXT NOT NULL, " +
                "`at` INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_reconcile_at` ON `reconcile` (`at`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_reconcile_accountId` ON `reconcile` (`accountId`)")
    }
}

val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `month_lock` (" +
                "`ym` TEXT NOT NULL, `lockedAt` INTEGER NOT NULL, " +
                "`unlockTrail` TEXT NOT NULL, PRIMARY KEY(`ym`))"
        )
    }
}

val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `tool_calls` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`toolCallId` TEXT NOT NULL, `conversationId` TEXT NOT NULL, " +
                    "`toolName` TEXT NOT NULL, `rawArgs` TEXT NOT NULL, " +
                    "`execArgs` TEXT NOT NULL, `resultSummary` TEXT NOT NULL, " +
                    "`affectedAmount` REAL NOT NULL, `undoHandle` TEXT NOT NULL, " +
                    "`userDecision` TEXT NOT NULL, `at` INTEGER NOT NULL, `ym` TEXT NOT NULL)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tool_calls_at` ON `tool_calls` (`at`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tool_calls_conversationId` ON `tool_calls` (`conversationId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tool_calls_toolName` ON `tool_calls` (`toolName`)")
    }
}
