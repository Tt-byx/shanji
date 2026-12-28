package com.shanji.app.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.shanji.app.data.db.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/**
 * 技能定时执行的闹钟管理（照 [ProactiveAi] 的模式，不引 WorkManager）。
 *
 * 为什么用 AlarmManager 而不是 WorkManager：
 * - 这里的语义是「每天 HH:mm 到点跑一次」，是精确时刻而不是「随便找空闲时机」；
 * - 项目已有 ProactiveAi 这条同构链路，再引一套调度框架会让"闹钟到底挂在哪"分成两处，
 *   排查漏推时长只能靠猜。
 *
 * 代价与 ProactiveAi 相同：闹钟存在系统里，关掉 App 也会触发；重启后丢失，
 * 下次打开 App 由 MainActivity 重排（与周报/超支提醒同一时机）。
 *
 * 并发：重排可能被 MainActivity 启动、技能页保存定时、receiver 执行完三个地方同时调，
 * 每次都是「取消一轮 + 重挂一轮」的幂等操作，重复调用最多多扫一遍库，不会叠出双闹钟。
 */
object SkillScheduler {

    private const val TAG = "SHANJI"

    /** 供非 suspend 调用方（如 receiver 的兜底）用的应用级 scope */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * PendingIntent 的身份 = requestCode + Intent 的 filterEquals（component/action/data…），
     * **不含 extras**。所以同一技能必须始终算同一个 requestCode，否则旧闹钟取消不掉。
     *
     * 这里用完整 hashCode 而不是 `hashCode and 0x3ff`：1024 个桶在 10+ 个技能时
     * 按生日问题算已有约 5% 撞号概率，一旦撞号两条定时会互相覆盖、其中一条永远不响；
     * requestCode 本身就是 Int，没有"分段"的必要。
     */
    private fun pending(context: Context, skillId: String): PendingIntent {
        val intent = Intent(context, SkillAlarmReceiver::class.java).putExtra("skillId", skillId)
        return PendingIntent.getBroadcast(
            context, skillId.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** 非 suspend 入口：内部转后台，调用方（receiver 兜底/旧调用点）不阻塞 */
    fun reschedule(context: Context) {
        val app = context.applicationContext
        scope.launch {
            runCatching { rescheduleAsync(app) }
                .onFailure { Log.w(TAG, "skill reschedule 失败: ${it.javaClass.simpleName}") }
        }
    }

    /**
     * 重排全部技能闹钟：先无条件取消库里每一条，再只给「启用 + agent + 设了时刻」的挂上下一次。
     *
     * 为什么取消要覆盖全部而不是只覆盖要挂的：用户刚关掉定时 / 停用技能时，库里那行还在，
     * 只有先取消才能清掉旧闹钟，否则明天照样响。
     *
     * 读库失败直接返回：没有技能表就没有定时，不写任何状态，下次启动还会重排。
     */
    suspend fun rescheduleAsync(context: Context) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val rows = runCatching { AppDatabase.getInstance(app).skillDao().listAll() }
            .getOrNull() ?: return@withContext
        val now = System.currentTimeMillis()
        for (r in rows) {
            // 软删的技能不在 listAll 里，它的旧闹钟这里清不到；触发时 runner 会再查库发现 deleted 直接返回，不打扰
            runCatching { am.cancel(pending(app, r.id)) }
            // 页面型技能只是快捷入口（route 直接开专用页），没有可被闹钟自动执行的提示词，定时没有意义
            if (r.enabled == 0 || r.kind != "agent" || r.schedHour !in 0..23) continue
            runCatching {
                am.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    nextAt(r.schedHour, r.schedMinute, now),
                    pending(app, r.id)
                )
            }.onFailure { Log.w(TAG, "skill alarm set 失败: ${it.javaClass.simpleName}") }
        }
    }

    /** 下一次「每天 hour:minute」的时刻；刚过点则排到明天，避免立即触发一次 */
    private fun nextAt(hour: Int, minute: Int, now: Long): Long {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        for (i in 0..1) {
            val t = today.plusDays(i.toLong()).atTime(hour, minute)
                .atZone(zone).toInstant().toEpochMilli()
            if (t > now) return t
        }
        return now + 24 * 3600_000L // 理论不可达（明天同一时刻必然 > now），兜底防死循环
    }

    /**
     * receiver 触发后的入口：只负责把活交给 [SkillRunner]，异常就地吞掉。
     * 广播回调里没有人接异常，抛出去只会变成崩溃日志，用户该收到的通知还是收不到。
     */
    suspend fun onFired(context: Context, skillId: String) {
        runCatching { SkillRunner.run(context.applicationContext, skillId) }
            .onFailure { Log.w(TAG, "skill run 失败: ${it.javaClass.simpleName}") }
    }
}