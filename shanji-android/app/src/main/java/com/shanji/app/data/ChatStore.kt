package com.shanji.app.data

import android.content.Context
import android.os.SystemClock
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.db.ChatMessageEntity
import com.shanji.app.data.db.ConversationEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * 聊天记忆与对话管理（参考 Agent 项目 ConversationHistoryStore 分层）：
 * - 短期记忆：滑窗只取最近 WINDOW 条发给 AI
 * - 长期记忆：消息超过 SUMMARIZE_AT 条时，把最旧的一半 + 旧摘要压成新摘要（AI 生成），
 *   压缩后删除对应原始消息 —— 会话表 summary 字段持久化
 * - 压缩时机（A-11）：不再在 buildMemory 里同步压缩，改成发送之后 [compressAsync] 后台触发；
 *   压缩借用洞察接口（一次真实 AI 调用），串在发送主链路上会让发消息白等几秒
 * - 对话管理：会话列表/新建/切换/软删除/自动标题
 * 全部本地 Room，无网络依赖（摘要生成除外，失败则跳过不阻塞聊天）。
 */
object ChatStore {

    /** 滑窗：发给 AI 的最近消息条数 */
    const val WINDOW = 20
    /** 超过该条数触发摘要压缩 */
    const val SUMMARIZE_AT = 40
    /**
     * A-12：单条消息进上下文的字符上限。粘贴长文本（日报/聊天记录/订单详情）会把提示词撑爆——
     * 服务端对总长度有硬上限，超了整次请求直接失败。2000 字符 ≈ 一屏半的中文长文，
     * 足够保留语义，截断后加「…」提示模型这里被裁剪过。
     */
    private const val MAX_MSG_CHARS = 2000
    /**
     * v1.39：一次压缩请求里 transcript 的总字符上限。
     * 原来 transcript 是**整段**拼进去的：长会话压到一半时（40 条 × 每条可达 2000 字）请求体
     * 必然超过服务端硬上限 → 这次调用**一定**失败 → 摘要永远压不出来、每条消息都再试一次白烧配额。
     * 6000 字符 ≈ 30 条正常中文消息，足够覆盖"最旧一半"里的事实；截断只丢更早的细节。
     */
    private const val MAX_TRANSCRIPT_CHARS = 6000
    /** A-11：同一会话两次压缩的最小间隔（30s 防抖：连发几条消息不该反复调 AI 压缩） */
    private const val COMPRESS_DEBOUNCE_MS = 30_000L

    private fun db(context: Context) = AppDatabase.getInstance(context)

    /** 拿最近会话；没有则新建 */
    suspend fun latestOrCreate(context: Context): ConversationEntity {
        val dao = db(context).conversationDao()
        return dao.list().firstOrNull() ?: newConversation(context)
    }

    suspend fun newConversation(context: Context): ConversationEntity {
        val now = System.currentTimeMillis()
        val c = ConversationEntity(
            id = UUID.randomUUID().toString(),
            title = "新对话",
            createdAt = now,
            updatedAt = now
        )
        db(context).conversationDao().upsert(c)
        return c
    }

    /**
     * 按指定 id 建会话（幂等）。技能固定会话用：手动运行 / 定时运行 / 通知 / 运行记录
     * 都要落在同一个会话里；只 append 不建行的话，聊天列表看不见、点通知也跳不到。
     */
    suspend fun ensureConversation(context: Context, id: String, title: String): ConversationEntity {
        val dao = db(context).conversationDao()
        dao.get(id)?.let { return it }
        val now = System.currentTimeMillis()
        val c = ConversationEntity(id = id, title = title, createdAt = now, updatedAt = now)
        dao.upsert(c)
        return c
    }

    suspend fun openBlank(context: Context): ConversationEntity {
        val db = db(context)
        val latest = db.conversationDao().latest()
        if (latest != null && latest.title == "新对话" && latest.summary.isEmpty() &&
            db.chatMessageDao().count(latest.id) == 0) return latest
        return newConversation(context)
    }

    fun history(context: Context, term: String) = db(context).conversationDao().history(term)

    suspend fun list(context: Context): List<ConversationEntity> =
        db(context).conversationDao().list()

    suspend fun rename(context: Context, id: String, title: String) {
        db(context).conversationDao().rename(id, title.trim().take(20).ifBlank { "新对话" }, System.currentTimeMillis())
    }

    suspend fun delete(context: Context, id: String) {
        val dao = db(context)
        dao.conversationDao().softDelete(id)
        // 会话已软删，消息一并清掉省空间
        dao.chatMessageDao().listByConversation(id).forEach { m ->
            dao.chatMessageDao().deleteUpTo(id, m.createdAt)
        }
    }

