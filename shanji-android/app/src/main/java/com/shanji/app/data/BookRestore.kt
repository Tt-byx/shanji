package com.shanji.app.data

import android.content.Context
import android.util.AtomicFile
import androidx.room.withTransaction
import com.shanji.app.data.db.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.time.YearMonth

/** 账单、账户、预算、周期支出和个人数据共用同一 Room 事务。 */
object BookRestore {
    private val json = Json { encodeDefaults = true }
    // 旧的 before-restore.json 没有归属信息，不能让换号后的用户回退到别人的数据。
    private fun file(context: Context, scope: String): AtomicFile {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(scope.encodeToByteArray())
        val suffix = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        return AtomicFile(File(context.noBackupFilesDir, Ledgers.key(context, "before-restore-$suffix.json")))
    }

    fun previous(context: Context, ledger: String = Ledgers.id(context)): BackupManager.BackupData {
        val scope = PersonalStore.scope(context)
        val backup = file(context, scope)
        check(ledger == Ledgers.id(context))
        val data = BackupManager.parseJson(backup.readFully().decodeToString())
        check(ledger == Ledgers.id(context) && scope == PersonalStore.scope(context))
        return data.copy(snapshotScope = scope, snapshotLedger = ledger)
    }

    private suspend fun AppDatabase.snapshot(scope: String): BackupManager.BackupV2 {
        val txs = txDao().listAll().map { it.toDomain() }
        val expenses = txs.filter { it.type == "expense" }.mapTo(hashSetOf()) { it.id }
        val book = PersonalStore.snapshot(this, scope).linkedTo(expenses)
        book.validateForImport()
        return BackupManager.BackupV2(
            version = 4, txs = txs,
            accounts = accountDao().listAll().map { it.toDomain() },
            budgets = budgetDao().listAll().map { it.toDomain() },
            fixeds = recurringDao().listAll().map { it.toDomain() },
            personal = book
        )
    }

    suspend fun export(
        context: Context, db: AppDatabase = AppDatabase.getInstance(context),
        ledger: String = Ledgers.id(context)
    ): Pair<Int, ByteArray> {
        check(ledger == Ledgers.id(context))
        val scope = PersonalStore.scope(context)
        val book = db.withTransaction { db.snapshot(scope) }
        check(ledger == Ledgers.id(context) && scope == PersonalStore.scope(context))
        BackupManager.validate(BackupManager.BackupData(book.txs, book.accounts, book.budgets,
            book.fixeds, book.personal, version = book.version))
        val bytes = json.encodeToString(book).encodeToByteArray()
        if (bytes.size > BackupManager.MAX_BYTES) throw BackupManager.SizeLimit()
        return book.txs.size to bytes
    }

    suspend fun restore(
        context: Context, data: BackupManager.BackupData, rollback: Boolean,
        db: AppDatabase = AppDatabase.getInstance(context),
        ledger: String = Ledgers.id(context)
    ): BatchOutcome {
        check(ledger == Ledgers.id(context))
        val scope = PersonalStore.scope(context)
        require(!rollback || (data.snapshotScope == scope && data.snapshotLedger == ledger))
        val backup = file(context, scope)
        return db.withTransaction {
            check(ledger == Ledgers.id(context))
            val old = db.snapshot(scope)
            // 普通空文件不能清账。空账本仅允许通过本机回退入口恢复。
            require(rollback || data.txs.isNotEmpty() || old.txs.isEmpty())
            val locks = db.monthLockDao().recent(Int.MAX_VALUE).filter { it.unlockTrail.isBlank() }.map { it.ym }.toSet()
            fun locked(t: Tx) = YearMonth.from(toLocalDateTime(t.ts)).toString() in locks
            val protected = old.txs.filter(::locked).mapTo(hashSetOf()) { it.id }
            val incoming = data.txs.filter { !locked(it) && it.id !in protected }
            require(rollback || incoming.isNotEmpty() || old.txs.size == protected.size)
            val now = SyncClock.now()
            val keep = incoming.mapTo(hashSetOf()) { it.id }
            old.txs.map { it.id }.filter { it !in protected && it !in keep }.chunked(500).forEach {
                db.txDao().deleteMany(it, now)
            }
            db.txDao().insertAll(incoming.map { it.toEntity(now) })
            val budgets = data.budgets.map { it.toEntity(now) }
            if (rollback) {
                val accountIds = data.accounts.mapTo(hashSetOf()) { it.id }
                val fixedIds = data.fixeds.mapTo(hashSetOf()) { it.id }
                val budgetIds = budgets.mapTo(hashSetOf()) { it.id }
                old.accounts.filter { it.id !in accountIds }.forEach { db.accountDao().softDelete(it.id, now) }
                old.fixeds.filter { it.id !in fixedIds }.forEach { db.recurringDao().softDelete(it.id, now) }
                old.budgets.map { it.toEntity(now).id }.filter { it !in budgetIds }.forEach { db.budgetDao().softDelete(it, now) }
            }
            if (data.accounts.any { it.isDefault }) db.accountDao().clearDefault(now)
            db.accountDao().insertAll(data.accounts.map { it.toEntity(now) })
            budgets.forEach { db.budgetDao().upsert(it) }
            db.recurringDao().upsertAll(data.fixeds.map { it.toEntity(now) })
            check(db.txDao().count() == protected.size + incoming.size)
            // 旧版无 personal 字段时保留现有手记。已结账月份的关联跟随原交易。
            data.personal?.let { personal ->
                val lockedBook = checkNotNull(old.personal).linkedTo(protected)
                val retained = if (data.version >= 4) personal else personal.copy(
                    notes = old.personal.notes, pay = old.personal.pay,
                    trials = old.personal.trials, chapters = old.personal.chapters
                )
                val imported = retained.linkedTo(incoming.filter { it.type == "expense" }.mapTo(hashSetOf()) { it.id })
                PersonalStore.replace(db, scope, imported.copy(
                    ratings = imported.ratings + lockedBook.ratings,
                    possessions = imported.possessions + lockedBook.possessions,
                    names = imported.names + lockedBook.names,
                    notes = imported.notes + lockedBook.notes.filterKeys { it in protected }
                ))
            }
            check(ledger == Ledgers.id(context) && scope == PersonalStore.scope(context))
            // 在所有写入成功后、事务提交前保存快照，避免失败的恢复操作覆盖可用的回退点。
            val out = backup.startWrite()
            try {
                out.write(json.encodeToString(old).encodeToByteArray())
                check(ledger == Ledgers.id(context) && scope == PersonalStore.scope(context))
                backup.finishWrite(out)
            } catch (e: Throwable) {
                backup.failWrite(out)
                throw e
            }
            BatchOutcome(incoming.size, data.txs.size - incoming.size)
        }
    }
}

private fun PersonalBook.linkedTo(ids: Set<String>) = copy(
    notes = notes.filterKeys { key -> key in ids || wishes.any { it.id == key } },
    ratings = ratings.filterKeys { it in ids },
    possessions = possessions.intersect(ids),
    names = names.filterKeys { it in ids && it in possessions }
)
