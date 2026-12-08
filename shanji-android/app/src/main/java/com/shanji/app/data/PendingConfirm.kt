package com.shanji.app.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import com.shanji.app.data.db.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 预算目标与落库（v1.30 D5 抽出）。
 *
 * 抽出来的原因：确认弹层放在 ChatScreen 尾部实测**没有渲染**（那片区域的组合没被触发），
 * 而 MainActivity 顶层已经有 Snackbar 宿主、记账弹层等，弹层放在那里一定看得见。
 * 于是把「怎么算/怎么落库」放进数据层，ChatScreen 只负责投递待确认项。
 */
object BudgetApply {

    /** 预算目标的说法（总预算 / 某分类预算） */
    fun label(scope: String, catKey: String): String =
        if (scope == "category") "${Categories.of(catKey).label}预算" else "总预算"

    /** 真正落库，返回（回执文案, 撤销动作） */
    fun set(scope: String, catKey: String, amount: Double): Pair<String, (() -> Unit)?> {
        if (scope == "category") {
            val old = AppStore.budgets.list.firstOrNull {
                it.scope == "category" && it.category == catKey
            }?.amount
            AppStore.budgets.set("category", catKey, amount)
            val undo: () -> Unit = {
                AppStore.budgets.set("category", catKey, old ?: 0.0) // amount<=0 即删除
            }
            return "已设置${Categories.of(catKey).label}预算 ¥${fmtAmount(amount)}（月度循环）" to undo
        }
        val old = AppStore.budgets.total()
        AppStore.budgets.set("total", "", amount)
        return "已设置总预算 ¥${fmtAmount(amount)}（月度循环）" to { AppStore.budgets.set("total", "", old) }
    }
}

/**
 * 一条待用户确认的预算设置（v1.30 D5：非自动档不再免确认直接落库）。
 * v1.31 #9/#8：带上 conversationId 并整体落盘——进程被杀不丢，切会话不错位。
 */
@Serializable
data class PendingBudgetConfirm(
    val scope: String,
    val catKey: String,
    val amount: Double,
    val callId: String = "",
    /** 发起这次建议的会话；空串 = 老数据/无会话限制 */
    val convId: String = "",
    val at: Long = System.currentTimeMillis()
)

/** v1.31 D5：非自动档的订阅扫描也要"先确认再扫"，不再是死路 */
@Serializable
data class PendingSubscribeConfirm(
    val callId: String = "",
    val convId: String = "",
    val at: Long = System.currentTimeMillis()
)

/**
 * v1.34：AI 改账待确认项（原先是 ChatScreen 里的内存对象）。
 *
 * [tx] 是进入待确认态时的整行快照，确认时仍按库里当前值叠加字段（见 ChatScreen 的字段级逻辑），
 * 快照只用于展示与撤销时回填旧值。Tx 本身 @Serializable，所以整个队列可以直接进 SharedPreferences。
 */
@Serializable
data class PendingTxPatch(
    val tx: Tx,
    val category: String? = null,
    val amount: Double? = null,
    val merchant: String? = null,
    val callId: String = "",
    val convId: String = "",
    /** 同一笔的重复建议合并时，后来的 callId 也要一起回写审计 */
    val extraCallIds: List<String> = emptyList(),
    val at: Long = System.currentTimeMillis()
)

/** v1.34：AI 删账待确认项（落盘原因同 [PendingTxPatch]） */
@Serializable
data class PendingTxDelete(
    val tx: Tx,
    val callId: String = "",
    val convId: String = "",
    val at: Long = System.currentTimeMillis()
)

/**
 * 待确认项的投递箱：ChatScreen 投递、MainActivity/ChatScreen 渲染弹层。
 *
 * 用全局 Compose 状态而不是把状态挂在页面上：弹层必须在"看得见"的地方组合，
 * 而 AI 动作的执行发生在 ChatScreen 内部的回调里。
 *
 * v1.31 #9：整个投递箱落 SharedPreferences（JSON）。原来只在内存里，
 * 进程被系统杀掉后待确认项消失、审计永远 pending、「待办 N」常亮——审批工作台不能这样。
 */
object PendingConfirm {

    val budgets = mutableStateListOf<PendingBudgetConfirm>()
    val subscribes = mutableStateListOf<PendingSubscribeConfirm>()
    /** v1.34：改账/删账队列也放进全局投递箱，切页/切会话/杀进程都不丢 */
    val txUpdates = mutableStateListOf<PendingTxPatch>()
    val txDeletes = mutableStateListOf<PendingTxDelete>()

    private const val PREFS = "shanji_pending_confirm"
    private const val KEY = "items_v1"
    /** 超过 24 小时的待确认项不再弹：用户早忘了当时在聊什么，弹出来只会更困惑 */
    private const val MAX_AGE_MS = 24 * 3600_000L

