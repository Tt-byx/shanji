package com.shanji.app.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.db.toDomain
import com.shanji.app.data.db.toEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import kotlin.random.Random

/* ---------------- 数据模型 ---------------- */
@Serializable
data class Tx(
    val id: String,
    val type: String,          // expense | income | transfer | adjust(账户对账差额，不入收支统计)
    val amount: Double,        // 元，两位小数
    val merchant: String,
    val category: String,
    val note: String = "",
    val ts: Long,              // 毫秒时间戳
    val source: String = "manual",  // manual | share
    val accountId: String = "acc_cash",   // 支出付款/收入进账/转出 账户
    val toAccountId: String = "",          // 转入账户（仅 transfer）
    /** 手续费（A9）：转账/提现/购汇另扣的那笔。0 = 无。转账时从 accountId 额外扣。 */
    val fee: Double = 0.0
)

/** 账户：微信/支付宝/现金/银行卡（@Serializable：v2 备份要连账户一起导出，A2） */
@Serializable
data class Account(
    val id: String,
    val name: String,
    val type: String,          // wechat | alipay | cash | bank
    val initialBalance: Double,
    val isDefault: Boolean,
    val sortOrder: Int = 0
) {
    companion object {
        val TYPE_LABELS = mapOf(
            "wechat" to "微信", "alipay" to "支付宝", "cash" to "现金", "bank" to "银行卡"
        )
    }
}

fun typeLabel(type: String): String = Account.TYPE_LABELS[type] ?: type

data class Cat(
    val key: String, val label: String, val color: Long, val bg: Long
)

object Categories {
    // iOS 系统色板：低饱和、成对浅底，配合 grouped background 分层
    val all = listOf(
        Cat("dining", "餐饮", 0xFFFF9500, 0xFFFFF3E6),
        Cat("transport", "交通", 0xFF30B0C7, 0xFFE5F6F9),
        Cat("shopping", "购物", 0xFFFF2D55, 0xFFFDE8EE),
        Cat("daily", "日用", 0xFF5856D6, 0xFFEBEAFB),
        Cat("entertainment", "娱乐", 0xFFAF52DE, 0xFFF5E9FB),
        Cat("health", "医疗", 0xFFFF3B30, 0xFFFDEAE9),
        Cat("education", "学习", 0xFF34C759, 0xFFE8F8EE),
        Cat("other", "其他", 0xFF8E8E93, 0xFFF2F2F7)
    )

    /**
     * 收入分类（A19）：原来收入/支出共用上面那套 8 个「支出」分类，
     * 收入侧的实际分类维度是废的（工资和外卖都是"其他"）。
     * key 加 in_ 前缀与支出分类彻底分开，避免统计/预算/规则库串台。
     */
    val income = listOf(
        Cat("in_salary", "工资", 0xFF34C759, 0xFFE8F8EE),
        Cat("in_bonus", "奖金", 0xFF30B0C7, 0xFFE5F6F9),
        Cat("in_parttime", "兼职", 0xFF5856D6, 0xFFEBEAFB),
        Cat("in_invest", "理财", 0xFFFF9500, 0xFFFFF3E6),
        Cat("in_reimburse", "报销", 0xFFAF52DE, 0xFFF5E9FB),
        Cat("in_gift", "红包礼金", 0xFFFF2D55, 0xFFFDE8EE),
        Cat("in_other", "其他收入", 0xFF8E8E93, 0xFFF2F2F7)
    )

    /** 按账单类型给对应分类集：收入用收入集，其余（支出/转账/对账）用支出集 */
    fun forType(type: String): List<Cat> = if (type == "income") income else all

    /** 全部已知分类（含收入），用于展示时按 key 反查 */
    private val byKey: Map<String, Cat> = (all + income).associateBy { it.key }

    fun of(key: String): Cat = byKey[key] ?: all.first { it.key == "other" }

    /** 该 key 是否属于收入分类集（统计/预算要把两侧分开） */
    fun isIncomeKey(key: String): Boolean = income.any { it.key == key }
}

