package com.shanji.app.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.db.BudgetSnapshotEntity
import com.shanji.app.data.db.budgetSnapshotId
import com.shanji.app.data.db.toDomain
import com.shanji.app.data.db.toEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.time.YearMonth

/** 预算（月度循环）：scope=total 总预算；scope=category 分类预算（@Serializable：v2 备份要导出，A2） */
@Serializable
data class Budget(
    val scope: String,
    val category: String,
    val amount: Double
)

class BudgetStore(context: Context) {
    /** applicationContext：结转要用 Ledger.monthSummaryDb(context, ...) 下推到 SQL 聚合（A14），
     *  存 applicationContext 而不是 Activity，避免 Store 长期持有界面导致泄漏 */
    private val ctx = context.applicationContext
    private val db = AppDatabase.getInstance(ctx)
    private val dao = db.budgetDao()
    /** 按月快照（A20）：只在"查某月预算 / 改当月预算"时读写，不参与 Flow 观察 */
    private val snapshots = db.budgetSnapshotDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val list = mutableStateListOf<Budget>()

    init {
        scope.launch {
            dao.observeAll().collect { entities ->
                withContext(Dispatchers.Main) {
                    list.clear()
                    list.addAll(entities.map { it.toDomain() })
                    // v1.34：预算改动后刷新「未同步预算」提示（预算卡也靠它重算）
                    AppStore.version.value++
                }
            }
        }
    }

    fun total(): Double = list.firstOrNull { it.scope == "total" }?.amount ?: 0.0

    fun ofCategory(cat: String): Double =
        list.firstOrNull { it.scope == "category" && it.category == cat }?.amount ?: 0.0

    /**
     * 某月某预算目标"当时生效的值"（A20）。
     * 预算表只有一个当前值，改一次历史就没了（11 月改预算后，回头看 10 月的预算也变成新值）。
     * 所以先查 budget_snapshot；没有快照才回落到当前值，并**顺手补一条**该月快照。
     * 按需补、不预生成历史：历史月份数量多且大多不会被回头看，预生成既慢又没意义；
     * 真正的"定格时刻"是第一次有人回头看那个月的时候。
     */
    suspend fun amountAt(ym: YearMonth, scope: String, category: String): Double =
        withContext(Dispatchers.IO) {
            // 快照 id/ym 都用 yyyy-MM（YearMonth.toString() 恰好是 ISO 格式 2026-11）
            val key = ym.toString()
            val target = if (scope == "total") "" else category
            val id = budgetSnapshotId(key, scope, target)
            snapshots.get(id)?.let { return@withContext it.amount }

            val current = currentAmount(scope, target)
            val nowYm = YearMonth.now()
            // 未来月份不落快照：否则"下个月的预算"会被今天这个值冻住，之后改预算反倒不生效。
            if (ym > nowYm) return@withContext current
            // v1.39：历史月没有快照 = 那个月当时没设过预算，必须返回 0。
            // 原来这条路径会拿"今天的预算"补写进历史月的快照并永久定格：
            // 11 月把预算从 3000 改成 5000 后回头看 10 月，10 月就显示 5000，
            // 连带 carryOver（上月结转）一起算错。
            if (ym < nowYm) return@withContext 0.0

            // 只有当前月才落快照（当前月的值就是用户此刻看到的）
            snapshots.upsert(
                BudgetSnapshotEntity(
                    id = id, ym = key, scope = scope, category = target,
                    // A15：updatedAt 取 SyncClock.now()（与 LWW 同一时基），未校准时等价于本机时钟
                    amount = current, updatedAt = SyncClock.now(), deleted = 0
                )
            )
            current
        }

    /** 当前生效值（活跃行）：读库而不是读 list——冷启动状态列表还没回流时会误判成 0 */
    private suspend fun currentAmount(scope: String, category: String): Double =
        dao.listAll().firstOrNull {
            it.scope == scope && (scope == "total" || it.category == category)
        }?.amount ?: 0.0