    private var appContext: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // v1.39：encodeDefaults=true 必须开。四个待确认项都写成 `at: Long = System.currentTimeMillis()`，
    // 而默认的 encodeDefaults=false 会把"值等于默认表达式"的字段整个省掉——
    // 创建与序列化常在同一毫秒，于是 at 被省略；反序列化又用当时的 now 补上，
    // fresh() 永远算成"刚发生"，几天前的 AI 写操作待确认项仍会被当成新项弹出来。
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    private data class Box(
        val budgets: List<PendingBudgetConfirm> = emptyList(),
        val subscribes: List<PendingSubscribeConfirm> = emptyList(),
        // 新字段必须有默认值：老版本 App 落下的 JSON 里没有这两个键，反序列化不能因此失败
        val txUpdates: List<PendingTxPatch> = emptyList(),
        val txDeletes: List<PendingTxDelete> = emptyList()
    )

    fun init(context: Context) {
        appContext = context.applicationContext
        load()
    }

    /** 启动时恢复（幂等：重复 init 不重复加） */
    private fun load() {
        val ctx = appContext ?: return
        if (budgets.isNotEmpty() || subscribes.isNotEmpty() ||
            txUpdates.isNotEmpty() || txDeletes.isNotEmpty()
        ) return
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return
        val box = runCatching { json.decodeFromString<Box>(raw) }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        // v1.39：缺失(0)/未来时间（时钟回拨）一律当过期，宁可少弹一次也不误放旧待确认项
        fun fresh(at: Long) = at > 0L && at <= now + 60_000L && now - at < MAX_AGE_MS
        // 过期项直接丢弃前先把对应审计结掉：否则审计会永远停在 pending，待办角标常亮
        box.budgets.filterNot { fresh(it.at) }.forEach { settle(it.callId, "rejected") }
        box.subscribes.filterNot { fresh(it.at) }.forEach { settle(it.callId, "rejected") }
        box.txUpdates.filterNot { fresh(it.at) }.forEach { p ->
            (listOf(p.callId) + p.extraCallIds).forEach { settle(it, "rejected") }
        }
        box.txDeletes.filterNot { fresh(it.at) }.forEach { settle(it.callId, "rejected") }
        budgets.addAll(box.budgets.filter { fresh(it.at) })
        subscribes.addAll(box.subscribes.filter { fresh(it.at) })
        txUpdates.addAll(box.txUpdates.filter { fresh(it.at) })
        txDeletes.addAll(box.txDeletes.filter { fresh(it.at) })
    }

    private fun persist() {
        val ctx = appContext ?: return
        runCatching {
            val raw = json.encodeToString(
                Box(budgets.toList(), subscribes.toList(), txUpdates.toList(), txDeletes.toList())
            )
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, raw).apply()
        }
    }

    /* ---------------- 预算 ---------------- */

    fun addBudget(b: PendingBudgetConfirm) {
        budgets.add(b)
        persist()
    }

    /** 取当前会话可处理的队首预算项（空 convId 兼容老数据） */
    fun nextBudget(convId: String?): PendingBudgetConfirm? =
        budgets.firstOrNull { it.convId.isBlank() || convId == null || it.convId == convId }

    fun dropBudgetAt(index: Int) {
        if (index in budgets.indices) {
            budgets.removeAt(index)
            persist()
        }
    }

    /* ---------------- 订阅扫描 ---------------- */

    fun addSubscribe(s: PendingSubscribeConfirm) {
        subscribes.add(s)
        persist()
    }

    fun nextSubscribe(convId: String?): PendingSubscribeConfirm? =
        subscribes.firstOrNull { it.convId.isBlank() || convId == null || it.convId == convId }

    fun dropSubscribe(s: PendingSubscribeConfirm) {
        subscribes.removeAll { it.callId == s.callId && it.at == s.at && it.convId == s.convId }
        persist()
    }

    /* ---------------- 改账 / 删账 ---------------- */

    /**
     * 投递一条改账建议；同一笔、同会话、同目标字段的重复建议合并到队首那条。
     *
     * @return true = 合并进了已有项（调用方据此把审计写成"已合并"而不是再记一条 new）
     */
    fun addTxUpdate(p: PendingTxPatch): Boolean {
        val idx = txUpdates.indexOfFirst {
            it.tx.id == p.tx.id && it.convId == p.convId &&
                it.category == p.category && it.amount == p.amount && it.merchant == p.merchant
        }
        if (idx >= 0) {
            val e = txUpdates[idx]
            txUpdates[idx] = e.copy(
                extraCallIds = (e.extraCallIds + p.callId).filter { it.isNotBlank() }.distinct()
            )
            persist()
            return true
        }
        txUpdates.add(p)
        persist()
        return false
    }

    fun dropTxUpdates(items: List<PendingTxPatch>) {
        txUpdates.removeAll(items.toSet())
        persist()
    }

    fun addTxDelete(d: PendingTxDelete) {
        txDeletes.add(d)
        persist()
    }

    fun dropTxDeletes(items: List<PendingTxDelete>) {
        txDeletes.removeAll(items.toSet())
        persist()
    }

    /** 回写审计决定（失败静默：审计不能拦住用户操作） */
    fun settle(callId: String, decision: String) {
        val ctx = appContext ?: return
        if (callId.isBlank()) return
        scope.launch {
            runCatching {
                AppDatabase.getInstance(ctx).toolCallDao().decideByCallId(callId, decision)
                TodoBadge.bump()
            }
        }
    }
}