    /** 会话首条用户消息 → 自动标题 */
    suspend fun maybeAutoTitle(context: Context, convId: String, firstUserMsg: String) {
        val dao = db(context).conversationDao()
        val c = dao.get(convId) ?: return
        if (c.title == "新对话") {
            dao.rename(convId, firstUserMsg.take(20), System.currentTimeMillis())
        }
    }

    suspend fun messages(context: Context, convId: String): List<ChatMessageEntity> =
        db(context).chatMessageDao().listByConversation(convId)

    /** 长按气泡 → 删除单条消息 */
    suspend fun deleteMessage(context: Context, id: String) {
        db(context).chatMessageDao().deleteById(id)
    }

    /**
     * 落一条消息。[id] 可指定：流式回复用服务端 messageId 作主键，
     * 配合 Room REPLACE 实现幂等（断点续传完成后再落库不会重复）。
     * [role] 除 user/assistant 外还有 "error"（A-02：失败消息，仅供 UI 展示，
     * buildMemory/压缩摘要都会过滤，不进发给模型的上下文）。
     */
    suspend fun append(
        context: Context,
        convId: String,
        role: String,
        content: String,
        id: String = UUID.randomUUID().toString()
    ): ChatMessageEntity {
        val m = ChatMessageEntity(
            id = id,
            conversationId = convId,
            role = role,
            content = content,
            createdAt = System.currentTimeMillis() + seq.getAndIncrement()
        )
        db(context).chatMessageDao().insert(m)
        touch(context, convId)
        return m
    }

    // D12：append 可能被并发协程调用（流式落库 + 用户消息），裸 seq++ 会撞同一毫秒序号
    private val seq = java.util.concurrent.atomic.AtomicLong(0)

    private suspend fun touch(context: Context, convId: String) {
        // v1.38：改成单列 UPDATE。原来 get() 再 upsert() 整行 REPLACE：
        // 长会话后台压缩正在写 summary 时，这里会把**旧 summary 写回**，
        // 而前半段消息随后已被删掉 → 上下文真的丢了；重命名中的 title 同样会被改回去。
        db(context).conversationDao().touch(convId, System.currentTimeMillis())
    }

    /**
     * 组装发给 AI 的消息：摘要（如有）+ 最近 WINDOW 条。
     * A-02：失败消息（role="error"）在此被过滤，错误文案只给人看、不喂回模型。
     * A-11：这里不再顺手同步压缩——压缩是另一次真实 AI 调用，串在发送主链路上会让发消息变慢；
     *       压缩改由发送之后的 [compressAsync] 在后台做，本次请求直接用现有摘要即可。
     * A-12：两级上限都在这里生效——滑窗最近 WINDOW 条（多取一倍再截断，防失败气泡占配额）
     *       + 单条超过 MAX_MSG_CHARS 截断（防粘贴长文本撑爆请求）。
     * 返回按时间正序的 messages。
     */
    suspend fun buildMemory(context: Context, convId: String): List<Pair<String, String>> {
        val msgDao = db(context).chatMessageDao()
        // A-02：失败消息(role="error")不进上下文——错误文案喂回去会污染下一轮模型输出；
        // 多取一倍再截断，避免失败气泡挤占滑窗配额
        val fresh = msgDao.recent(convId, WINDOW * 2).asReversed()
            .filter { it.role != "error" }
            .takeLast(WINDOW)
        val summary = db(context).conversationDao().get(convId)?.summary ?: ""
        val out = ArrayList<Pair<String, String>>()
        if (summary.isNotBlank()) {
            out.add("system" to "以下是此前对话的摘要（长期记忆）：$summary")
        }
        // #CARD# 结构化卡片行是端上渲染用的协议，回传给 AI 只会干扰上下文
        fresh.forEach { out.add(it.role to capMsg(it.content.substringBefore("#CARD#").trimEnd())) }
        return out
    }

    /** A-12：单条消息超限截断。不是丢弃——留前半段 + 「…」，模型仍能理解大意 */
    private fun capMsg(text: String): String =
        if (text.length <= MAX_MSG_CHARS) text else text.take(MAX_MSG_CHARS) + "…"

