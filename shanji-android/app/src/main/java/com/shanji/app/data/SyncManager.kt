package com.shanji.app.data

import androidx.room.withTransaction

import android.content.Context
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.net.ApiFactory
import com.shanji.app.data.net.AuthRequest
import com.shanji.app.data.net.PullData
import com.shanji.app.data.net.PushRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

data class SyncReport(val pushed: Int, val pulled: Int)

/**
 * v1.34：本地尚未同步到云端的各类数据笔数。
 *
 * 账单看 dirty 位；账户/预算/固定支出每次同步都全量推，没有 dirty 位，
 * 所以统一用「本地 updatedAt > 上次成功同步水位」判断——两者都走 SyncClock 同一时基。
 */
data class PendingSync(
    val txs: Int = 0,
    val accounts: Int = 0,
    val budgets: Int = 0,
    val fixeds: Int = 0,
    val personal: Int = 0
) {
    val total: Int get() = txs + accounts + budgets + fixeds + personal
}

/**
 * 登录 + 云同步：
 * 同步顺序固定 push(dirty 行 + 账户 + 预算) → pull(since=lastSyncAt) → LWW 合并 → dirty 清零。
 * 合并规则：远端 updatedAt 严格大于本地才覆盖（本地更新则保留）。
 */
object SyncManager {

    private const val PREFS = "shanji_auth"

    private const val TAG = "SHANJI"

    /** v1.34.1：首次同步发现「云端 0 笔、本机有账」时置位，提示用户显式重传 */
    private const val KEY_CLOUD_EMPTY_HINT = "cloudEmptyHint"

    /**
     * 单轮 pull 行数达到这个量级就认为"这一轮可能不是全部"（A16）。
     * 服务端 pull 没有分页参数（也不能改服务端），一次就返回 since 之后的全部行，
     * 所以续拉的价值不是"翻页"，而是补上**本次拉取窗口内**别的设备又写进来的行。
     */
    private const val PULL_ROUND_ROWS = 500

    /** 续拉最多 20 轮：服务端 serverTime 万一不前进，这里也不能变成死循环 */
    private const val PULL_MAX_ROUNDS = 20

    /** LWW 落库分片大小：几千行一次性灌库会把 IO 线程占满一整段，分片 + yield 让出（A16） */
    private const val APPLY_CHUNK = 200

    /** 自动同步的最小间隔：5 分钟（A17） */
    private const val AUTO_SYNC_INTERVAL = 5 * 60 * 1000L

    /** 同步互斥：自动同步与「立即同步」按钮可能撞在同一刻，并发同步会互相踩水位/脏标记 */
    private val syncLock = Mutex()

    /**
     * v1.34：同步/登出后让「未同步提示」重新取数。
     * 账户/预算/固定支出的行本身没变（只是水位变了），Room 的 Flow 不会重新发射，
     * 所以需要一个显式的版本号让 UI 的 LaunchedEffect 重算。
     */
    val revision = androidx.compose.runtime.mutableStateOf(0)

    private fun bumpRevision() {
        revision.value = revision.value + 1
    }

