package com.shanji.app.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.db.toDomain
import com.shanji.app.data.db.toEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs

/* 账户存储：Room + Compose 状态，与 TxStore 同模式 */
class AccountStore(context: Context) {
    // 保存 applicationContext（A5）：删账户要跨表处理账单（txDao 批量改归属）、判断"还有没有账单"、
    // 读"是否已种过默认账户"的标记——这些都是账户表之外的能力。用 applicationContext 而不是
    // Activity context，避免 Store 单例长期持有 Activity 造成内存泄漏。
    private val ctx = context.applicationContext
    private val db = AppDatabase.getInstance(ctx)
    private val dao = db.accountDao()
    private val txDao = db.txDao()
    private val lockDao = db.monthLockDao()
    private val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val list = mutableStateListOf<Account>()

    init {
        scope.launch {
            dao.observeAll().collect { entities ->
                withContext(Dispatchers.Main) {
                    list.clear()
                    list.addAll(entities.map { it.toDomain() })
                    // v1.34：账户改动后让「未同步账户」提示与相关统计重新取数
                    AppStore.version.value++
                }
            }
        }
        // 首次安装补种 4 条默认账户（A12：必须只种一次，见 seedDefaultsOnce）
        scope.launch { seedDefaultsOnce() }
    }

    /**
     * A12：默认账户只在**首次安装**种一次。
     * 旧逻辑用 `dao.count() == 0` 当"全新安装"的判据——用户把 4 个默认账户全删光后 count() 也是 0，
     * 重启又被补种回来（删了又长，且新账户 updatedAt 是"最新"，云同步后其它设备也跟着复活）。
     * 现在的判据是两道：
     * ① SharedPreferences 的 seeded_accounts 标记 —— 本机种过一次就永不再种；
     * ② 表里连墓碑都没有（listAllWithDeleted 为空）—— 升级用户由 MIGRATION_1_2 种过 4 条、
     *    删过账户的用户留了软删墓碑，两者都不会被误判成首次安装。
     */
    private suspend fun seedDefaultsOnce() {
        if (prefs.getBoolean(KEY_SEEDED, false)) return
        if (dao.listAllWithDeleted().isEmpty()) seedDefaults()
        prefs.edit().putBoolean(KEY_SEEDED, true).apply()
    }

    // G13：写库走 scope（IO），不再 runBlocking 卡主线程
    private suspend fun seedDefaults() {
        // D10：种子数据 updatedAt=0 —— 只是出厂默认值，不应在同步 LWW 里
        // 被当成"最新变更"去覆盖其它设备/服务端已有的同 id 账户
        val defaults = listOf(
            Account("acc_wechat", "微信", "wechat", 0.0, false, 0),
            Account("acc_alipay", "支付宝", "alipay", 0.0, false, 1),
            Account("acc_cash", "现金", "cash", 0.0, true, 2),
            Account("acc_bank", "银行卡", "bank", 0.0, false, 3)
        )
        dao.insertAll(defaults.map { it.toEntity(0L) })
    }

    fun defaultId(): String =
        list.firstOrNull { it.isDefault }?.id ?: list.firstOrNull()?.id ?: "acc_cash"

    fun nameOf(id: String): String = list.firstOrNull { it.id == id }?.name ?: "现金"

    fun of(id: String): Account? = list.firstOrNull { it.id == id }

    fun add(name: String, type: String, initialBalance: Double) {
        val acc = Account(
            id = "acc_" + UUID.randomUUID().toString().take(8),
            name = name.trim().take(12), type = type,
            initialBalance = initialBalance, isDefault = false,
            // D11：取现有最大 sortOrder+1（list.size 在冷启动未回流时是 0，会撞第一条）
            sortOrder = (list.maxOfOrNull { it.sortOrder } ?: -1) + 1
        )
        // A15：账户行参与云同步 LWW，updatedAt 走统一时基（SyncClock），不用裸本机时钟
        scope.launch { dao.insert(acc.toEntity(SyncClock.now())) }
    }

    fun update(account: Account) {
        scope.launch {
            dao.update(account.copy(name = account.name.trim().take(12)).toEntity(SyncClock.now()))
        }
    }

    fun remove(id: String) {
        scope.launch { dao.softDelete(id, SyncClock.now()) }
    }

    /**
     * 账户对账（A5 余额核正）：用一笔 type="adjust" 的差额账单，把账面余额校正到用户填的实际余额。
     * 只补差、不改历史账单 —— 用户记得的每一笔消费都还在原处，账户余额却对得上了。
     * 这类账单只影响账户余额（Ledger.accountBalance 把 adjust 计入对应账户），
     * 不进收支统计（Ledger.summary 只认 expense/income，adjust 天然被忽略）。
     *
     * @param actualBalance  用户看到的真实余额（微信/支付宝 App 里显示的）
     * @param currentBalance 本 App 算出来的账面余额
     * amount 是**带符号**的差额（actual - current）：正数=账上少算了要补进来，负数=账上多算了要扣掉，
     * 与其它账单"amount 恒为正"的约定不同，Ledger.accountBalance 必须按 `b += t.amount` 处理。
     */
    fun reconcile(
        accountId: String,
        actualBalance: Double,
        currentBalance: Double,
        ts: Long = System.currentTimeMillis()
    ) {
        val diff = round2(actualBalance - currentBalance)
        // 差额为 0（或小于一分钱）不落账：否则每次打开对账页都会多出一条 ¥0.00 的痕迹
        if (abs(diff) < 0.005) return
        val name = list.firstOrNull { it.id == accountId }?.name
        AppStore.store.add(
            newTx(
                type = "adjust", amount = diff,
                merchant = "账户对账",
                // adjust 不是收入，分类放支出集里的「其他」，避免收入分类集串台（A19 的约束）
                category = alignCategoryToType("adjust", "other"),
                note = "余额核正：账面 ¥${fmtAmount(currentBalance)} → 实际 ¥${fmtAmount(actualBalance)}" +
                    (if (name != null) "（$name）" else ""),
                ts = ts, source = "manual", accountId = accountId
            )
        )
    }

