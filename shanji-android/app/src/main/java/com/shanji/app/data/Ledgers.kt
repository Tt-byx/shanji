package com.shanji.app.data

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import com.shanji.app.BuildConfig
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class LedgerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Ledgers.load(this)
    }
}

@Serializable
data class LedgerInfo(val id: String, val name: String, val archived: Boolean = false)

internal object BookNames {
    const val MAIN = "main"
    const val MAX = 8
    fun filename(id: String): String = if (id == MAIN) "shanji.db" else {
        require(UUID.fromString(id).toString() == id)
        "ledger-$id.db"
    }
    fun key(id: String, key: String) = if (id == MAIN) key else "${id}_$key"
    fun checkName(name: String, all: List<LedgerInfo>, edit: String? = null): String {
        val value = name.trim()
        require(value.length in 1..16 && value.none(Char::isISOControl)) { "账本名称请填写 1 到 16 个字" }
        require(all.none { it.id != edit && it.name.equals(value, true) }) { "已经有同名账本" }
        return value
    }
}

/** Stable ids keep databases, local suggestions, rollback files and preferences separate.
 * Never use user-provided names as filesystem paths. The old database remains the main book. */
object Ledgers {
    private const val CATALOG = "ledger_catalog"
    private val defaults = listOf(LedgerInfo(BookNames.MAIN, "日常账本"))
    @Volatile private var current = BookNames.MAIN
    @Volatile private var entries = defaults
    val generation = mutableIntStateOf(0)
    val primary get() = current == BookNames.MAIN
    val offline get() = BuildConfig.LOCAL_EDITION || !primary
    val active get() = entries.first { it.id == current }
    fun all() = entries
    @Suppress("UNUSED_PARAMETER")
    fun id(context: Context) = current
    fun key(context: Context, key: String) = BookNames.key(id(context), key)
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(CATALOG, Context.MODE_PRIVATE)

    fun load(context: Context) {
        val pref = prefs(context)
        if (!pref.contains("installed")) {
            val upgrading = context.getDatabasePath("shanji.db").exists()
            pref.edit().putBoolean("installed", true).putBoolean("setup", upgrading).apply()
        }
        entries = runCatching {
            Json.decodeFromString<List<LedgerInfo>>(pref.getString("books", null) ?: return@runCatching defaults)
                .also { rows ->
                    require(rows.any { it.id == BookNames.MAIN && !it.archived })
                    rows.forEach { BookNames.filename(it.id) }
                }
        }.getOrDefault(defaults)
        current = entries.firstOrNull { it.id == pref.getString("active", null) && !it.archived }?.id ?: BookNames.MAIN
    }

    private fun save(ctx: Context, list: List<LedgerInfo>) {
        check(prefs(ctx).edit().putString("books", Json.encodeToString(list)).commit()) { "无法保存账本列表" }
        entries = list
    }

    fun create(context: Context, name: String): LedgerInfo {
        require(entries.size < BookNames.MAX) { "最多可保存 8 个账本（含归档）" }
        val item = LedgerInfo(UUID.randomUUID().toString(), BookNames.checkName(name, entries))
        save(context, entries + item)
        return item
    }

    fun rename(ctx: Context, id: String, name: String) {
        val value = BookNames.checkName(name, entries, id)
        save(ctx, entries.map { if (it.id == id) it.copy(name = value) else it })
    }

    fun archive(ctx: Context, item: LedgerInfo) {
        require(item.id != BookNames.MAIN && item.id != current)
        save(ctx, entries.map { if (it.id == item.id) it.copy(archived = !it.archived) else it })
    }

    fun switch(ctx: Context, id: String) {
        require(entries.any { it.id == id && !it.archived })
        if (id == current) return
        val app = ctx.applicationContext
        check(ChatStreamManager.snapshots.value.values.none { it.status == ChatStreamManager.Status.STREAMING }) {
            "请等当前对话完成再切换账本"
        }
        check(prefs(app).edit().putString("active", id).commit()) { "无法切换账本" }
        current = id
        app.getSystemService(NotificationManager::class.java)?.cancelAll()
        WidgetUpdater.hide(app)
        AppStore.init(app)
        generation.intValue++
    }

    fun category(ctx: Context): String = prefs(ctx).getString(key(ctx, "expense"), null) ?: "dining"
    fun setCategory(ctx: Context, value: String) {
        prefs(ctx).edit().putString(key(ctx, "expense"), value).apply()
    }
    fun needsSetup(ctx: Context) = !prefs(ctx).getBoolean(key(ctx, "setup"), false)
    fun complete(ctx: Context) { prefs(ctx).edit().putBoolean(key(ctx, "setup"), true).apply() }
}
