package com.shanji.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [TxEntity::class, AccountEntity::class, BudgetEntity::class, RecurringEntity::class,
        ConversationEntity::class, ChatMessageEntity::class, BudgetSnapshotEntity::class,
        AiSuggestionEntity::class, ToolCallEntity::class, MonthLockEntity::class,
        ReconcileEntity::class, GoalEntity::class, SkillEntity::class],
    version = 14, exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun txDao(): TxDao
    abstract fun accountDao(): AccountDao
    abstract fun budgetDao(): BudgetDao
    abstract fun recurringDao(): RecurringDao
    abstract fun conversationDao(): ConversationDao
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun budgetSnapshotDao(): BudgetSnapshotDao
    abstract fun aiSuggestionDao(): AiSuggestionDao

    /** v1.25 工具调用审计（地基 D） */
    abstract fun toolCallDao(): ToolCallDao

    /** v1.26 账务底座：月结锁定 */
    abstract fun monthLockDao(): MonthLockDao

    /** v1.26 账务底座：对账差额复核队列 */
    abstract fun reconcileDao(): ReconcileDao

    /** v1.26 目标实体 */
    abstract fun goalDao(): GoalDao

    /** v1.29 Agent 技能 / Playbook（调研 §三 机会 5） */
    abstract fun skillDao(): SkillDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "shanji.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14)
                    .build().also { instance = it }
            }
    }
}