    /**
     * 删除账户前先把账单迁到目标账户（A5）：否则历史账单挂在一个已删账户上，
     * 那部分钱在账户余额/统计里从此不可修，也没有迁移入口。
     * 只改归属，不动金额/分类/时间；已软删的账单（墓碑）不迁——它们本来就不参与统计。
     * 账户自身的 initialBalance 不随迁移带走：删一个还有余额的账户时，总资产本来就会少这部分，
     * 用户可以在迁移后用对账（reconcile）把目标账户校到真实余额，差的那笔自动补上。
     */
    fun removeWithMigrate(id: String, migrateToAccountId: String) {
        // 目标非法（空/等于自己/不是现存账户）：宁可删不掉，也不留下一堆挂在已删账户上的账单。
        // 目标必须来自当前的账户列表——UI 的选择项就是 list 里的行，冷启动未回流时用户也点不到删除。
        if (migrateToAccountId.isBlank() || migrateToAccountId == id ||
            list.none { it.id == migrateToAccountId }
        ) {
            android.util.Log.w(
                "SHANJI",
                "removeWithMigrate 目标账户非法 id=$id to=$migrateToAccountId，已放弃删除"
            )
            return
        }
        scope.launch {
            val now = SyncClock.now()
            migrateTxs(id, migrateToAccountId, now)
            dao.softDelete(id, now)
        }
    }

    /**
     * 账单归属迁移（v1.21 上游已给批量 API）：
     * - 付款/进账一侧（accountId）用 TxDao.setAccountMany 一条 UPDATE 收口，不再逐笔读改写；
     * - 转入方一侧（toAccountId）没有批量 API（setAccountMany 明确只动 accountId），
     *   只能筛出来逐笔 update——转账笔数远少于普通账单，代价可以接受。
     * 两侧都置 dirty=1 + updatedAt=now：迁移后的归属必须能推给服务端，
     * 否则其它设备看到的还是旧账户。
     */
    private suspend fun isLockedYm(ym: String): Boolean =
        lockDao.find(ym)?.let { it.unlockTrail.isBlank() } ?: false

    private fun ymOfTs(ts: Long): String =
        java.time.Instant.ofEpochMilli(ts).atZone(java.time.ZoneId.systemDefault())
            .toLocalDate().let { "%04d-%02d".format(it.year, it.monthValue) }

    private suspend fun migrateTxs(fromId: String, toId: String, now: Long) {
        // v1.30 D4：删账户迁账单原来直连 TxDao，锁了月的账目归属会被整片改掉。
        // 这里只迁**未锁定月份**的活跃账单，锁定月的归属保持原样。
        val active = txDao.listAll().filter { !isLockedYm(ymOfTs(it.ts)) }
        val payerIds = active.filter { it.accountId == fromId }.map { it.id }
        if (payerIds.isNotEmpty()) txDao.setAccountMany(payerIds, toId, now)
        active.filter { it.toAccountId == fromId }.forEach { e ->
            // 同一笔既是付款方又是收款方时（自己转自己），accountId 已被上一步改掉，
            // 这里必须按"已改过"的值写回，否则整行 update 会把它又写回旧账户
            txDao.update(
                e.copy(
                    accountId = if (e.accountId == fromId) toId else e.accountId,
                    toAccountId = toId,
                    updatedAt = now, dirty = 1
                )
            )
        }
    }

    /**
     * 该账户名下还有多少笔账单（含作为转账转入方），删除确认弹窗据此提示"有 N 笔账单"。
     * 读的是已回流的 Compose 状态而不是查库：这是点击弹窗里的同步判断，不能阻塞主线程；
     * 等用户点到账户页时账单流早已回流。冷启动瞬间返回 0 也不会出事——那时用户还进不到这个弹窗。
     */
    fun txCount(accountId: String): Int = runCatching {
        AppStore.store.txs.count { it.accountId == accountId || it.toAccountId == accountId }
    }.getOrDefault(0)

    /** 删除前判断该账户是否有账单（UI 据此提示"有 N 笔账单"并引导迁移，A5） */

    fun setDefault(id: String) {
        scope.launch {
            // 两条 SQL 用同一个时间戳：旧默认行也要带上 updatedAt 才能把"取消默认"同步出去
            val now = SyncClock.now()
            dao.clearDefault(now)
            dao.setDefault(id, now)
        }
    }

    /** 恢复备份（A2）：按 id upsert——本地已有同 id 覆盖、没有则插入；备份之外的账户一律不动 */
    fun restoreAll(items: List<Account>) {
        if (items.isEmpty()) return
        scope.launch {
            val now = SyncClock.now()
            dao.insertAll(items.map { it.toEntity(now) })
        }
    }

    /** 撤销恢复（A7）：以恢复前快照整体回滚——快照外的账户软删（墓碑供云同步传播），快照内覆盖写回 */
    fun replaceAll(items: List<Account>) {
        scope.launch {
            val now = SyncClock.now()
            val entities = items.map { it.toEntity(now) }
            val keep = entities.mapTo(HashSet()) { it.id }
            dao.listAll().forEach { if (it.id !in keep) dao.softDelete(it.id, now) }
            dao.insertAll(entities)
        }
    }

    companion object {
        /** 与 TxStore 共用应用级标记文件 */
        private const val PREFS = "shanji_flags"

        /** A12：默认账户是否已种过的标记（只置一次，之后永不清） */
        private const val KEY_SEEDED = "seeded_accounts"
    }
}