/** AI 传来的分类可能是 key（dining）也可能是中文 label（餐饮）→ 合法 key；认不出返回 null（G11） */
fun normalizeCatKey(s: String): String? =
    (Categories.all + Categories.income).firstOrNull { it.key == s || it.label == s }?.key

/**
 * 分类与账单类型对齐（A19）：收入账单必须落在收入分类集，支出账单必须落在支出集。
 * 只在输入类型明确时纠正——比如把支出账单改成收入后，原来的 dining 要换成 in_other，
 * 否则收入统计里会冒出一个"餐饮"。
 */
fun alignCategoryToType(type: String, category: String): String {
    val key = normalizeCatKey(category) ?: return if (type == "income") "in_other" else "other"
    val isIncomeKey = Categories.isIncomeKey(key)
    return when {
        type == "income" && !isIncomeKey -> "in_other"
        type != "income" && isIncomeKey -> "other"
        else -> key
    }
}

/**
 * AI 入参统一收口（U2+D8）：type 只认 expense/income/transfer（非法→expense），
 * category 归一为合法 key（认不出→other）。所有 AI 触发的记账入口都必须过这里，
 * 避免脏值入库后脱离收支统计/分类统计/预算。
 */
fun sanitizeAiTx(type: String, category: String): Pair<String, String> {
    val t = if (type in setOf("expense", "income", "transfer", "adjust")) type else "expense"
    // A19：分类集与类型对齐——收入账单给 in_* 分类，支出账单给支出分类
    return t to alignCategoryToType(t, category)
}

fun round2(n: Double): Double = Math.round(n * 100) / 100.0

/**
 * 统一时间源（A15 / v1.21）：凡是会参与云同步 LWW 比较的时间戳，两端必须同源。
 *
 * 现状坑：本地行 updatedAt 用 System.currentTimeMillis()（设备时钟），
 * 服务端 TxRepo 写入/回传的 updatedAt 与服务端时钟同源；同步时直接拿两个不同源的毫秒值比大小——
 * 设备时钟偏快就"永远赢"（远端更新永远拉不下来），偏慢则本地改动被远端覆盖。
 * 时基不统一，LWW 就退化成"谁的时钟准谁赢"，而不是"谁改得晚谁赢"。
 *
 * 这里留一个单点入口：所有写库的 updatedAt 取 [now]()，同步层再用服务端回传时间校准偏移，
 * 两端就对齐到同一个时基上了。未校准时 offset = 0，等价于本机时钟，行为与旧代码完全一致。
 */
object SyncClock {
    /** 服务端时钟 - 本机时钟（毫秒）。0 = 尚未校准，此时退化为本机时钟 */
    @Volatile
    private var offsetMs: Long = 0L

    /** 统一的"当前时间"：本机时钟 + 已校准的服务端偏移 */
    fun now(): Long = System.currentTimeMillis() + offsetMs

    /**
     * 用服务端回传的时间校准偏移。serverTime 是服务端本轮处理时取的时钟，
     * rttMs 是往返耗时（能拿到就补偿一半，把误差压到单程网络延迟内）。
     * 只做加减校正、不改系统时钟：App 无权也不该改系统时间。
     * 旧版接口不回传 serverTime（<=0）时直接放弃校准，不做半吊子偏移。
     */
    fun calibrate(serverTime: Long, rttMs: Long = 0L) {
        if (serverTime <= 0) return
        offsetMs = serverTime + rttMs / 2 - System.currentTimeMillis()
    }

    /** 当前偏移（展示/调试用），0 表示尚未校准 */
    fun offset(): Long = offsetMs

    /** 退出登录等场景归零，避免把上一个账号的服务端时基带进下一轮同步 */
    fun reset() { offsetMs = 0L }
}