    /** autoSync 的静默执行作用域（失败只写日志，不惊动用户） */
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 把技术错误翻译成用户能懂的话（UX：绝不暴露状态码/英文术语）。
     * 单点映射，登录/注册/同步统一走这里（DX：新增错误只需改这一处）。
     */
    fun friendlyError(t: Throwable): String = when {
        // Retrofit 非 2xx（服务端用 HTTP 状态码表达业务错误，如登录 401）：
        // 优先用服务端已有的人话 message，取不到再按状态码兜底
        t is retrofit2.HttpException -> {
            val serverMsg = runCatching {
                org.json.JSONObject(t.response()?.errorBody()?.string() ?: "").optString("message")
            }.getOrNull().orEmpty()
            val technical = listOf("size", "blank", "must", "Exception", "http", "valid")
            when {
                serverMsg.isBlank() -> when (t.code()) {
                    401 -> "账号或密码不对，再检查一下"
                    409 -> "这个用户名已被注册了，换一个试试"
                    400 -> "输入的内容不符合要求，检查一下"
                    429 -> "操作太频繁了，歇一会儿再试"
                    in 500..599 -> "服务器开了小差，稍后再试"
                    else -> "操作没成功，稍后再试"
                }
                // 校验类英文/术语 message 翻译成人话
                technical.any { serverMsg.contains(it, ignoreCase = true) } &&
                serverMsg.contains("username", ignoreCase = true) ->
                    "用户名至少 3 个字符"
                technical.any { serverMsg.contains(it, ignoreCase = true) } &&
                serverMsg.contains("password", ignoreCase = true) ->
                    "密码至少 6 位"
                technical.any { serverMsg.contains(it, ignoreCase = true) } ->
                    "输入的内容不符合要求，检查一下"
                else -> serverMsg
            }
        }
        // 服务端业务 message（Bean Validation / BizException）
        t.message?.contains("username size") == true ||
        t.message?.contains("password size") == true ||
        t.message?.contains("must not be blank") == true ->
            "用户名至少 3 个字符，密码至少 6 位"
        t.message?.contains("已被注册") == true || t.message?.contains("已存在") == true ->
            "这个用户名已被注册了，换一个试试"
        t.message?.contains("用户名或密码") == true ->
            "账号或密码不对，再检查一下"
        t.message?.contains("尚未登录") == true ->
            "请先登录"
        // 不暴露内部证书信息，不在校验失败时改走 HTTP。
        t is javax.net.ssl.SSLException -> "无法验证服务器安全连接，请检查设备时间或更新闪记"
        // 网络层
        t is java.net.UnknownHostException || t.message?.contains("Unable to resolve") == true ->
            "连不上服务器，检查网络后重试"
        t is java.net.ConnectException || t.message?.contains("Failed to connect") == true ||
        t.message?.contains("timed out") == true || t is java.net.SocketTimeoutException ->
            "连不上服务器，稍后再试"
        // 服务端 5xx（ApiResponse code!=0 时 message 为空）
        t.message?.isEmpty() == true || t.message == "服务器内部错误" ->
            "服务器开了小差，稍后再试"
        else -> t.message?.takeIf { it.isNotBlank() && !it.contains("Exception") && !it.contains("http")
            } ?: "操作没成功，稍后再试"
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private var credentials: SessionVault? = null

    @Synchronized
    private fun vault(context: Context) =
        credentials ?: SessionVault(prefs(context.applicationContext)).also { credentials = it }

    fun token(context: Context): String? = if (com.shanji.app.data.Ledgers.offline) null else vault(context).read()?.token

    fun username(context: Context): String = if (com.shanji.app.data.Ledgers.offline) "" else vault(context).read()?.username.orEmpty()

    fun isLoggedIn(context: Context): Boolean = token(context) != null

    fun lastSyncAt(context: Context): Long = prefs(context).getLong("lastSyncAt", 0)

    /** 上次自动同步时间（A17）：只用于限流，不参与同步水位（水位是 lastSyncAt） */
    fun lastAutoSyncAt(context: Context): Long = prefs(context).getLong("lastAutoSyncAt", 0)

    /**
     * v1.34.1：「云端为空、本机有账」提示。
     *
     * 触发条件严格限定在**本设备对该账号的第一次同步**：since=0、没有脏账单、
     * 拉取回来的账单也是 0 笔，而本机还有活跃账单——这几乎只可能是换机/恢复后
     * 本地还带着旧账号的「已同步」状态，云端却是新账号。
     * 不自动上传：只提示，由用户点「重传本机数据」显式确认，避免把本机数据误传进别人的账号。
     */
    fun cloudEmptyHint(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CLOUD_EMPTY_HINT, false)

    private fun setCloudEmptyHint(context: Context, on: Boolean) {
        if (prefs(context).getBoolean(KEY_CLOUD_EMPTY_HINT, false) == on) return
        prefs(context).edit().putBoolean(KEY_CLOUD_EMPTY_HINT, on).apply()
        bumpRevision()
    }

    /**
     * v1.33：本地尚未推送到云端的账单笔数，供预算跑道标注「含 N 笔未同步账单」。
     *
     * 未登录时直接返回 0：没有云端账号就没有「云端数字」可比，
     * 这时候提示「未同步」只会让用户误以为丢了数据，反而制造焦虑。
     * 查询失败也按 0 兜底——这只是提示，不能因为一次读库失败影响记账主流程。
     * 只数 deleted=0 的行：软删墓碑同样 dirty=1，但它已经不在账本里，算进去会多报。
     */
    suspend fun pendingDirty(context: Context): Int = withContext(Dispatchers.IO) {
        if (!isLoggedIn(context)) return@withContext 0
        runCatching {
            AppDatabase.getInstance(context).txDao().countDirtyActive()
        }.getOrDefault(0)
    }

    /**
     * v1.34：账户/预算/固定支出的未同步笔数（已登录才统计，口径见 [PendingSync]）。
     *
     * 只数 deleted=0 的活跃行：软删墓碑已经不在界面上，算进去只会让提示数字虚高。
     * 查询失败按 0 兜底——这是提示，不能影响页面主流程。
     */
    suspend fun pendingAll(context: Context): PendingSync = withContext(Dispatchers.IO) {
        if (!isLoggedIn(context)) return@withContext PendingSync()
        val since = lastSyncAt(context)
        runCatching {
            val db = AppDatabase.getInstance(context)
            PendingSync(
                txs = db.txDao().countDirtyActive(),
                accounts = db.accountDao().countUnsyncedSince(since),
                budgets = db.budgetDao().countUnsyncedSince(since),
                fixeds = db.recurringDao().countUnsyncedSince(since),
                personal = db.personalDao().pending(PersonalStore.scope(context)).first()
            )
        }.getOrDefault(PendingSync())
    }

    private fun saveSession(context: Context, token: String, username: String) {
        vault(context).save(username, token)
        bumpRevision()
        com.shanji.app.ui.widget.MealWidgetProvider.refresh(context)
    }

    fun logout(context: Context) {
        vault(context).clear()
        sessionEnded(context)
    }

    private fun sessionEnded(context: Context) {
        // A15：上一个账号校准出的服务端时基不能带进下一个账号（不同后端实例/账号可能不同源）
        SyncClock.reset()
        // 未同步提示随登录态消失/重现
        bumpRevision()
        com.shanji.app.ui.widget.MealWidgetProvider.refresh(context)
    }

    /** 注册并登录；失败抛出的 message 已是人话（见 friendlyError） */
    suspend fun register(context: Context, username: String, password: String): Unit =
        withContext(Dispatchers.IO) {
            runCatching {
                val resp = ApiFactory.auth(context)
                    .register(AuthRequest(username, password))
                if (resp.code != 0 || resp.data == null) {
                    error(resp.message.ifEmpty { "" })
                }
                saveSession(context, resp.data.token, resp.data.username)
            }.getOrElse { throw Exception(friendlyError(it)) }
        }

    suspend fun login(context: Context, username: String, password: String): Unit =
        withContext(Dispatchers.IO) {
            runCatching {
                val resp = ApiFactory.auth(context)
                    .login(AuthRequest(username, password))
                if (resp.code != 0 || resp.data == null) {
                    error(resp.message.ifEmpty { "" })
                }
                saveSession(context, resp.data.token, resp.data.username)
            }.getOrElse { throw Exception(friendlyError(it)) }
        }

    /** 连通性测试（登录页按钮用）；失败 message 已是人话 */
    suspend fun testConnection(context: Context): String = withContext(Dispatchers.IO) {
        runCatching {
            val health = ApiFactory.sync(context).health()
            if (health.status == "UP") "连接成功：${health.service}" else "连接失败，稍后再试"
        }.getOrElse { friendlyError(it) }
    }

    /**
     * v1.34.1：fullResync=true 时先把本机全部账单重新标脏再推。
     *
     * 场景：文件级恢复/换机后本地行还是 dirty=0，而云端账号是新的或已被清空，
     * 普通同步会一直「推送 0 / 拉取 0」，数据永远上不去。
     * 标脏放在同步锁内，避免与自动同步并发踩同一批行。
     */
    suspend fun syncNow(context: Context, fullResync: Boolean = false): Result<SyncReport> = withContext(Dispatchers.IO) {
        if (Ledgers.offline) return@withContext Result.failure(Exception("本机账本不参与同步"))
        val session = vault(context).read() ?: return@withContext Result.failure(Exception("请先登录"))
        runCatching {
            // 串行化：自动同步和手动同步撞车时排队，不并发写同一批行
            syncLock.withLock {
                doSync(context, session, fullResync)
            }
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { t ->
                // D14：同步时 token 过期（401）→ 自愈：清掉失效会话，
                // 提示重新登录（friendlyError 里 401 的通用文案是给登录页的，这里要场景化）
                if (t is retrofit2.HttpException && t.code() == 401 && vault(context).clear(session)) {
                    sessionEnded(context)
                    Result.failure(Exception("登录已过期，请重新登录"))
                } else {
                    Result.failure(Exception(friendlyError(t)))
                }
            }
        )
    }

    /**
     * 云同步自动触发（A17）：启动、关键写操作后、回到前台时各调一次即可。
     * 只在登录状态下、且距上次自动同步超过 5 分钟才真的发请求——
     * 每记一笔账都打网络既费流量电量，又会把服务端 LWW 打成一串无意义的覆盖。
     * 手动「立即同步」按钮保留：用户想"现在就要"的时候不能让他等 5 分钟。
     * reason 只用于日志（launch / afterWrite / resume），排查"这次同步是谁触发的"。
     * 失败静默：自动同步不该在用户记账时弹「同步失败」，只写日志；要看结果请用「立即同步」。
     */
    fun autoSync(context: Context, reason: String) {
        if (!isLoggedIn(context)) return
        val now = System.currentTimeMillis()
        if (now - lastAutoSyncAt(context) < AUTO_SYNC_INTERVAL) return
        // 先落时间再发请求：启动 + resume 两个入口常在同一秒进来，
        // 先把时间写进去，第二次进来就被限流挡住，避免同一刻发两次同步。
        prefs(context).edit().putLong("lastAutoSyncAt", now).apply()
        val appCtx = context.applicationContext   // 协程里可能比 Activity 活得久
        io.launch {
            syncNow(appCtx).fold(
                onSuccess = { android.util.Log.i(TAG, "autoSync($reason) 完成 push=${it.pushed} pull=${it.pulled}") },
                onFailure = { android.util.Log.w(TAG, "自动同步未完成") }
            )
        }
    }

    /** 真正的同步流程：push → pull（可续拉）→ 分片 LWW 合并 → 清脏标记 + 落水位 */
    private suspend fun doSync(context: Context, session: UserSession, fullResync: Boolean): SyncReport {
        val account = session.username
        val bearer = "Bearer " + session.token
        val vault = vault(context)
        fun checkSession() = check(vault.read() === session) { "账号已切换，请重新同步" }
        checkSession()
        val db = AppDatabase.forBook(context, BookNames.MAIN)
        val api = ApiFactory.sync(context)

        // v1.34.1：重传模式——先把本机全部账单标脏，随后 listDirty() 才会带上它们。
        // 必须放在登录校验之后：未登录时不能擅自改库。
        // v1.39：标脏同时**留回滚快照**。markAllDirty 会把 updatedAt 抬到 now，
        // 若本轮 push 因断网/超时失败，这批行会一直以"本地最新"身份存在，
        // 下一次普通 autoSync（用户无感）就会把它们推上去覆盖其它设备的更新——
        // 重传的授权被悄悄延续到了后续所有同步。
        var revertState: Map<String, Pair<Long, Int>>? = null
        if (fullResync) {
            revertState = db.txDao().listAllWithDeleted().associate { it.id to (it.updatedAt to it.dirty) }
            db.txDao().markAllDirty(SyncClock.now())
            bumpRevision()
        }

        // 1) push：脏账单 + 全量账户/预算/固定支出（列表很小，全量推由服务端 LWW 裁决）
        val dirty = db.txDao().listDirty()
        val pushStart = System.currentTimeMillis()
        val pushResp = try {
            val request = PushRequest(
                txs = dirty,
                accounts = db.accountDao().listAllWithDeleted(),
                budgets = db.budgetDao().listAllWithDeleted(),
                fixeds = db.recurringDao().listAllWithDeleted()
            )
            checkSession()
            api.push(bearer, request)
        } catch (e: Exception) {
            revertAfterFailedResync(db, revertState)
            throw e
        }
        if (pushResp.code != 0) {
            revertAfterFailedResync(db, revertState)
            error(pushResp.message.ifEmpty { "推送失败" })
        }
        // A15：push 成功后用服务端回传时间校准 LWW 时钟（rtt 用本地发起→收到的耗时估算）。
        // 为什么必须校准：LWW 比较必须两端同源，否则设备时钟偏快会永远赢（远端更新拉不下来）、
        // 偏慢则本地改动被服务端覆盖。calibrate 只改本地偏移量，不动系统时钟。
        checkSession()
        val offsetBefore = SyncClock.offset()
        SyncClock.calibrate(pushResp.data?.serverTime ?: 0L, System.currentTimeMillis() - pushStart)
        // v1.39：校准后把本地已有行的 updatedAt 平移到服务端时基。
        // 不这么做的话：设备时钟比服务端快 10 分钟时，旧行带着"未来时间"，
        // 之后对它的编辑 updatedAt 反而更小，服务端 existingUpdated >= incoming 直接丢弃，
        // 本地 dirty 又被清掉 → 这笔编辑永远上不了云（远端更新也永远拉不下来）。
        rebaseUpdatedAt(db, SyncClock.offset() - offsetBefore)

        // 2) pull：since 增量（现有逻辑）+ 客户端侧续拉（A16）。
        // 服务端 pull 是 `where updatedAt > since`，没有 limit/offset 参数，一次就返回全部行，
        // 所以这里做不出"服务端分页"；能做到的是：一轮拉满 500 行时，用本次返回的 serverTime
        // 作为新的 since 再补一轮，把"本次拉取窗口里别的设备又写进来的行"收掉，直到没有新东西。
        // serverTime 由服务端在查询**之前**取（System.currentTimeMillis()），可安全当新水位：
        // 查询期间/之后写入的行 updatedAt 必然 > serverTime，下一轮会再拉一次，不会漏。
        var since = lastSyncAt(context)
        // v1.39：上一轮有「结账月的远端变更被跳过」时，本轮从那个点重拉。
        // 不这么做的话，会跳过后把水位推过去，那一行（含远端删除）就再也拉不下来——
        // 别的设备上删了锁定月的一笔，本机永远留着，账实不符。
        // 30 天上限：锁定月不可变，长期挂着这扇窗只会让每轮都全量重拉。
        val deferredFrom = prefs(context).getLong("syncDeferredFrom", 0L)
        val deferredAlive = deferredFrom > 0L &&
            System.currentTimeMillis() - deferredFrom < 30L * 24 * 3600 * 1000
        if (deferredAlive && deferredFrom < since) since = deferredFrom
        var skippedMinTs = 0L
        val firstSync = since == 0L
        var pulledTxs = 0
        var round = 0
        while (true) {
            round++
            checkSession()
            val pullStart = System.currentTimeMillis()
            val pullResp = api.pull(bearer, since)
            val pullRtt = System.currentTimeMillis() - pullStart
            if (pullResp.code != 0 || pullResp.data == null) {
                error(pullResp.message.ifEmpty { "拉取失败" })
            }
            val data: PullData = pullResp.data

            // A15：pull 成功后同样校准（每天多次同步可把偏移持续拉回服务端时基）。
            // 注意 lastSyncAt 继续保持**服务端时基**（就是 data.serverTime 本身），
            // 不要换成 SyncClock.now()——水位要和 pull 的 since 条件同源，否则会多拉或漏拉。
            checkSession()
            SyncClock.calibrate(data.serverTime, pullRtt)
            applyPull(db, data)?.let { minTs ->
                // 记下被月结拦下的最早一行：下一轮从这个点重拉（见上面的 deferredFrom）
                skippedMinTs = if (skippedMinTs == 0L) minTs else minOf(skippedMinTs, minTs)
            }   // 3) LWW 合并（分片落库，避免长时间独占 IO 线程）
            checkSession()
            pulledTxs += data.txs.size

            // 4) 水位逐轮落库：这一轮已完整应用，断在下一轮也不会重复拉这一轮的数据
            val advanced = data.serverTime > since
            if (advanced) {
                prefs(context).edit().putLong("lastSyncAt", data.serverTime).apply()
                since = data.serverTime
            }
            val rows = data.txs.size + data.accounts.size + data.budgets.size + data.fixeds.size
            // 续拉条件：拉满一页 + 服务端时间确实前进 + 未到轮数上限（防死循环）
            val continuePull = rows >= PULL_ROUND_ROWS && advanced && round < PULL_MAX_ROUNDS
            if (!continuePull) break
        }

        // 6) 结账月跳过记录：有就记下最早一条的时间戳（下轮从它重拉），
        //    这一轮一条都没跳过说明早就落地了，把窗口清掉。
        prefs(context).edit()
            .putLong("syncDeferredFrom", if (skippedMinTs > 0L) skippedMinTs else 0L)
            .apply()

        // v1.34.1：首次同步「云端 0 笔 + 本机有账」→ 提示重传；
        // 有脏行走过 push、或用户显式重传成功，提示自然消失。
        val cloudWasEmpty = firstSync && dirty.isEmpty() && pulledTxs == 0 && db.txDao().count() > 0
        checkSession()
        if (fullResync) {
            setCloudEmptyHint(context, false)
        } else if (cloudWasEmpty) {
            setCloudEmptyHint(context, true)
        } else if (dirty.isNotEmpty()) {
            setCloudEmptyHint(context, false)
        }

        // 5) 本地脏标记清零
        // v1.38：只清「推送期间没再被编辑」的行。原来按 id 无差别清脏：push 耗时几秒里
        // 用户改了其中一笔 → 该行 dirty=1 被抹掉，新改动永不再上传（且 pull 可能覆盖它）。
        if (dirty.isNotEmpty()) {
            dirty.chunked(500).forEach { batch ->
                db.withTransaction {
                    checkSession()
                    batch.forEach { db.txDao().acknowledge(it.id, it.updatedAt) }
                }
            }
        }

        AppStore.notifyChanged()
        // 水位变了但行没变，主动通知「未同步提示」重算（否则刚同步完还挂着旧数字）
        bumpRevision()
        checkSession()
        val personal = PersonalStore.exchange(db, account, fullResync) { request ->
            checkSession()
            val response = api.personal(bearer, request)
            checkSession()
            if (response.code != 0 || response.data == null) error(response.message.ifBlank { "手记同步失败" })
            response.data
        }
        if (personal.pulled > 0) com.shanji.app.ui.widget.MealWidgetProvider.refresh(context)
        return SyncReport(dirty.size + personal.pushed, pulledTxs + personal.pulled)
    }

    /**
     * LWW 合并（A16 分片）：规则不变——远端 updatedAt 严格大于本地才覆盖，相等保留本地。
     * 分片 + yield 的原因：一次拉回几千行时，逐行 get/insert 会长时间占住同一个 IO 线程
     * （表现为启动后台同步时列表滚动发涩）；按 200 行一片让出一次，让其它 IO 任务能插进来。
     * 每条 get/insert 本身是独立事务，不构成一个大事务，因此不会长时间锁库。
     */
    /** v1.30 D4：这一笔所属月份是否已结账（远端不能覆盖/新增） */
    private suspend fun isLockedTs(db: AppDatabase, ts: Long): Boolean {
        val ym = java.time.Instant.ofEpochMilli(ts).atZone(java.time.ZoneId.systemDefault())
            .toLocalDate().let { "%04d-%02d".format(it.year, it.monthValue) }
        return db.monthLockDao().find(ym)?.let { it.unlockTrail.isBlank() } ?: false
    }

    /**
     * v1.39：重传失败时回滚被抬高的 updatedAt（连 dirty 一起还原）。
     * 逐行写即可：只在失败路径跑一次，量小；单行失败也继续，别让回滚本身把同步搞崩。
     */
    private suspend fun revertAfterFailedResync(
        db: AppDatabase,
        state: Map<String, Pair<Long, Int>>?
    ) {
        if (state.isNullOrEmpty()) return
        for ((id, v) in state) {
            runCatching { db.txDao().restoreSyncState(id, v.first, v.second) }
        }
        android.util.Log.w(TAG, "重传失败，已回滚 ${state.size} 行的 updatedAt")
    }

    /**
     * v1.39：把本地已落库的行按 delta 平移到服务端时基。
     *
     * 只在偏移真的变了（≥2s）时执行：网络抖动会让每次校准差几十毫秒，
     * 每次都平移等于每轮同步都把全表改写一遍，白白触发小组件刷新。
     */
    private suspend fun rebaseUpdatedAt(db: AppDatabase, delta: Long) {
        if (delta == 0L || kotlin.math.abs(delta) < 2000L) return
        db.txDao().shiftUpdatedAt(delta)
        db.accountDao().shiftUpdatedAt(delta)
        db.budgetDao().shiftUpdatedAt(delta)
        db.budgetSnapshotDao().shiftUpdatedAt(delta)
        db.recurringDao().shiftUpdatedAt(delta)
        android.util.Log.i(TAG, "时基平移 ${delta}ms：本地 updatedAt 已对齐服务端时钟")
    }

    private suspend fun applyPull(db: AppDatabase, data: PullData): Long? {
        // v1.39：返回被「结账月」拦下的最早一条时间戳。调用方据此让下一轮从这个点重拉，
        // 否则别的设备对锁定月的改动（尤其是删除）会因水位越过而永久丢失。
        var skippedMin: Long? = null
        data.txs.chunked(APPLY_CHUNK).forEach { chunk ->
            for (r in chunk) {
                // v1.30 D4：月结锁定是本地账目口径的承诺，远端一条 LWW 覆盖就能把它推翻。
                // 锁定月既不允许被覆盖，也不允许被新增（否则锁定月合计会变）。
                if (isLockedTs(db, r.ts)) {
                    skippedMin = skippedMin?.let { minOf(it, r.updatedAt) } ?: r.updatedAt
                    continue
                }
                val local = db.txDao().get(r.id)
                if (local == null || r.updatedAt > local.updatedAt) {
                    // dirty=0：刚从服务端拉下来的行不是本地待推的变更。
                    // type/fee 都是整行落库（TxEntity 序列化自带），adjust 与手续费不会被过滤
                    db.txDao().insert(r.copy(dirty = 0))
                } else if (r.updatedAt == local.updatedAt &&
                    r.copy(dirty = 0) != local.copy(dirty = 0)
                ) {
                    // v1.39 平局：两端同一毫秒各改一版。服务端 merge 是 existingUpdated >= incoming
                    // → 平局留服务端；客户端原来也平局留本地 → 两台设备永久各持一版，谁也说不清哪版算。
                    // 这里不按方向覆盖（那会静默丢掉用户刚做的编辑），而是把本地版标脏并抬时间戳重推一次，
                    // 让下一轮同步用一个确定的新时间分出胜负。
                    db.txDao().markDirtyRepush(local.id, SyncClock.now())
                }
            }
            yield()
        }
        data.accounts.chunked(APPLY_CHUNK).forEach { chunk ->
            for (r in chunk) {
                val local = db.accountDao().get(r.id)
                // v1.39：这三类回到「严格大于才覆盖」——平局时按方向覆盖会静默改掉用户刚设的账户/预算，
                // 跌幅远大于"暂时各持一版"（它们下一次编辑就会重新推上去）。
                if (local == null || r.updatedAt > local.updatedAt) {
                    db.accountDao().insert(r)
                }
            }
            yield()
        }
        data.budgets.chunked(APPLY_CHUNK).forEach { chunk ->
            for (r in chunk) {
                val local = db.budgetDao().get(r.id)
                if (local == null || r.updatedAt > local.updatedAt) {
                    db.budgetDao().upsert(r)
                }
            }
            yield()
        }
        data.fixeds.chunked(APPLY_CHUNK).forEach { chunk ->
            for (r in chunk) {
                val local = db.recurringDao().get(r.id)
                if (local == null || r.updatedAt > local.updatedAt) {
                    db.recurringDao().upsert(r)   // 含远端软删墓碑（deleted 原样落库）
                }
            }
            yield()
        }
        return skippedMin
    }
}
