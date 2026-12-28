package com.shanji.app.data

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import androidx.room.Room
import com.shanji.app.data.db.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import java.time.YearMonth

/** Run with connectedDebugAndroidTest. Use only an in-memory Room database and a private temporary directory. */
class BookChecks : Instrumentation() {
    private var localIntegration = false
    private var checkTls = false
    override fun onCreate(arguments: Bundle?) {
        localIntegration = arguments?.getString("localSync") == "1"
        checkTls = arguments?.getString("tls") == "1"
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val report = Bundle()
        val result = runCatching {
            checkSessions(targetContext)
            val base = com.shanji.app.data.net.ApiFactory.DEFAULT_URL
            val policy = android.security.NetworkSecurityPolicy.getInstance()
            check(base.startsWith("https://") && !policy.isCleartextTrafficPermitted(java.net.URI(base).host))
            val client = com.shanji.app.data.net.ApiFactory.client()
            check(!client.followRedirects && !client.followSslRedirects && client.connectionSpecs.all { it.isTls })
            if (checkTls) {
                client.newCall(okhttp3.Request.Builder().url(base + "api/health").build()).execute().use { r ->
                    check(r.code == 200 && r.handshake != null && org.json.JSONObject(r.body!!.string()).getString("status") == "UP")
                }
                val anon = okhttp3.Request.Builder().url(base + "api/sync/pull?since=0").build()
                client.newCall(anon).execute().use { check(it.code == 401 && it.handshake != null) }
            }
            val temp = java.nio.file.Files.createTempDirectory(targetContext.cacheDir.toPath(), "booktest").toFile()
            val sandbox = object : android.content.ContextWrapper(targetContext) {
                override fun getNoBackupFilesDir() = temp
            }
            val db = Room.inMemoryDatabaseBuilder(targetContext, AppDatabase::class.java).build()
            try {
                runBlocking {
                    checkPersonal(sandbox, db, localIntegration)
                    val chats = db.conversationDao()
                    chats.upsert(ConversationEntity("a", "午餐", createdAt = 1, updatedAt = 2))
                    chats.upsert(ConversationEntity("b", "空白", createdAt = 3, updatedAt = 3))
                    db.chatMessageDao().insert(ChatMessageEntity("1", "a", "user", "AA 50%", 1))
                    db.chatMessageDao().insert(ChatMessageEntity("2", "a", "assistant", "完成#CARD#internal", 2))
                    check(chats.history("").first().map { it.preview } == listOf(null, "完成"))
                    check(chats.history("aa").first().single().preview == "AA 50%")
                    check(chats.history("%").first().single().conversation.id == "a")
                    check(chats.history("internal").first().isEmpty())
                    check(chats.history("午餐").first().single().conversation.id == "a")
                    chats.softDelete("a")
                    check(chats.history("").first().single().conversation.id == "b")
                    val dao = db.txDao()
                    val old = newTx("expense", 25.0, "旧记录", "daily")
                    dao.insertNew(old.toEntity(101))
                    check(runCatching { dao.insertNew(old.copy(amount = 90.0).toEntity(102)) }.isFailure)
                    check(dao.get(old.id)?.amount == 25.0)
                    dao.acknowledge(old.id, 100)
                    check(dao.get(old.id)?.dirty == 1)
                    dao.acknowledge(old.id, 101)
                    check(dao.get(old.id)?.dirty == 0)
                    checkEncryptedBackup(sandbox, db)
                    val backup = BackupManager.BackupData(
                        listOf(newTx("income", 50.0, "工资", "in_salary")),
                        budgets = listOf(Budget("total", "", 200.0))
                    )
                    val sql = db.openHelper.writableDatabase
                    sql.execSQL("CREATE TRIGGER fail_write BEFORE INSERT ON budgets BEGIN SELECT RAISE(ABORT, 'test'); END")
                    check(runCatching { BookRestore.restore(sandbox, backup, false, db) }.isFailure)
                    check(dao.listAll().single().toDomain() == old)
                    sql.execSQL("DROP TRIGGER fail_write")
                    check(BookRestore.restore(sandbox, backup, false, db).affected == 1)
                    check(dao.listAll().single().toDomain() == backup.txs.single())
                    val before = BookRestore.previous(sandbox)
                    BookRestore.restore(sandbox, before, true, db)
                    check(dao.listAll().single().toDomain() == old && db.budgetDao().listAll().isEmpty())
                    val acct = Account("a", "现金", "cash", 0.0, true)
                    db.accountDao().insert(acct.toEntity())
                    val rule = Recurring("r", "expense", 15.0, "月费", "daily", "a", 31, true, "2028-01-31")
                    db.recurringDao().upsert(rule.toEntity())
                    val due = java.time.LocalDate.of(2028, 2, 29)
                    sql.execSQL("CREATE TRIGGER fail_date BEFORE UPDATE ON recurring BEGIN SELECT RAISE(ABORT, 'date'); END")
                    check(runCatching { RecurringScheduler.checkAndRun(db, due) }.isFailure)
                    check(dao.count() == 1 && db.recurringDao().get("r")?.lastRunDate == "2028-01-31")
                    sql.execSQL("DROP TRIGGER fail_date")
                    check(RecurringScheduler.checkAndRun(db, due) == 1)
                    check(RecurringScheduler.checkAndRun(db, due) == 0 && dao.count() == 2)
                    check(dao.get(occurrenceId("r", due))?.accountId == "a")
                    db.monthLockDao().insert(MonthLockEntity(YearMonth.from(due).toString(), 1))
                    db.monthLockDao().insert(MonthLockEntity(YearMonth.now().toString(), 1))
                    check(BookRestore.restore(sandbox, backup, false, db).blocked == 1)
                    check(dao.get(old.id)?.toDomain() == old)
                }
            } finally {
                db.close()
                temp.listFiles()?.forEach { it.delete() }
                temp.delete()
            }
        }
        report.putString("stream", result.exceptionOrNull()?.stackTraceToString() ?: "PASS Keystore session migration, logout, invalidation, personal v4 backup, v3 compatibility, restore, isolation, dirty writes, chat history, Room insert, sync, recurring, rollback, lock. Local server integration = $localIntegration")
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
    }
}
