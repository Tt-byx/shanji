package com.shanji.app.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 技能定时闹钟的接收器（照 [AiAlarmReceiver]）。
 *
 * onReceive 必须立刻返回：用 goAsync() 撑住进程，真正的网络 + 读库丢到 IO 协程。
 *
 * 外层超时故意取 50s 而不是 30s：SkillRunner 内部要等 45s 才有结论，外层若只有 30s，
 * 那个等待上限永远等不到，长尾技能会被这里先掐断——AI 已经计费、结论却没落库。
 * 后台广播的 ANR 上限是 60s，50s 给收尾（落库/通知/重排）留 10s。
 */
class SkillAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val skillId = intent.getStringExtra("skillId") ?: return
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(50_000) { SkillScheduler.onFired(app, skillId) }
                    ?: Log.w("SHANJI", "skill 超时，本轮跳过")
            } catch (t: Throwable) {
                Log.w("SHANJI", "skill 失败: ${t.javaClass.simpleName}")
            } finally {
                // 重排必须在 finish 之前 await 完：finish 之后系统随时可能回收进程，
                // 那一次闹钟就永久丢了（只能等下次打开 App 才补）。
                runCatching { SkillScheduler.rescheduleAsync(app) }
                pending.finish()
            }
        }
    }
}