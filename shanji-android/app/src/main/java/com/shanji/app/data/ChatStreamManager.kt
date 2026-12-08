package com.shanji.app.data

import android.content.Context
import com.shanji.app.data.net.AiChatReq
import com.shanji.app.data.net.ApiFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * 全局 AI 流管理器（规则2：流式管理与视图解耦）：
 * - 按 messageId 持有已收 token 缓冲、状态（streaming/done/error）与订阅（StateFlow）；
 * - 独立于任何组件生命周期：切 Session、最小化、组件销毁只是 UI 取消订阅，
 *   本管理器的读取协程与服务端连接继续存在、缓冲继续追加（规则3）；
 * - 切回时 StateFlow replay 立即渲染已有缓冲并继续实时追加（规则4）；
 * - 断线/杀进程后凭 messageId + offset 向服务端断点续传；任务早已完成则直接拉完整消息（规则5）；
 * - 生成任务归属服务端（POST /chat/task），客户端断开不取消生成（规则1）。
 * 记录仍落本地 Room：以 messageId 为主键幂等入库，重复续传不产生重复消息。
 */
object ChatStreamManager {

    enum class Status { STREAMING, DONE, ERROR }

    data class Snapshot(
        val messageId: String,
        val conversationId: String,
        val text: String,                 // 已收正文缓冲
        val status: Status,
        val act: String? = null,          // 首轮 #ACT# 动作行（正文不含它）
        val allowAct: Boolean = true,     // 二轮不递归动作
        val persisted: Boolean = false,   // 已落库（用于裁剪与去重）
        val order: Long = 0,              // 创建序，保证多任务展示顺序
        val startedAt: Long = 0           // T-4：发起时刻（墙钟），用于算端到端耗时
    )

    private val _snapshots = MutableStateFlow<Map<String, Snapshot>>(emptyMap())
    val snapshots: StateFlow<Map<String, Snapshot>> = _snapshots

    // App 级 scope：UI 销毁不影响读取协程（规则3）
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val actConsumed = mutableSetOf<String>()

    private const val PREF = "shanji_streams"
    private const val KEY_PENDING = "pending" // 未完成任务：messageId|convId|allowAct

    private fun bearer(context: Context): String? =
        SyncManager.token(context)?.let { "Bearer $it" }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /**
     * 启动后台生成任务：POST 拿 messageId → 登记缓冲 → 开读。
     * 返回后 UI 靠 collect [snapshots] 感知气泡与增量。
     * 用 applicationContext，读取协程长生命周期不泄漏 Activity。
     */
    suspend fun start(
        context: Context,
        conversationId: String,
        req: AiChatReq,
        allowAct: Boolean = true
    ): String {
        val app = context.applicationContext
        val resp = runCatching {
            ApiFactory.ai(app).startTask(bearer(app), req)
        }.getOrElse {
            AiUsage.record(app, "chat", false, 0L, SyncManager.friendlyError(it))
            throw Exception(SyncManager.friendlyError(it))
        }
        if (resp.code != 0 || resp.data == null) {
            AiUsage.record(app, "chat", false, 0L, resp.message.ifEmpty { "发起对话失败" })
            error(resp.message.ifEmpty { "发起对话失败" })
        }
        // A-02：这里不再记成功——创建任务≠生成成功，改在 finish 按终态计数（失败会拉高失败次数）
        val id = resp.data
        android.util.Log.d(
            "SHANJI",
            "stream start id=${id.take(8)} conv=${conversationId.take(6)} " +
                "tools=${req.tools?.size ?: 0} allowAct=$allowAct"
        )
        pruneFinished()
        _snapshots.update {
            it + (id to Snapshot(
                messageId = id,
                conversationId = conversationId,
                text = "",
                status = Status.STREAMING,
                allowAct = allowAct,
                order = System.nanoTime(),
                startedAt = System.currentTimeMillis()
            ))
        }
        savePending(app, id, conversationId, allowAct)
        launchReader(app, id)
        return id
    }