fun newTx(
    type: String, amount: Double, merchant: String, category: String,
    note: String = "", ts: Long = System.currentTimeMillis(), source: String = "manual",
    accountId: String = "acc_cash", toAccountId: String = "", fee: Double = 0.0
): Tx = Tx(
    id = "tx_" + UUID.randomUUID().toString().take(8),
    type = type, amount = round2(amount), merchant = merchant.trim().take(30),
    category = category, note = note.trim().take(100), ts = ts, source = source,
    accountId = accountId, toAccountId = toAccountId, fee = round2(fee)
)

/* ---------------- 存储层：Room 数据库 + Compose 状态 ----------------
 * 对外 API（txs/add/update/remove/restore/removeMany/clear/replaceAll/exportJson/seedDemo）保持不变，
 * 内部由 tx.json 文件改为 Room；UI 调用点无需改动。
 * v1.21 新增批量写入口 setCategory/setAccount（多选后一条 UPDATE 改完，不再逐条 update）。 */
/**
 * v1.31 N2：批量写操作的真实结果。
 * affected = 真正写进库的条数；blocked = 因所在月份已结账被拦下的条数。
 * 界面必须按这个报数，不能再按"用户选了几条"报成功（假成功比失败更伤信任）。
 */
data class BatchOutcome(
    val affected: Int,
    val blocked: Int,
    /** 真正生效的 id（撤销只该还原这些，不能把被拦下的也写回） */
    val affectedIds: List<String> = emptyList()
)

