package com.shanji.app.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.shanji.app.MainActivity
import com.shanji.app.R
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.db.ConversationEntity
import com.shanji.app.data.net.AiChatMsg
import com.shanji.app.data.net.AiChatReq
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 技能定时执行：闹钟到点 → 发起一次 AI 对话 → 等结论 → 落库 + 通知。
 *
 * 与手动「运行」的区别只在触发方式：
 * - 手动运行是切到 AI 页让用户看着跑；
 * - 定时执行没人看着，所以必须自己收尾（落会话 + 通知），否则用户永远不知道跑没跑。
 *
 * 为什么结果要落在**固定会话**里：通知只能带 120 字摘要，完整结论得有个能点开看的地方；
 * 按技能建一条固定会话，每天的结果追加在同一处，天然就是这份技能的历史记录。
 */
object SkillRunner {

    private const val TAG = "SHANJI"

    /**
     * 等结论的上限。
     * 服务端单轮实测 3.2~8.7s，agent 技能最多两次工具调用 + 一轮总结，45s 覆盖到长尾；
     * 再长就超出后台广播的存活窗口（ANR 60s），结论留着下次点进来也能在会话里看到。
     */
    private const val WAIT_MS = 45_000L

    private const val CHANNEL_ID = "shanji_skill"
    private const val CHANNEL_NAME = "技能定时任务"
    /**
     * 通知 / 点击 PendingIntent 的 id 段。
     * 必须避开已有号段：ProactiveAi 用 5100~7023、桌面小组件用 7101~7103；
     * 两者点击目标都是 MainActivity，PendingIntent 的 filterEquals 不看 extras，
     * 撞号就会互相改写对方的 nav（点组件记一笔却跳去 AI 页）。7600~8623 独立。
     */
    private const val ID_BASE = 7600
    private const val CONV_PREFIX = "skill_auto_"

    /**
     * 执行一次定时技能。
     *
     * 入口条件全部重新查库校验而不是信任闹钟：闹钟可能是在技能被停用/删除之前挂上的，
     * 也可能是被暂停的旧版本闹钟，此时绝不能拿老配置去调 AI。
     */
    suspend fun run(context: Context, skillId: String) {
        val app = context.applicationContext
        // 未登录直接返回：定时任务在后台，登录提示用户看不见，只会白耗一次 AI 配额
        if (!SyncManager.isLoggedIn(app)) return

        val db = AppDatabase.getInstance(app)
        val dao = db.skillDao()
        val skill = dao.getById(skillId) ?: return
        // 页面型技能只是快捷入口，没有可自动执行的提示词，定时没有意义（UI 也不给它设定时）
        if (skill.deleted != 0 || skill.enabled == 0 || skill.kind != "agent" || skill.schedHour !in 0..23) return

        val convId = CONV_PREFIX + skillId
        ensureConversation(app, convId, "技能｜${skill.name}")
        // 先落用户消息：从通知点进会话时，能看清这条结论回答的是哪个问题
        ChatStore.append(app, convId, "user", skill.prompt)

        val messageId = runCatching {
            // 必须带 tools：服务端的只读工具预跑只在「客户端声明了 tools」时才走
            // （AiService.prepareReadToolMessages 的入口就是 hasTools(req)）。
            // 传 null 会退回老 #ACT# 文本协议，模型只能凭空答，定时技能等于白跑。
            // 被自动关掉的工具照 ChatScreen 同样的口径过滤，避免定时任务绕过工具健康度。
            val tools = AiTools.requestTools(ToolHealth.disabled(app))
            ChatStreamManager.start(
                app, convId,
                AiChatReq(messages = listOf(AiChatMsg("user", skill.prompt)), tools = tools),
                // 定时执行不接写类动作：没人确认，执行了只会留下无人处理的待办/账目；
                // 只读工具由服务端预跑并把结果回灌给模型，所以不影响"查到数据再下结论"
                allowAct = false
            )
        }.getOrElse {
            Log.w(TAG, "skill start 失败 id=$skillId: $it")
            return
        }
        // 记一次执行放在"已发起"之后：发都没发起不算跑过；超时/失败也算执行过（用户能看到技能在用）
        runCatching { dao.markRun(skillId, System.currentTimeMillis()) }

        val snap = withTimeoutOrNull(WAIT_MS) {
            ChatStreamManager.snapshots.first { m ->
                val s = m[messageId]
                s != null && s.status != ChatStreamManager.Status.STREAMING
            }
        }?.get(messageId)

        if (snap == null) {
            Log.w(TAG, "skill 等待结论超时 id=$skillId")
            return
        }
        if (snap.status != ChatStreamManager.Status.DONE) {
            Log.w(TAG, "skill 执行失败 id=$skillId: ${snap.text.take(60)}")
            return
        }
        // persisted=false 表示这次没有真实结论（空回复/只有动作行，正文是 UI 的占位文案），
        // 定时任务每天推一条"没得出结论"只会让人关掉通知，所以只记日志
        if (!snap.persisted) {
            Log.w(TAG, "skill 无结论 id=$skillId: ${snap.text.take(60)}")
            return
        }
        val text = snap.text.trim()
        if (text.isEmpty()) {
            Log.w(TAG, "skill 结论为空 id=$skillId")
            return
        }
        // 正文已由 ChatStreamManager 幂等落库，这里只负责通知；发不出去也不影响会话里的结论
        notify(app, skillId, skill.name, text)
    }

    /**
     * 固定会话的建立（幂等）。
     *
     * 为什么不走 ChatStore：它只提供 newConversation（随机 id）与 latestOrCreate，
     * 没有"按指定 id 建会话"的口子。但只 append 不建会话行的话，消息会落进一个
     * conversations 表里不存在的会话——聊天列表看不见、点通知也跳不到，等于白跑。
     * 所以这里用同一个 DAO 补一行（重复执行是 upsert），ChatStore 本身不需要改。
     */
    private suspend fun ensureConversation(context: Context, convId: String, title: String) {
        val dao = AppDatabase.getInstance(context).conversationDao()
        if (dao.get(convId) != null) return
        val now = System.currentTimeMillis()
        dao.upsert(
            ConversationEntity(id = convId, title = title, createdAt = now, updatedAt = now)
        )
    }

    /**
     * 通知：标题给"哪个技能"，正文给结论开头。
     *
     * 没有 POST_NOTIFICATIONS 权限时静默跳过——本次执行本身已经完成（结论在会话里），
     * 不能因为发不出通知就把执行判成失败。
     */
    private fun notify(context: Context, skillId: String, name: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        // 换行折叠成空格：通知栏只显示一两行，带换行会被系统在奇怪的地方截断
        val body = text.replace('\n', ' ').replace('\r', ' ').trim().take(120)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("nav", "chat")
        }
        // 通知 id 用技能 id 的固定低位段（与 ProactiveAi 同套路）：同一技能的多次执行互相覆盖，不堆一屏
        val id = ID_BASE + (skillId.hashCode() and 0x3ff)
        val pi = PendingIntent.getActivity(
            context, id, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_shanji)
            .setContentTitle("技能｜$name")
            // T-1：AI 生成内容必须可识别，正文给脚注（锁屏只看得到正文时也能分辨）
            .setContentText("$body · AI 生成")
            .setStyle(NotificationCompat.BigTextStyle().bigText("$body\n\n（AI 生成 · 依据本地账本）"))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(id, n) }
            .onFailure { Log.w(TAG, "skill notify 失败 id=$skillId: $it") }
    }
}