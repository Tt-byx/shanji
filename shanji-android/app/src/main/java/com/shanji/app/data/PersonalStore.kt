package com.shanji.app.data

import android.content.Context
import androidx.room.withTransaction
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.db.PersonalEntity
import com.shanji.app.data.net.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Ratings and assets follow the original transaction id. A watch is its pair of filters.
 * A wish keeps its identity when dropped, reconsidered, or converted to a purchase. */
object PersonalStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val writes = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var delayedSync: Job? = null
    @Serializable private data class Asset(val name: String = "")
    private fun stableId(text: String) = UUID.nameUUIDFromBytes(text.encodeToByteArray()).toString()
    fun scope(context: Context) = if (SyncManager.isLoggedIn(context)) SyncManager.username(context) else ""

    private fun encode(owner: String, book: PersonalBook): List<PersonalEntity> = buildList {
        fun addItem(kind: String, key: String, data: String) {
            add(PersonalEntity(owner, kind, key, data, 0, 0, 1))
        }
        for (w in book.watches.distinct()) addItem("watch", stableId(json.encodeToString(w)), json.encodeToString(w))
        book.ratings.forEach { (id, score) -> addItem("rating", id, score.toString()) }
        for (id in book.possessions) addItem("asset", id, json.encodeToString(Asset(book.names[id].orEmpty())))
        book.notes.forEach { (id, note) -> addItem("note", id, json.encodeToString(note)) }
        book.chapters.forEach { addItem("chapter", it.id, json.encodeToString(it)) }
        book.trials.forEach { addItem("trial", it.id, json.encodeToString(it)) }
        book.pay?.let { addItem("pay", "monthly", json.encodeToString(it)) }
        for (w in book.wishes) {
            val id = w.id.ifBlank { stableId(json.encodeToString(w.copy(dropped = false))) }
            addItem("wish", id, json.encodeToString(w.copy(id = id)))
        }
    }

    internal fun legacy(owner: String, raw: String): List<PersonalEntity> {
        val old = json.decodeFromString<PersonalBook>(raw)
        // No reliable modification date in 1.46. Existing server edits and deletes take priority.
        val rows = encode(owner, old)
        return rows.mapIndexed { i, r -> r.copy(updatedAt = (rows.size - i).toLong()) }
    }

    internal fun decode(rows: List<PersonalEntity>): PersonalBook {
        val watches = mutableListOf<Watch>()
        val ratings = mutableMapOf<String, Int>()
        val possessions = mutableSetOf<String>()
        val names = mutableMapOf<String, String>()
        val wishes = mutableListOf<Wish>()
        val notes = mutableMapOf<String, PurchaseNote>()
        val chapters = mutableListOf<Chapter>()
        val trials = mutableListOf<Trial>()
        var pay: WorkPay? = null
        for (r in rows) if (r.deleted == 0) when (r.kind) {
            "watch" -> watches += json.decodeFromString<Watch>(r.payload)
            "rating" -> ratings[r.itemKey] = r.payload.toInt()
            "asset" -> {
                possessions += r.itemKey
                val name = json.decodeFromString<Asset>(r.payload).name
                if (name.isNotBlank()) names[r.itemKey] = name
            }
            "wish" -> wishes += json.decodeFromString<Wish>(r.payload).also { require(it.id == r.itemKey) }
            "note" -> notes[r.itemKey] = json.decodeFromString<PurchaseNote>(r.payload)
            "chapter" -> chapters += json.decodeFromString<Chapter>(r.payload).also { require(it.id == r.itemKey) }
            "trial" -> trials += json.decodeFromString<Trial>(r.payload).also { require(it.id == r.itemKey) }
            "pay" -> {
                require(r.itemKey == "monthly")
                pay = json.decodeFromString<WorkPay>(r.payload)
            }
            else -> error("未知的手记类型")
        }
        return PersonalBook(watches, ratings, possessions, names, wishes, notes, chapters, trials, pay)
    }

    fun observe(context: Context, owner: String): Flow<PersonalBook> =
        AppDatabase.getInstance(context).personalDao().observe(owner).map(::decode).flowOn(Dispatchers.Default)

    suspend fun snapshot(db: AppDatabase, owner: String) = decode(db.personalDao().list(owner))

    /** Called inside the caller's Room transaction. Only changed items advance their clocks. */
    suspend fun replace(db: AppDatabase, owner: String, book: PersonalBook) {
        book.validateForImport()
        val dao = db.personalDao()
        val old = dao.list(owner).associateBy { it.kind to it.itemKey }
        val rows = encode(owner, book)
        val incoming = rows.associateBy { it.kind to it.itemKey }
        require(incoming.size == rows.size)
        var now = maxOf(SyncClock.now(), (old.values.maxOfOrNull { it.updatedAt } ?: 0L) + 1)
        val changes = mutableListOf<PersonalEntity>()
        for ((key, item) in incoming.entries.reversed()) {
            val prev = old[key]
            if (prev?.deleted != 0 || prev.payload != item.payload) changes += item.copy(updatedAt = now++)
        }
        for ((key, prev) in old) if (prev.deleted == 0 && key !in incoming) {
            changes += prev.copy(payload = "", deleted = 1, dirty = 1, updatedAt = now++)
        }
        if (changes.isNotEmpty()) dao.put(changes)
    }

    /** Independent of the screen lifecycle: closing the editor must not cancel its write. */
    fun edit(context: Context, owner: String, change: (PersonalBook) -> PersonalBook) {
        val app = context.applicationContext
        val db = AppDatabase.getInstance(app)
        writes.launch {
            try {
                db.withTransaction {
                    check(scope(app) == owner)
                    replace(db, owner, change(snapshot(db, owner)))
                }
                com.shanji.app.ui.widget.MealWidgetProvider.refresh(app)
                if (owner.isNotEmpty()) {
                    // Batch rapid edits. Only cancel the timer, never a sync that already started.
                    delayedSync?.cancel()
                    delayedSync = writes.launch {
                        delay(2000)
                        delayedSync = null
                        if (scope(app) == owner) SyncManager.syncNow(app)
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                android.widget.Toast.makeText(app, "手记未保存，请检查内容和账号", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Explicit opt-in only. Existing account values take precedence over guest copies. */
    fun combine(account: PersonalBook, guest: PersonalBook): PersonalBook = account.copy(
        watches = (account.watches + guest.watches).distinct(),
        ratings = guest.ratings + account.ratings,
        possessions = account.possessions + guest.possessions,
        names = guest.names.filterKeys { it !in account.possessions } + account.names,
        wishes = (account.wishes + guest.wishes).distinctBy { it.id },
        notes = guest.notes + account.notes,
        chapters = (account.chapters + guest.chapters).distinctBy { it.id },
        trials = (account.trials + guest.trials).distinctBy { it.id },
        pay = account.pay ?: guest.pay
    )

    private fun PersonalEntity.wire() = PersonalItem(kind, itemKey, payload, updatedAt, deleted)

    /** Full server reads are independent of the ledger's timestamp cursor. Re-read local rows
     * after the network wait so acknowledgements cannot clear a concurrent edit. */
    suspend fun exchange(db: AppDatabase, owner: String, full: Boolean,
                         send: suspend (PersonalRequest) -> PersonalResponse): SyncReport {
        require(owner.isNotBlank())
        val dao = db.personalDao()
        val outgoing = dao.list(owner).filter { full || it.dirty == 1 }
        val pages = outgoing.chunked(500).ifEmpty { listOf(emptyList()) }
        var changed = 0
        for (page in pages) {
            val response = send(PersonalRequest(page.map { it.wire() }))
            val remote = response.items.associateBy { it.kind to it.key }
            require(remote.size == response.items.size)
            db.withTransaction {
                val local = dao.list(owner).associateBy { it.kind to it.itemKey }
                val sent = page.associateBy { it.kind to it.itemKey }
                require(sent.all { (k, row) -> (remote[k]?.updatedAt ?: 0L) >= row.updatedAt })
                val updates = mutableListOf<PersonalEntity>()
                for ((k, r) in remote) {
                    require(r.updatedAt > 0 && r.deleted in 0..1)
                    val here = local[k]
                    if (here != null && here.dirty == 1 && here != sent[k]) continue
                    if (here != null && here.updatedAt > r.updatedAt) continue
                    val result = PersonalEntity(owner, r.kind, r.key, r.payload, r.updatedAt, r.deleted, 0)
                    if (here != result) {
                        updates += result
                        if (here?.wire() != r) changed++
                    }
                }
                if (updates.isNotEmpty()) {
                    dao.put(updates)
                    snapshot(db, owner).validateForImport()
                }
            }
        }
        return SyncReport(outgoing.size, changed)
    }
}