    /** amount <= 0 表示删除该预算 */
    fun set(scope: String, category: String, amount: Double) {
        val budget = Budget(scope, category, amount)
        // G13：写库走 scope（IO），不再 runBlocking 卡主线程（注意：scope 参数遮蔽了属性，用 this@）
        // D2：notifyChanged 放到写库完成之后，否则小组件读到旧预算
        this@BudgetStore.scope.launch {
            // A15：预算行会进云同步 LWW，updatedAt 必须走统一时基（SyncClock），
            // 否则设备时钟偏快时本地改的预算会永远压过服务端/其它设备
            val now = SyncClock.now()
            val key = YearMonth.now().toString()
            val target = if (scope == "total") "" else category
            if (amount <= 0) {
                dao.softDelete(
                    if (scope == "total") "total" else "cat_$category",
                    now
                )
            } else {
                dao.upsert(budget.toEntity(now))
            }
            // A20：改一次当前值，同时把当月快照也落下来——保证以后回头看这个月看到的
            // 是"这个月当时的预算"，而不是被后续月份改过的当前值。
            // 删除预算也落一条 0：历史月"没预算"同样是历史事实，不能让后来的新预算倒灌回去。
            snapshots.upsert(
                BudgetSnapshotEntity(
                    id = budgetSnapshotId(key, scope, target), ym = key, scope = scope,
                    category = target, amount = if (amount <= 0) 0.0 else amount,
                    updatedAt = now, deleted = 0
                )
            )
            AppStore.notifyChanged()
        }
    }

    /**
     * 上月结余结转额（A20）：上月预算 - 上月实际支出。
     * 返回 null = 上月根本没设预算（无从结转，UI 显示"无结转"而不是"结转 ¥0.00"）。
     * 可能为负 = 上月超支，结转额抵减本月可用额度，由 UI 决定怎么展示。
     * 实际支出用 Ledger.monthSummaryDb 下推到 SQL 聚合（A14）：只回一个 SUM，
     * 不用把整月账单搬进内存；口径与 monthSummary 一致（transfer/adjust 都不计），
     * 与首页「本月支出」对得上。全程只读，不改账、不改 Ledger。
     */
    suspend fun carryOver(ym: YearMonth): Double? = withContext(Dispatchers.IO) {
        val prev = ym.minusMonths(1)
        val budget = amountAt(prev, "total", "")
        if (budget <= 0) return@withContext null
        round2(budget - Ledger.monthSummaryDb(ctx, prev).expense)
    }

    companion object {
        /** 超支阈值默认 1.0：花到预算 100% 就算超支；可调范围 0.5~2.0（提前预警 / 宽松容忍） */
        const val THRESHOLD_DEFAULT = 1.0
        const val THRESHOLD_MIN = 0.5
        const val THRESHOLD_MAX = 2.0
        private const val KEY_THRESHOLD = "budget_alert_threshold"
        /** 与 TxStore 共用应用级标记文件（都是"这台设备的一次性开关"） */
        private const val PREFS = "shanji_flags"
    }

    /**
     * 超支判定阈值（A20）：超支条件是 spent > budget * threshold，判定在 UI 侧做。
     * 拿 context 而不是用构造时的缓存：桌面小组件/提醒广播也会读这个值，它们各自有 context。
     */
    fun threshold(context: Context): Double {
        val v = context.getSharedPreferences(com.shanji.app.data.Ledgers.key(context, PREFS), Context.MODE_PRIVATE)
            .getFloat(KEY_THRESHOLD, THRESHOLD_DEFAULT.toFloat()).toDouble()
        // 夹紧：老数据/手改 SharedPreferences 都可能塞进范围外的值，读时统一收口
        return v.coerceIn(THRESHOLD_MIN, THRESHOLD_MAX)
    }

    /** 写入阈值，范围 0.5~2.0（超出的值夹到边界，不报错——设置项用滑块本来就不会越界） */
    fun setThreshold(context: Context, v: Double) {
        context.getSharedPreferences(com.shanji.app.data.Ledgers.key(context, PREFS), Context.MODE_PRIVATE).edit()
            .putFloat(KEY_THRESHOLD, v.coerceIn(THRESHOLD_MIN, THRESHOLD_MAX).toFloat())
            .apply()
    }

    /** 恢复备份（A2）：按 id upsert——本地已有同 id 覆盖、没有则插入；备份之外的预算一律不动 */
    fun restoreAll(items: List<Budget>) {
        if (items.isEmpty()) return
        this@BudgetStore.scope.launch {
            val now = SyncClock.now()
            items.forEach { dao.upsert(it.toEntity(now)) }
            AppStore.notifyChanged()
        }
    }

    /** 撤销恢复（A7）：以恢复前快照整体回滚——快照外的预算软删（墓碑供同步传播），快照内覆盖写回 */
    fun replaceAll(items: List<Budget>) {
        this@BudgetStore.scope.launch {
            val now = SyncClock.now()
            val entities = items.map { it.toEntity(now) }
            val keep = entities.mapTo(HashSet()) { it.id }
            dao.listAll().forEach { if (it.id !in keep) dao.softDelete(it.id, now) }
            entities.forEach { dao.upsert(it) }
            AppStore.notifyChanged()
        }
    }
}