    /** 消费首轮动作行（幂等：同一任务只返回一次），等 DONE 后由 UI 调用 */
    fun consumeAct(messageId: String): String? = synchronized(actConsumed) {
        val s = _snapshots.value[messageId] ?: return null
        if (!s.allowAct || s.act == null) return null
        if (!actConsumed.add(messageId)) null else s.act
    }

    /**
     * v1.39：彻底丢弃一条快照（用户长按删除消息时调用）。
     *
     * 原来删除只在 UI 侧记一个 `deletedIds` 下闸，快照仍留在内存里：
     * 切走再切回来时 StateFlow replay 会把它重新加回列表（看起来删了又活了）。
     * 这里把它摘掉，并清掉 pending 与动作消费标记，避免杀进程后恢复成一条幽灵流。
     * 仍处于流式中被删的任务：读协程下一个循环发现快照没了就自行退出，也不会再落库。
     */
    fun drop(context: Context, messageId: String) {
        _snapshots.update { it - messageId }
        synchronized(actConsumed) { actConsumed.remove(messageId) }
        clearPending(context.applicationContext, messageId)
    }

    /**
     * 断线/杀进程恢复（规则5）：把本地记录的未完成任务重新接上，
     * offset=0 → 服务端补发完整内容；服务端任务已完成则直接拉到完整消息。
     */
    fun resumePending(context: Context) {
        val app = context.applicationContext
        // v1.39：读也走同一把锁，避免读到某个 savePending 正在改写的中间态集合
        val set = synchronized(pendingLock) {
            prefs(app).getStringSet(KEY_PENDING, emptySet())?.toSet() ?: emptySet()
        }
        for (entry in set) {
            val parts = entry.split("|")
            if (parts.size < 2) continue
            val id = parts[0]
            val convId = parts[1]
            val allowAct = parts.getOrNull(2) == "1"
            if (_snapshots.value.containsKey(id)) continue
            android.util.Log.d("SHANJI", "stream resume id=${id.take(8)}")
            _snapshots.update {
                it + (id to Snapshot(
                    messageId = id,
                    conversationId = convId,
                    text = "",
                    status = Status.STREAMING,
                    allowAct = allowAct,
                    order = System.nanoTime(),
                    startedAt = System.currentTimeMillis()
                ))
            }
            launchReader(app, id)
        }
    }

    // ---------- 内部 ----------

    private fun launchReader(context: Context, messageId: String) {
        scope.launch {
            var retries = 0
            var lastError: Throwable? = null
            // v1.38：整轮总预算。原来只有「重试 8 次」这一道上限，单次读最长 90s，
            // 合计能把输入框锁住约 12 分钟，屏幕上只有「▍」和三点动画、没有任何错误提示。
            val deadline = System.currentTimeMillis() + 90_000L
            suspend fun giveUp() {
                val err = lastError
                val partial = _snapshots.value[messageId]?.text?.isNotBlank() == true
                val msg = when {
                    partial -> null                        // 有部分内容：降级为完整回复
                    err != null -> SyncManager.friendlyError(err)
                    else -> "网络中断，回复未完成"
                }
                // A-02：没拿到正文的网络失败按失败终态计（有部分内容仍算成功回复）
                finish(context, messageId, msg, failed = msg != null)
            }
            while (true) {
                val snap = _snapshots.value[messageId] ?: return@launch
                if (snap.status != Status.STREAMING) return@launch
                if (System.currentTimeMillis() > deadline) {
                    giveUp()
                    return@launch
                }
                val offset = snap.text.length
                try {
                    val body = ApiFactory.ai(context)
                        .streamTask(bearer(context), messageId, offset.toLong())
                    val sawDone = try {
                        readEvents(context, messageId, body)
                    } finally {
                        body.close()
                    }
                    if (sawDone) return@launch
                    // EOF 未见 done：服务端断开 → 带新 offset 退避重连（断点续传）
                    retries++
                } catch (e: Exception) {
                    lastError = e
                    // v1.38：不可重试的错误（任务过期 404 / 鉴权 401 / 额度 403）立即收尾，
                    // 原来一律重试 8 次，用户只会看到「一直在思考」。
                    if (!retryable(e)) {
                        giveUp()
                        return@launch
                    }
                    retries++
                    android.util.Log.w("SHANJI", "stream read#$retries id=${messageId.take(8)}: ${e.message}")
                }
                if (retries > 8) {
                    giveUp()
                    return@launch
                }
                delay(minOf(500L * retries, 5000L))
            }
        }
    }

