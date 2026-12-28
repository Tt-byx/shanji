package com.shanji.app.data

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import com.shanji.app.data.db.*
import com.shanji.app.data.net.*
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import retrofit2.Retrofit
import java.util.UUID

/** All test data lives in memory. Optional ADB reverse connects only to an isolated local instance. */
internal suspend fun checkPersonal(context: Context, db: AppDatabase, local: Boolean) {
    val owner = PersonalStore.scope(context)
    val t = newTx("expense", 25.0, "耳机", "shopping")
    val book = PersonalBook(
        watches = listOf(Watch("午饭", "dining")), ratings = mapOf(t.id to -1),
        possessions = setOf(t.id), names = mapOf(t.id to "有线耳机"),
        wishes = listOf(Wish("键盘", 100.0, "2026-12-05", 3, id = "abc")),
        notes = mapOf(t.id to PurchaseNote("常用", "还行"), "abc" to PurchaseNote("工作需要")),
        chapters = listOf(Chapter("move", "搬家", "2026-12-02")),
        trials = listOf(Trial("lunch", "午饭", "2026-12-01", 14, 16.0, true)),
        pay = WorkPay(6500.0, 200.0, 160.0, 20.0)
    )
    val empty = PersonalBook()
    db.withTransaction {
        db.txDao().insertNew(t.toEntity(1))
        PersonalStore.replace(db, owner, book)
        PersonalStore.replace(db, "isolated", book.copy(wishes = emptyList()))
    }
    val bytes = BookRestore.export(context, db).second
    val backup = BackupManager.parseJson(bytes.decodeToString())
    check(backup.version == 4 && backup.personal == book)
    val v3 = backup.copy(version = 3, personal = book.copy(notes = emptyMap(), chapters = emptyList(), trials = emptyList(), pay = null))
    BookRestore.restore(context, v3, false, db)
    check(PersonalStore.snapshot(db, owner) == book)
    check(runCatching { BackupManager.parseJson(bytes.decodeToString().replace("2026-12-05", "2026-13-05")) }.isFailure)
    BookRestore.restore(context, backup.copy(personal = empty), false, db)
    check(PersonalStore.snapshot(db, owner) == empty)
    val before = BookRestore.previous(context)
    check(before.personal == book)
    check(runCatching { BookRestore.restore(context, before.copy(snapshotScope = "other"), true, db) }.isFailure)
    BookRestore.restore(context, before, true, db)
    check(PersonalStore.snapshot(db, owner) == book)
    BookRestore.restore(context, backup.copy(personal = null), false, db)
    check(PersonalStore.snapshot(db, owner) == book)
    check(PersonalStore.snapshot(db, "isolated").wishes.isEmpty())
    // A failing metadata write must roll back the ledger too.
    val sql = db.openHelper.writableDatabase
    sql.execSQL("CREATE TRIGGER fail_meta BEFORE INSERT ON personal BEGIN SELECT RAISE(ABORT,'test'); END")
    check(runCatching { BookRestore.restore(context, backup.copy(txs = listOf(t.copy(amount = 95.0)), personal = empty), false, db) }.isFailure)
    sql.execSQL("DROP TRIGGER fail_meta")
    check(db.txDao().get(t.id)?.amount == 25.0 && PersonalStore.snapshot(db, owner) == book)
    sql.execSQL("DELETE FROM txs")
    val key = "test-sync"
    PersonalStore.replace(db, key, book)
    val modified = book.copy(ratings = mapOf(t.id to 1))
    PersonalStore.exchange(db, key, false) { req ->
        PersonalStore.replace(db, key, modified)
        PersonalResponse(req.items, System.currentTimeMillis())
    }
    check(PersonalStore.snapshot(db, key) == modified)
    check(db.personalDao().list(key).single { it.dirty == 1 }.kind == "rating")
    if (!local) return
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    val retrofit = Retrofit.Builder().baseUrl("http://127.0.0.1:18467/")
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType())).build()
    val auth = retrofit.create(AuthApi::class.java)
    val api = retrofit.create(SyncApi::class.java)
    val token = auth.register(AuthRequest("demo-" + UUID.randomUUID(), UUID.randomUUID().toString())).data!!.token
    val other = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    suspend fun sync(device: AppDatabase, full: Boolean = false) =
        PersonalStore.exchange(device, key, full) { api.personal("Bearer $token", it).data!! }
    try {
        sync(db, true)
        sync(other)
        check(PersonalStore.snapshot(other, key) == modified)
        PersonalStore.replace(other, key, modified.copy(watches = emptyList()))
        PersonalStore.replace(db, key, modified.copy(names = mapOf(t.id to "新耳机")))
        sync(other)
        sync(db)
        sync(other)
        val merged = modified.copy(watches = emptyList(), names = mapOf(t.id to "新耳机"))
        check(PersonalStore.snapshot(db, key) == merged && PersonalStore.snapshot(other, key) == merged)
        PersonalStore.replace(db, key, empty)
        sync(db)
        sync(other, true)
        check(PersonalStore.snapshot(other, key) == empty)
        check(other.personalDao().list(key).all { it.dirty == 0 && it.deleted == 1 })
        println("PASS two Android Room databases ↔ local Spring Boot/MySQL")
    } finally {
        other.close()
    }
}