    // A-11：压缩跑在独立 scope（IO）上，不占调用方（发送逻辑）的协程
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** 正在压缩中的会话：同一会话并发压缩会互相覆盖 summary（后写的那次压的是同一批消息） */
    private val compressing = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** 会话 → 上次压缩完成时刻（elapsedRealtime 不受用户改系统时间影响） */
    private val lastCompressAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * A-11：发送**之后**后台触发压缩，调用方立刻返回、绝不 await。
     * 为什么不同步：压缩不是发送的必要条件——本次请求要用的历史在 buildMemory 里已经取好了，
     * 摘要只影响「下一轮」的长期记忆，晚几秒生成没有任何损失；而它是一次额外 AI 调用（秒级），
     * 串在发送主链路上就是让用户的白等。
     * 两道闸：同一会话 [COMPRESS_DEBOUNCE_MS] 内只压一次；消息数没到 SUMMARIZE_AT 不压。
     */
    fun compressAsync(context: Context, conversationId: String) {
        val app = context.applicationContext // 后台协程比页面活得久，不持 Activity
        if (!compressing.add(conversationId)) return
        scope.launch {
            // v1.39：本次是否**真的**发起过压缩。只有发起过才更新防抖时刻——
            // 「没到阈值 / 命中防抖」不算尝试，否则会把本该压缩的时机凭空推后 30s。
            var attempted = false
            try {
                val all = db(app).chatMessageDao().listByConversation(conversationId)
                if (all.size <= SUMMARIZE_AT) return@launch     // 没到阈值：不压
                val last = lastCompressAt[conversationId] ?: 0L
                // 30s 防抖：连发消息时只有第一条真正触发压缩
                if (SystemClock.elapsedRealtime() - last < COMPRESS_DEBOUNCE_MS) return@launch
                attempted = true
                val oldSummary = db(app).conversationDao().get(conversationId)?.summary ?: ""
                compress(app, conversationId, all, oldSummary)
            } catch (e: Exception) {
                android.util.Log.w("SHANJI", "压缩会话失败：${e.javaClass.simpleName}")
            } finally {
                // v1.39：防抖时刻改到 finally 写。原来只在成功路径写 → 一次失败之后**每条新消息**
                // 都会重新发起一次同样的压缩（必然再失败），白烧 AI 调用。
                if (attempted) lastCompressAt[conversationId] = SystemClock.elapsedRealtime()
                compressing.remove(conversationId)
            }
        }
    }

    /** 溢出摘要：最旧一半 + 旧摘要 → 新摘要，删除已压缩消息 */
    private suspend fun compress(
        context: Context,
        convId: String,
        all: List<ChatMessageEntity>,
        oldSummary: String
    ) {
        val half = all.size / 2
        val toCompress = all.take(half)
        val keep = all.drop(half)
        // A-02：失败消息不参与摘要（错误文案不配当"长期记忆"）
        val speech = toCompress.filter { it.role != "error" }
        if (speech.isEmpty()) return // 这批全是失败消息：无摘要可压，不删原文，下次再试
        val transcript = buildTranscript(speech)
        val prompt = buildString {
            if (oldSummary.isNotBlank()) append("已有摘要：\n$oldSummary\n\n")
            append("把下面的对话压缩成摘要，保留用户提到的关键事实（偏好、常消费的店、目标等），80字以内，只输出摘要：\n")
            append(transcript)
        }
        // 复用洞察接口做摘要（同一 GLM 通道）
        val summary = AiClient.insight(context, "summary", emptyList(), prompt, null)
        if (summary.isBlank()) return
        db(context).conversationDao().saveSummary(convId, summary, System.currentTimeMillis())
        val cutoff = keep.firstOrNull()?.createdAt ?: Long.MAX_VALUE
        db(context).chatMessageDao().deleteUpTo(convId, cutoff - 1)
    }

    /**
     * v1.39：拼压缩用的 transcript，两级截断——
     * ① 逐条过 [MAX_MSG_CHARS]（和进上下文的滑窗口径一致）；
     * ② 总量截到 [MAX_TRANSCRIPT_CHARS]。
     * 原来是把整段原文 join 进去：长会话一定能拼出超过服务端请求体上限的 prompt，
     * 这次 AI 调用**必然**失败，摘要永远生成不出来，而且失败后每来一条消息都会再试一次。
     * 截断选择保留「最旧一半里更靠前的部分」：摘要本来就是要记住早期事实，近期内容还在滑窗里。
     */
    private fun buildTranscript(speech: List<ChatMessageEntity>): String {
        val sb = StringBuilder()
        for (m in speech) {
            val line = "${m.role}: ${capMsg(m.content)}"
            // 越界就停在半行：宁可摘要少几句，也不要整请求被服务端打回
            if (sb.length + line.length + 1 > MAX_TRANSCRIPT_CHARS) {
                val room = MAX_TRANSCRIPT_CHARS - sb.length - 1
                if (room > 0) sb.append(line.take(room))
                break
            }
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(line)
        }
        return sb.toString()
    }
}