    /** 这次失败值不值得重连：4xx（除 408/429）是确定性的，重试只是拖时间 */
    private fun retryable(e: Throwable): Boolean = when (e) {
        is retrofit2.HttpException -> {
            val code = e.code()
            code == 408 || code == 429 || code >= 500
        }
        is java.io.IOException -> true
        else -> true
    }

    /**
     * 读一个 SSE 连接直到结束：event: act|delta|done|expired，data 行按 SSE 规范拼接。
     * 返回是否见过 done/expired（终态）。
     */
    private suspend fun readEvents(context: Context, messageId: String, body: okhttp3.ResponseBody): Boolean {
        val reader = BufferedReader(InputStreamReader(body.source().inputStream(), Charsets.UTF_8))
        var event = ""
        val data = StringBuilder()
        var hasData = false // 不能用 data.isNotEmpty()：首行为空串会丢前导换行
        while (true) {
            val line = reader.readLine() ?: break // EOF
            when {
                line.startsWith("event:") -> event = line.substring(6).trim()
                line.startsWith("data:") -> {
                    if (hasData) data.append('\n')
                    data.append(line.substring(5).removePrefix(" "))
                    hasData = true
                }
                line.isEmpty() -> {
                    when (event) {
                        "act" -> {
                            android.util.Log.d("SHANJI", "stream act id=${messageId.take(8)}")
                            _snapshots.update { m ->
                                m[messageId]?.let { m + (messageId to it.copy(act = data.toString())) } ?: m
                            }
                        }
                        "delta" -> appendText(messageId, data.toString())
                        "done" -> {
                            // A-02：done 的 data 行带 status（{"status":"ok"|"error"}），
                            // 旧服务端不发 data → 解析失败按 "ok" 处理，行为与旧版一致
                            val st = doneStatus(data.toString())
                            // v1.25 补：done 事件带 promptTokens/completionTokens
                            val pt = doneLong(data.toString(), "promptTokens")
                            val ct = doneLong(data.toString(), "completionTokens")
                            finish(context, messageId, null, failed = st == "error", promptTokens = pt, completionTokens = ct)
                            return true
                        }
                        "expired" -> {
                            android.util.Log.w("SHANJI", "stream expired id=${messageId.take(8)}")
                            finish(context, messageId, data.toString().ifBlank { "回复已失效，请重新发送" }, failed = true)
                            return true
                        }
                    }
                    event = ""
                    data.clear()
                    hasData = false
                }
                // ": ping" 保活注释行忽略
            }
        }
        return false
    }

    private fun appendText(messageId: String, delta: String) {
        if (delta.isEmpty()) return
        _snapshots.update { m ->
            m[messageId]?.let { m + (messageId to it.copy(text = it.text + delta)) } ?: m
        }
    }