class TxStore(context: Context) {
    private val ctx = context.applicationContext
    private val prefs = context.getSharedPreferences("shanji_flags", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    /** 导出专用：默认值也写出来（见 exportJson 注释），读旧文件仍走上面的 json */
    private val backupJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val dao = AppDatabase.getInstance(context).txDao()
    /** v1.26 账务底座：月结锁定（锁定月的账单不允许增删改） */
    private val lockDao = AppDatabase.getInstance(context).monthLockDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val txs = mutableStateListOf<Tx>()

    init {
        // 首次安装的一次性工作（文件迁移 + 演示数据 80 行入库）放 IO 且顺序执行，
        // 避免主线程 runBlocking 卡启动/掉帧，也避免迁移与播种竞态
        scope.launch {
            migrateLegacyFile(context)
            if (!prefs.getBoolean("seeded", false)) seedDemo()
        }
        // 数据库 -> 状态列表（单向数据流，所有写操作经由 Room 触发刷新）
        scope.launch {
            dao.observeAll().collect { list ->
                withContext(Dispatchers.Main) {
                    txs.clear()
                    txs.addAll(list.map { it.toDomain() })
                    // 数据真正到达才 bump：统计页 remember(version) 据此重算
                    AppStore.version.value++
                }
            }
        }
    }

    /** tx.json 存量数据一次性导入 Room，原文件改名 .bak 保留作回滚保险 */
    private fun migrateLegacyFile(context: Context) {
        if (prefs.getBoolean("migrated_to_room", false)) return
        val file = context.getFileStreamPath("tx.json")
        if (!file.exists()) {
            prefs.edit().putBoolean("migrated_to_room", true).apply()
            return
        }
        val ok = runBlocking {
            val list = runCatching {
                json.decodeFromString<List<Tx>>(file.readText())
            }.getOrNull()
            // 解析失败不能静默吞：原来 getOrDefault(emptyList()) 之后照旧改名并置 migrated，
            // 用户的旧账从此消失、也不会再重试，只剩一个没人知道的 .bak。
            if (list == null) return@runBlocking false
            if (list.isNotEmpty() && dao.count() == 0) {
                dao.insertAll(list.filter { !isLocked(ymOf(it.ts)) }.map { it.toEntity() })
            }
            file.renameTo(context.getFileStreamPath("tx.json.bak"))
            true
        }
        // 失败时一个标记都不置：下次启动保留原文件再试
        if (!ok) return
        prefs.edit().putBoolean("migrated_to_room", true).apply()
        // 已有存量数据的用户不再被播种演示数据
        prefs.edit().putBoolean("seeded", true).apply()
    }

    // 写操作全部走 IO 协程：主线程只改 UI，Room 写入由 observeAll 流回刷。
    // notifyChanged 必须在写库完成之后调用（D2）：先通知会让小组件读到旧数据。
    // updatedAt 一律取 SyncClock.now()（A15）：它和云同步比较用的时基同源，
    // 未校准时等于本机时钟，所以这次替换对现网行为零影响。
    private fun ymOf(ts: Long): String =
        java.time.Instant.ofEpochMilli(ts).atZone(java.time.ZoneId.systemDefault())
            .toLocalDate().let { "%04d-%02d".format(it.year, it.monthValue) }

    // 锁定 = 行存在且尚未解锁（unlockTrail 为空）。解锁不删行，留痕才不会丢。
    private suspend fun isLocked(ym: String): Boolean =
        lockDao.find(ym)?.let { it.unlockTrail.isBlank() } ?: false

    /**
     * D4 交互修（v1.30）：锁定月被拦截时要让用户看见。
     * 原来只写 Log.w——用户点了保存、账没变、界面毫无反应，账务产品里这是最伤信任的 bug。
     */
    fun notifyLocked(ym: String) {
        val label = if (ym.length >= 7) "${ym.substring(0, 4)}年${ym.substring(5)}月" else ym
        scope.launch(Dispatchers.Main) {
            android.widget.Toast.makeText(
                ctx, "$label 已结账，这笔账单不能改", android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    /** 某笔账单所在月份是否已锁定（给 SyncManager / AccountStore / CSV 导入这些旁路入口用） */
    suspend fun isMonthLocked(ts: Long): Boolean = isLocked(ymOf(ts))

    /**
     * v1.31 N2：把写操作的真实结果交回调用方。
     *
     * 为什么必须回调：这些函数都是 fire-and-forget 的 IO 协程，原来界面在调用**之前**就弹
     * 「已删除/已修改 N 笔」，被月结拦下时用户看到的是假成功。现在界面等这个回调再报数。
     * 回调切到主线程（Toast/Snackbar 只能在主线程）。
     */
    private suspend fun <T> deliver(value: T, cb: ((T) -> Unit)?) {
        if (cb != null) withContext(Dispatchers.Main) { cb(value) }
    }

    fun add(tx: Tx, onDone: ((Boolean) -> Unit)? = null) {
        scope.launch {
            // 写库异常也必须回调：原来 insert 抛异常时协程直接死掉、onDone 永不触发，
            // 等待方（对账补差额 addAndWait）会永久挂起、待复核项停在 pending。
            val ok = runCatching {
                // v1.26：月结锁定——锁定月的账单不允许增删改
                if (isLocked(ymOf(tx.ts))) {
                    notifyLocked(ymOf(tx.ts))
                    false
                } else {
                    dao.insert(tx.toEntity(updatedAt = SyncClock.now()))
                    AppStore.notifyChanged()
                    true
                }
            }.getOrElse { e ->
                android.util.Log.e("TxStore", "add 失败：${e.message}", e)
                false
            }
            deliver(ok, onDone)
        }
    }
    /**
     * v1.31 #7：等待写库结果的挂起版本。
     * 对账"补差额"必须先确认 adjust 真的写进去了，才能把待复核项标 accepted；
     * 原来 fire-and-forget → 账户已删/月份已锁时跳过写入却照样标成功，差额永远没人处理。
     */
    suspend fun addAndWait(tx: Tx): Boolean =
        kotlinx.coroutines.CompletableDeferred<Boolean>().also { d ->
            add(tx) { d.complete(it) }
        }.let { d ->
            // 超时兜底：写库若因磁盘/锁异常没能回调，这里也不能把调用方挂死
            kotlinx.coroutines.withTimeoutOrNull(10_000L) { d.await() } ?: false
        }

    fun update(tx: Tx, notifyLock: Boolean = true, onDone: ((Boolean) -> Unit)? = null) {
        scope.launch {
            // v1.26 / v1.30 D4：锁定月的账单不允许增删改——**新旧月份都要校验**，
            // 否则把 11 月（已锁定）的账单日期改成 12 月就绕过去了，11 月的合计被动过。
            val stored = dao.get(tx.id)?.toDomain()
            if (stored == null) {
                // 目标行已不在库里（被删 / 同步墓碑 / 未落库）：UPDATE 影响 0 行却照报成功，
                // 用户以为改了、账没变。
                deliver(false, onDone)
                return@launch
            }
            val oldYm = ymOf(stored.ts)
            val newYm = ymOf(tx.ts)
            if (oldYm != newYm && isLocked(oldYm)) {
                if (notifyLock) notifyLocked(oldYm)
                deliver(false, onDone)
                return@launch
            }
            if (isLocked(newYm)) {
                if (notifyLock) notifyLocked(newYm)
                deliver(false, onDone)
                return@launch
            }
            dao.update(tx.toEntity(updatedAt = SyncClock.now()))
            AppStore.notifyChanged()
            deliver(true, onDone)
        }
    }
    fun remove(id: String, notifyLock: Boolean = true, onDone: ((Boolean) -> Unit)? = null) {
        scope.launch {
            // v1.26：月结锁定——锁定月的账单不允许增删改
            val tx = dao.get(id)?.toDomain()
            if (tx != null && isLocked(ymOf(tx.ts))) {
                if (notifyLock) notifyLocked(ymOf(tx.ts))
                deliver(false, onDone)
                return@launch
            }
            dao.delete(id, SyncClock.now())
            AppStore.notifyChanged()
            deliver(true, onDone)
        }
    }
    /** 撤销删除（A7）：把软删墓碑置回活跃——数据层早已留了墓碑，这里补上回滚入口 */
    fun restore(id: String) {
        scope.launch {
            // v1.30 D4：撤销删除也不能把锁定月的账单复活
            val stored = dao.get(id)?.toDomain()
            if (stored != null && isLocked(ymOf(stored.ts))) {
                notifyLocked(ymOf(stored.ts))
                return@launch
            }
            dao.restore(id, SyncClock.now())
            AppStore.notifyChanged()
        }
    }
    /** 批量软删（A7 导入撤销 / v1.21 多选删除）：只动给定 id，其余账单与墓碑都不受影响 */
    fun removeMany(ids: List<String>, onDone: ((BatchOutcome) -> Unit)? = null) {
        if (ids.isEmpty()) { onDone?.invoke(BatchOutcome(0, 0)); return }
        scope.launch {
            // v1.26：月结锁定——跳过已锁定月的账单，其余照旧删
            val unlocked = ids.filter { id ->
                dao.get(id)?.toDomain()?.let { !isLocked(ymOf(it.ts)) } ?: true
            }
            val blocked = ids.size - unlocked.size
            if (unlocked.isNotEmpty()) {
                dao.deleteMany(unlocked, SyncClock.now())
                AppStore.notifyChanged()
            }
            // N2：无论删没删都要回调真实结果（原来全被拦时直接 return，界面照报成功）
            deliver(BatchOutcome(unlocked.size, blocked, unlocked), onDone)
        }
    }
    fun clear(onDone: ((BatchOutcome) -> Unit)? = null) {
        scope.launch {
            // v1.30 D4：整库清空不能连带把已结账月份清掉（否则锁定月的合计直接归零）
            // v1.38：锁判定必须查库。原来读内存 txs，冷启动/回流还没到时会得到空集，
            // 于是走 softClear 把已结账月份一并软删，墓碑还会被同步推上云端。
            val all = dao.listAll().map { it.toDomain() }
            val lockedRows = all.filter { isLocked(ymOf(it.ts)) }
            val targets = all.filter { !isLocked(ymOf(it.ts)) }.map { it.id }
            if (lockedRows.isNotEmpty()) {
                // 分片删除：上千笔一条 IN (...) 会超过旧机 SQLite 的变量上限
                val now = SyncClock.now()
                targets.chunked(500).forEach { dao.deleteMany(it, now) }
                notifyLocked(ymOf(lockedRows.first().ts))
            } else {
                dao.softClear(SyncClock.now())
            }
            AppStore.notifyChanged()
            // #14：部分成功也要说清楚"清了几笔、留了几笔"，不能笼统说清空失败
            deliver(BatchOutcome(targets.size, lockedRows.size, targets), onDone)
        }
    }
    /**
     * 整库替换（备份恢复 / 演示数据）。
     *
     * dirty：演示数据必须传 0——它们只是给新用户看的样例，带上 dirty=1 会在登录后
     * 被当成本地变更推到云端，再同步到用户其它设备。恢复备份则要默认 1（用户数据需要上传）。
     */
    fun replaceAll(list: List<Tx>, dirty: Int = 1) {
        scope.launch {
            // v1.30 D4：备份恢复也不能动已结账月份——
            // 锁定月的行既不参与"清空"，外部带进来的同名行也不覆盖它。
            // 同 clear()：锁判定查库，不能用还没回流的 txs。
            val all = dao.listAll().map { it.toDomain() }
            val lockedRows = all.filter { isLocked(ymOf(it.ts)) }
            val lockedIds = lockedRows.map { it.id }.toSet()
            if (lockedRows.isEmpty()) {
                dao.softClear(SyncClock.now())
            } else {
                val unlockedIds = all.filter { !isLocked(ymOf(it.ts)) }.map { it.id }
                val now = SyncClock.now()
                unlockedIds.chunked(500).forEach { dao.deleteMany(it, now) }
            }
            val incoming = list.filter { it.id !in lockedIds && !isLocked(ymOf(it.ts)) }
            if (incoming.isNotEmpty()) {
                dao.insertAll(incoming.map { it.toEntity(updatedAt = SyncClock.now(), dirty = dirty) })
            }
            if (lockedRows.isNotEmpty()) notifyLocked(ymOf(lockedRows.first().ts))
            AppStore.notifyChanged()
        }
    }

    /**
     * 批量改分类（v1.21：列表多选后一次改完）。
     *
     * 必须用一条 UPDATE，不能循环 update：逐条要 N 次写库 + N 次 observeAll 失效通知，
     * 选 100 条时回流会把列表刷成幻灯片；批量 UPDATE 只触发一次推送。
     * dirty=1 / updatedAt 与单条写一致，云同步照样能传播。
     *
     * 契约（调用方负责）：批量 SQL 无法按行区分 type，所以调用方要保证选中的账单类型一致；
     * 收入行必须给 in_* 分类、支出行给支出分类（见 [alignCategoryToType]），
     * 混选收支时请分两批调用，否则会出现"收入账单挂着餐饮分类"这种脏数据。
     */
    fun setCategory(ids: List<String>, category: String, onDone: ((BatchOutcome) -> Unit)? = null) {
        if (ids.isEmpty()) { onDone?.invoke(BatchOutcome(0, 0)); return }
        scope.launch {
            // v1.26：月结锁定——跳过已锁定月的账单
            val unlocked = ids.filter { id ->
                dao.get(id)?.toDomain()?.let { !isLocked(ymOf(it.ts)) } ?: true
            }
            val blocked = ids.size - unlocked.size
            if (unlocked.isNotEmpty()) {
                dao.setCategoryMany(unlocked, category, SyncClock.now())
                AppStore.notifyChanged()
            }
            deliver(BatchOutcome(unlocked.size, blocked, unlocked), onDone)
        }
    }

    /**
     * 批量改账户（v1.21：整批"微信"记错了，一次改成"支付宝"）。
     * 只动付款/进账那一侧（accountId），不改 toAccountId——转入账户是 transfer 的专属字段，
     * 批量改账户不该把转账目标也顺手改掉。
     */
    fun setAccount(ids: List<String>, accountId: String, onDone: ((BatchOutcome) -> Unit)? = null) {
        if (ids.isEmpty()) { onDone?.invoke(BatchOutcome(0, 0)); return }
        scope.launch {
            // v1.26：月结锁定——跳过已锁定月的账单
            val unlocked = ids.filter { id ->
                dao.get(id)?.toDomain()?.let { !isLocked(ymOf(it.ts)) } ?: true
            }
            val blocked = ids.size - unlocked.size
            if (unlocked.isNotEmpty()) {
                dao.setAccountMany(unlocked, accountId, SyncClock.now())
                AppStore.notifyChanged()
            }
            deliver(BatchOutcome(unlocked.size, blocked, unlocked), onDone)
        }
    }

    /** 导入（CSV 等）：只新增不存在的行，不覆盖已有账单 */
    fun addAll(list: List<Tx>, onDone: ((BatchOutcome) -> Unit)? = null) {
        if (list.isEmpty()) { onDone?.invoke(BatchOutcome(0, 0)); return }
        scope.launch {
            // v1.30 D4：CSV 行自带日期，可以落在已结账月份 —— 导入也要过锁
            val blocked = list.filter { isLocked(ymOf(it.ts)) }
            val allowed = list - blocked
            if (blocked.isNotEmpty()) notifyLocked(ymOf(blocked.first().ts))
            if (allowed.isNotEmpty()) {
                // v1.39：导入不能覆盖库里已有的同 id 行（那可能是用户手改过的），走 IGNORE
                dao.insertAllIgnore(allowed.map { it.toEntity(updatedAt = SyncClock.now()) })
                AppStore.notifyChanged()
            }
            // N2：导入提示要按实际写进库的条数报（锁定月被跳过的不能算进"已导入"）
            deliver(BatchOutcome(allowed.size, blocked.size, allowed.map { it.id }), onDone)
        }
    }
    /**
     * 导出 v2 备份（A2）：账单 + 账户/预算/固定支出。
     * 旧版只导账单，恢复后账户归属退化成现金、预算与固定支出全丢——备份形同虚设。
     * 三个 Store 的 list 都是已回流的 Compose 状态，此处只读快照，线程安全。
     * encodeDefaults：默认值也要写出来——否则 version 被省掉，备份文件不自描述
     * （恢复侧靠"首字符是不是 ["来区分 v1/v2，但人打开文件应该能看出是哪一版）。
     */
    fun exportJson(): String = backupJson.encodeToString(
        BackupManager.BackupV2(
            txs = txs.toList(),
            accounts = AppStore.accounts.list.toList(),
            budgets = AppStore.budgets.list.toList(),
            fixeds = AppStore.recurring.list.toList()
        )
    )

    /** 演示数据：近 42 天，每天 1~3 笔，固定种子可复现；并标记已初始化 */
    fun seedDemo() {
        prefs.edit().putBoolean("seeded", true).apply()
        val rnd = Random(20261008)
        val list = mutableListOf<Tx>()
        val today = LocalDate.now()
        val now = LocalDateTime.now()
        val food = listOf("瑞幸咖啡", "美团外卖", "学校二食堂", "蜜雪冰城", "兰州拉面")
        val foodNote = listOf("下午提神", "加班晚餐", "午饭", "和室友拼单", "晚饭")
        val maxHour = if (now.hour <= 8) 8 else now.hour - 1
        for (d in 0 until 42) {
            val n = 1 + rnd.nextInt(3)
            repeat(n) {
                val date = today.minusDays(d.toLong())
                var hour = 8 + rnd.nextInt(13)
                if (d == 0 && hour > maxHour) hour = maxHour
                val ts = date.atTime(hour, rnd.nextInt(60))
                    .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                val r = rnd.nextDouble()
                val merchant: String
                val cat: String
                val amount: Double
                val note: String
                when {
                    r < 0.42 -> { merchant = food.random(rnd); cat = "dining"; amount = 6.0 + rnd.nextDouble() * 40; note = foodNote.random(rnd) }
                    r < 0.62 -> { merchant = listOf("地铁通勤", "公交", "共享单车").random(rnd); cat = "transport"; amount = 1.5 + rnd.nextDouble() * 6.5; note = "" }
                    r < 0.78 -> { merchant = listOf("美团外卖", "学校二食堂").random(rnd); cat = "dining"; amount = 12.0 + rnd.nextDouble() * 28; note = "备注：外卖" }
                    r < 0.88 -> { merchant = listOf("屈臣氏", "淘宝", "拼多多").random(rnd); cat = "shopping"; amount = 19.0 + rnd.nextDouble() * 149; note = "备注：日用品" }
                    r < 0.95 -> { merchant = listOf("腾讯视频会员", "网易云黑胶", "Steam").random(rnd); cat = "entertainment"; amount = 15.0 + rnd.nextDouble() * 83; note = "" }
                    else -> { merchant = listOf("校园超市", "水果店").random(rnd); cat = "daily"; amount = 9.0 + rnd.nextDouble() * 46; note = "" }
                }
                val src = if (rnd.nextDouble() > 0.5) "share" else "manual"
                list.add(newTx("expense", amount, merchant, cat, note, ts, src))
            }
        }
        // 每月 1 号生活费收入
        for (m in 0..1) {
            val date = today.withDayOfMonth(1).minusMonths(m.toLong())
            val ts = date.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            list.add(newTx("income", 2500.0, "生活费", "other", "爸妈打的生活费", ts))
        }
        replaceAll(list, dirty = 0)
    }
}

/** 全局存储单例：MainActivity 与 ShareCaptureActivity 都可能先启动，各自 onCreate 时初始化 */
object AppStore {
    lateinit var store: TxStore
        private set
    lateinit var accounts: AccountStore
        private set
    lateinit var budgets: BudgetStore
        private set
    /** v1.26 目标实体 */
    lateinit var goals: GoalStore
        private set

    /** v1.29 Agent 技能 / Playbook */
    lateinit var skills: SkillStore
        private set

    lateinit var recurring: RecurringStore
        private set
    private lateinit var appContext: android.content.Context

    /** 账单数据版本：txs 每次从 Room 刷新 +1，统计页 remember(它) 避免无关重组重算 */
    val version = androidx.compose.runtime.mutableStateOf(0)

    private val initLock = Any()
    private val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun init(context: android.content.Context) {
        // MainActivity 与 ShareCaptureActivity 可并发进入（D6）：加锁防止
        // 双入口同时看到 isInitialized=false 而重复建库/重复补记周期账单
        synchronized(initLock) {
            appContext = context.applicationContext
            if (!this::store.isInitialized) store = TxStore(context.applicationContext)
            if (!this::accounts.isInitialized) accounts = AccountStore(context.applicationContext)
            if (!this::budgets.isInitialized) budgets = BudgetStore(context.applicationContext)
            if (!this::goals.isInitialized) goals = GoalStore(context.applicationContext)
            if (!this::skills.isInitialized) skills = SkillStore(context.applicationContext)
            // v1.30 D5：预算确认弹层由 MainActivity 渲染，这里只把 context 交过去
            com.shanji.app.data.PendingConfirm.init(context.applicationContext)
            if (!this::recurring.isInitialized) {
                recurring = RecurringStore(context.applicationContext)
                // 启动时补记周期账单：涉及写库，放 IO 协程避免拖慢首帧，也不裸开线程
                storeScope.launch {
                    runCatching { RecurringScheduler.checkAndRun(store, accounts, recurring) }
                }
            }
        }
        // 主动式 AI 推送：每次启动重排闹钟（周报/超支/到期），关掉 App 也会按时弹
        runCatching { ProactiveAi.schedule(appContext) }
        // U6：一次性清掉 v1.17 旧 insight_ 前缀缓存（换前缀后只不再读、永不删）
        runCatching { MonthlyReportStore.clearLegacyInsight(appContext) }
        notifyChanged()
    }

    /** 数据变化后刷新桌面小组件快照 */
    fun notifyChanged() {
        if (::appContext.isInitialized) WidgetUpdater.update(appContext)
    }
}