    /**
     * 终态收尾：先落库（幂等）→ 清 pending → 发布终态。
     * 顺序保证：任意时刻杀进程，pending 与 Room 至少一侧完整，恢复时不会丢也不会重。
     * A-02：[failed] 为失败终态（服务端 status=error，或网络彻底断了没拿到正文）：
     * - AiUsage 在此按终态计数（原来任务创建即记成功，失败次数系统性偏低）；
     * - 消息以 role="error" 落库：UI 照常显示，但 ChatStore.buildMemory 会过滤，错误文案不喂回模型。
     */
    private suspend fun finish(
        context: Context,
        messageId: String,
        failureMsg: String?,
        failed: Boolean,
        promptTokens: Long = 0L,
        completionTokens: Long = 0L
    ) {
        val snap = _snapshots.value[messageId] ?: return
        if (snap.status != Status.STREAMING) return // 幂等：重复终态不再计数/落库（防 AiUsage 双记）
        var text = snap.text
        val isFail = failed || failureMsg != null
        val status: Status = when {
            isFail -> {
                // 失败：已有正文（部分内容/服务端补发的人话错误）直接给人看，没有才兜底一句
                if (text.isBlank()) text = failureMsg ?: "AI 服务开了小差，稍后再试"
                Status.ERROR
            }
            text.isNotBlank() -> Status.DONE                    // 正常完成 或 断线已有部分内容
            snap.act != null -> Status.DONE                     // 只有动作行没正文：空泡交给二轮，不占位
            else -> {
                // v1.29：空回复多半是「模型只调工具没结题」而不是「没听懂」——
                // 别把工具循环耗尽的锅甩给用户的表达，文案改成可执行的下一步。
                text = "这次没得出结论，再问一句试试"             // 空回复：占位只展示不入库
                Status.DONE
            }
        }
        // A-02/T-4：按终态计数，并记下从发起到结束的真实耗时（含排队与流式生成）
        val elapsed = if (snap.startedAt > 0) (System.currentTimeMillis() - snap.startedAt).coerceAtLeast(0) else 0L
        AiUsage.record(
            context, "chat", status != Status.ERROR, elapsed,
            if (status == Status.ERROR) text else null
        )
        AiUsage.recordTokens(context, "chat", promptTokens, completionTokens)
        // 结构化卡片（act JSON 的 card 字段）随正文持久化成 #CARD# 行：
        // 切走/重进会话仍能渲染，渲染时该行从 Markdown 正文中剥离
        val cardJson = if (status == Status.DONE) snap.act?.let { extractCard(it) } else null
        if (cardJson != null) text = text.trimEnd() + "\n#CARD#" + cardJson
        var persisted = false
        if (status != Status.DONE || snap.text.isNotBlank() || cardJson != null) {
            persisted = persistOnce(context, snap.conversationId, messageId, text.trim(), status == Status.ERROR)
        }
        clearPending(context, messageId)
        android.util.Log.d("SHANJI", "stream finish id=${messageId.take(8)} status=$status len=$text.length card=${cardJson != null}")
        _snapshots.update { m ->
            m[messageId]?.let { m + (messageId to it.copy(text = text, status = status, persisted = persisted)) } ?: m
        }
    }

    /** 解析 done 事件 data 行的 status（{"status":"ok"|"error"}）；空/解析不了按 "ok"（旧服务端不发 data） */
    /** 从 done 的 data JSON 里取 long 字段（旧服务端没有该字段 → 0） */
    private fun doneLong(raw: String, key: String): Long = runCatching {
        kotlinx.serialization.json.Json.parseToJsonElement(raw)
            .let { (it as kotlinx.serialization.json.JsonObject)[key] }
            ?.let { (it as kotlinx.serialization.json.JsonPrimitive).content.toLongOrNull() } ?: 0L
    }.getOrDefault(0L)

    private fun doneStatus(data: String): String = runCatching {
        org.json.JSONObject(data).optString("status", "ok").ifBlank { "ok" }
    }.getOrDefault("ok")

    /**
     * 从 #ACT# JSON 里取出 card 对象并紧凑序列化；没有 card 返回 null。
     *
     * B-2（调研 §七）：服务端提示词自 v1.22 起已明令「卡片只用 #CARD# 行，不要塞进 #ACT# 的 card 字段」，
     * 新协议下这里恒为 null；保留解析只为**旧数据/旧服务端兼容**。协议以此为准：卡片走 #CARD# 行，act 只承载动作。
     */
    private fun extractCard(act: String): String? = runCatching {
        val el = kotlinx.serialization.json.Json.parseToJsonElement(act)
        val card = (el as? kotlinx.serialization.json.JsonObject)?.get("card") ?: return null
        kotlinx.serialization.json.Json.encodeToString(
            kotlinx.serialization.json.JsonElement.serializer(), card
        )
    }.getOrNull()

    /** 幂等落库：messageId 作主键，已存在则跳过（保 createdAt 不被 REPLACE 冲掉顺序）。
     *  A-02：失败消息用 role="error" 入库——UI 按非 user 角色照常渲染，上下文组装时过滤。 */
    private suspend fun persistOnce(context: Context, convId: String, messageId: String, text: String, failed: Boolean): Boolean {
        if (text.isBlank()) return false
        val exists = ChatStore.messages(context, convId).any { it.id == messageId }
        if (exists) {
            android.util.Log.d("SHANJI", "persist skip(exists) id=${messageId.take(8)} conv=${convId.take(6)}")
            return true
        }
        ChatStore.append(context, convId, if (failed) "error" else "assistant", text, id = messageId)
        // v1.39 脱敏：原来还打 head=${text.take(30)}，AI 正文片段会进 logcat（用户隐私/截图外泄）。
        // 排障只需要 id 前缀与长度，正文一律不打。
        android.util.Log.d(
            "SHANJI",
            "persist ok id=${messageId.take(8)} conv=${convId.take(6)} len=${text.length}"
        )
        return true
    }

    /** 未落库终态快照的存活上限（v1.39）：10 分钟还没落库也没人消费就强制裁剪，防 map 只增不减 */
    private const val SNAP_TTL_MS = 10 * 60 * 1000L

    /** 裁掉已落库、无待处理动作的终态快照，防 map 无限增长 */
    private fun pruneFinished() {
        val now = System.currentTimeMillis()
        _snapshots.update { m ->
            val consumed = synchronized(actConsumed) { actConsumed.toSet() }
            m.filterValues { s ->
                // v1.39：**未落库**的终态快照加 10 分钟上限强制裁剪。原来这一类会永远留在 map 里
                // （`!persisted` 恒为真 → 既不入库也没人消费），内存只增不减。
                // 只裁未落库的：已落库但动作行还没被消费的快照必须留着——那份动作还没执行，
                // 丢掉等于用户的操作凭空消失（写类动作的持久化另外还有 PendingConfirm 兜底）。
                val expired = s.status != Status.STREAMING && !s.persisted && s.startedAt > 0 &&
                    now - s.startedAt >= SNAP_TTL_MS
                !expired && (
                    s.status == Status.STREAMING ||
                        !s.persisted ||
                        (s.act != null && s.messageId !in consumed)
                    )
            }
        }
    }

    // ---------- pending 持久化（杀进程后恢复用） ----------

    /**
     * v1.39：pending 集合是「读-改-写」流程，SharedPreferences 没有 CAS，必须串行化。
     * getStringSet 返回的是**快照副本**：两个流同时 savePending/clearPending 时各自
     * "读旧集合 → 改本地副本 → put 回去"，后写的那次会覆盖前一次新增的 id，
     * 表现为杀进程后只恢复其中一个流（另一个的缓冲与续传就此丢失）。
     * 用一把进程内锁把整个读改写包住；量极小，不值得上单线程 actor。
     */
    private val pendingLock = Any()

    private fun savePending(context: Context, id: String, convId: String, allowAct: Boolean) =
        synchronized(pendingLock) {
            val s = prefs(context).getStringSet(KEY_PENDING, emptySet())!!.toMutableSet()
            s.add("$id|$convId|${if (allowAct) 1 else 0}")
            prefs(context).edit().putStringSet(KEY_PENDING, s).apply()
        }

    private fun clearPending(context: Context, id: String) = synchronized(pendingLock) {
        val p = prefs(context)
        val s = p.getStringSet(KEY_PENDING, emptySet())!!.toMutableSet()
        if (s.removeAll { it.startsWith("$id|") }) p.edit().putStringSet(KEY_PENDING, s).apply()
    }
}
