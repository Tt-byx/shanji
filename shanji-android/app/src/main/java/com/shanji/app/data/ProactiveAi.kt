package com.shanji.app.data

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.shanji.app.BuildConfig
import com.shanji.app.MainActivity
import com.shanji.app.R
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.db.toDomain
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * 主动式 AI 推送：不等用户问，到点主动给结论。
 *  - 每周一 9:00 周报（本周花了多少 / 比上周 / 哪类超了）
 *  - 每天 8:30 检查：超支预警（带 AI 给的省钱方案）、待归类账单、订阅到期
 *
 * 实现取舍（与 RecurringScheduler 一致）：不引 WorkManager，用 AlarmManager 的
 * setAndAllowWhileIdle——闹钟在系统里，关掉 App 也会按时触发；只在重新开机后丢失，
 * 下次打开 App 会自动重排。
 */
object ProactiveAi {

    private const val CHANNEL_ID = "shanji_ai"
    private const val PREFS = "shanji_proactive"
    private const val REQ_WEEKLY = 4101
    private const val REQ_DAILY = 4102
    private const val REQ_NORECORD = 4103   // A21：21:00 未记账提醒

    private const val ID_WEEKLY = 5101
    private const val ID_OVER_TOTAL = 5102
    private const val ID_UNCAT = 5103
    private const val ID_NORECORD = 5104    // A21：今天 0 笔时的提醒
    private const val ID_CAT_BASE = 5200   // + 分类在 Categories.all 里的固定下标（增删分类预算不会漂移）
    private const val ID_DUE_BASE = 6000   // + 订阅名 hash（与分类通知号段隔开，避免互相覆盖）

    private fun prefs(context: Context) =
        context.getSharedPreferences(com.shanji.app.data.Ledgers.key(context, PREFS), Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean =
        PrivacyChoice.optional(context) && prefs(context).getBoolean("enabled", false)

    fun setEnabled(context: Context, on: Boolean) {
        if (on && !PrivacyChoice.optional(context)) return
        prefs(context).edit().putBoolean("enabled", on).apply()
        if (on) schedule(context) else cancel(context)
    }

    /* ---------------- 闹钟 ---------------- */

    /** 下一个满足条件、且时间还没到的时刻 */
    private fun nextAt(hour: Int, minute: Int, match: (LocalDate) -> Boolean): Long {
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val today = LocalDate.now(zone)
        for (i in 0..14) {
            val d = today.plusDays(i.toLong())
            if (!match(d)) continue
            val t = d.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
            if (t > now) return t
        }
        return now + 24 * 3600_000L
    }

    private fun pending(context: Context, kind: String, req: Int): PendingIntent {
        val intent = Intent(context, AiAlarmReceiver::class.java).putExtra("kind", kind)
        return PendingIntent.getBroadcast(
            context, req, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** 每次 App 启动都会调：把周报和每日检查重排到下一次 */
    fun schedule(context: Context) {
        if (!enabled(context)) { cancel(context); return }
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP, nextAt(9, 0) { it.dayOfWeek == DayOfWeek.MONDAY },
            pending(context, "weekly", REQ_WEEKLY)
        )
        am.setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP, nextAt(8, 30) { true },
            pending(context, "daily", REQ_DAILY)
        )
        // A21：每天 21:00 查一次「今天还没记账」——记账 App 的核心承诺是不漏账
        am.setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP, nextAt(21, 0) { true },
            pending(context, "norecord", REQ_NORECORD)
        )
    }

    private fun cancel(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pending(context, "weekly", REQ_WEEKLY))
        am.cancel(pending(context, "daily", REQ_DAILY))
        am.cancel(pending(context, "norecord", REQ_NORECORD))
    }

    /* ---------------- 闹钟回调入口（由 AiAlarmReceiver 调，已切到 IO） ---------------- */

    suspend fun handle(context: Context, kind: String) {
        if (!enabled(context) ||
            !context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) return
        try {
            AppStore.init(context)   // 进程可能刚被闹钟拉起，存储还没初始化
            when (kind) {
                "weekly" -> weeklyReport(context)
                "daily" -> dailyChecks(context)
                "norecord" -> noRecordCheck(context)
            }
        } finally {
            runCatching { schedule(context) }   // 排下一次
        }
    }

    /* ---------------- 每周一：周报 ---------------- */

    private suspend fun weeklyReport(context: Context) {
        val p = prefs(context)
        val today = LocalDate.now().toString()
        if (p.getString("lastWeekly", "") == today) return

        val db = AppDatabase.getInstance(context)
        val txs = db.txDao().listAll().map { it.toDomain() }
        // 周报回顾的是「上周一~上周日」：周一早上推的时候本周才过了几小时，比不出结论
        val (cur, prev, diff) = Ledger.lastWeekOverWeek(txs)
        if (cur <= 0 && prev <= 0) return   // 没数据不打扰

        val ym = YearMonth.now()
        val monthSpent = BudgetCalc.spentTotal(txs, ym)
        val totalBudget = db.budgetDao().listAll().map { it.toDomain() }
            .firstOrNull { it.scope == "total" }?.amount ?: 0.0
        val (ws, we) = Ledger.weekRange(LocalDate.now().minusDays(7))
        val top = Ledger.categoryBetween(txs, ws, we).firstOrNull()

        val stats = buildString {
            append("上周支出¥").append(fmtAmount(cur))
            append("，前一周¥").append(fmtAmount(prev))
            append(if (diff >= 0) "，多花¥" else "，少花¥").append(fmtAmount(kotlin.math.abs(diff)))
            append('\n')
            if (top != null) {
                append("上周最大头：").append(top.cat.label).append('¥')
                append(fmtAmount(top.amount)).append("（占").append(top.pct).append("%）\n")
            }
            if (totalBudget > 0) {
                append("本月已花¥").append(fmtAmount(monthSpent))
                append("/总预算¥").append(fmtAmount(totalBudget))
            }
        }
        val ai = askAi(context, "weekly_report", stats)
        // marker 在通知真正发出去之后才写：没通知权限时先写 marker 会永久静默
        val ok = notify(
            context, ID_WEEKLY, "上周账单周报",
            (ai ?: fallbackWeekly(cur, prev, diff, top)).trim(),
            nav = if (com.shanji.app.data.Ledgers.offline) "stats" else "chat",
            aiGenerated = ai != null
        )
        if (ok) p.edit().putString("lastWeekly", today).apply()
    }

    private fun fallbackWeekly(cur: Double, prev: Double, diff: Double, top: CatShare?): String {
        val trend = when {
            prev <= 0 -> "前一周没有支出记录可比"
            diff > 0 -> "比前一周多花 ¥${fmtAmount(diff)}"
            else -> "比前一周少花 ¥${fmtAmount(-diff)}"
        }
        val head = top?.let { "，最大头是「${it.cat.label}」¥${fmtAmount(it.amount)}" } ?: ""
        return "上周花了 ¥${fmtAmount(cur)}，$trend$head。"
    }

    /* ---------------- 每天：超支 / 待归类 / 订阅到期 ---------------- */

    private suspend fun dailyChecks(context: Context) {
        val db = AppDatabase.getInstance(context)
        val txs = db.txDao().listAll().map { it.toDomain() }
        val p = prefs(context)
        val ym = YearMonth.now()
        val ymKey = ym.toString()

        val budgets = db.budgetDao().listAll().map { it.toDomain() }

        val threshold = AppStore.budgets.threshold(context)
        val totalBudget = budgets.firstOrNull { it.scope == "total" }?.amount ?: 0.0
        val monthSpent = BudgetCalc.spentTotal(txs, ym)
        val totalNeed = totalBudget > 0 && monthSpent > totalBudget * threshold &&
            p.getString("over_total", "") != ymKey
        val over = monthSpent - totalBudget
        val totalStats = "本月总预算¥${fmtAmount(totalBudget)}，已花¥${fmtAmount(monthSpent)}，已达到提醒线。" +
            "本月分类支出：" + Ledger.categoryBreakdown(Ledger.monthTx(txs, ym))
                .joinToString("、") { "${it.cat.label}¥${fmtAmount(it.amount)}" }

        // 2) 分类预算达到提醒线 → 每月每类一次（先算出待办，AI 调用统一并发，见下）
        val catOvers = budgets.filter { it.scope == "category" && it.amount > 0 }.mapNotNull { b ->
            val spent = BudgetCalc.spentOf(txs, ym, b.category)
            if (spent <= b.amount * threshold) return@mapNotNull null
            val key = "over_${b.category}"
            if (p.getString(key, "") == ymKey) return@mapNotNull null
            b to spent
        }

        // G12：总预算 + 每个超支分类原来是串行 askAi（各 15s），3 个分类就超 30s 外层，
        // 后面的提醒当天全被砍掉。改成并发发起、逐条 await 发通知（marker 时机不变）。
        coroutineScope {
            val totalJob = if (totalNeed) async { askAi(context, "budget_over", totalStats) } else null
            val catJobs = catOvers.map { (b, spent) ->
                val label = Categories.of(b.category).label
                val stats = "${label}预算¥${fmtAmount(b.amount)}，本月已花¥${fmtAmount(spent)}，" +
                    "已达到提醒线。给出一条最能省下这笔的建议，20字以内。"
                Triple(b, spent, async { askAi(context, "budget_over", stats) })
            }

            totalJob?.let { job ->
                val ai = job.await()
                // marker 在通知真正发出去之后才写：没通知权限时先写 marker 会永久静默
                val ok = notify(
                    context, ID_OVER_TOTAL, if (over > 0) "本月总预算已超 ¥${fmtAmount(over)}" else "本月支出已达预算提醒线",
                    (ai ?: "已花 ¥${fmtAmount(monthSpent)} / 预算 ¥${fmtAmount(totalBudget)}，先停一停非必要支出。").trim(),
                    nav = "stats",   // 档零#11：超支通知点开直达统计页明细
                    aiGenerated = ai != null
                )
                if (ok) p.edit().putString("over_total", ymKey).apply()
            }
            for ((b, spent, job) in catJobs) {
                val ai = job.await()
                val label = Categories.of(b.category).label
                val catOver = spent - b.amount
                // 通知 id 用分类的固定下标：原来用 forEachIndexed 下标，增删分类预算后 id 漂移互相顶掉
                val catIdx = Categories.all.indexOfFirst { it.key == b.category }.coerceAtLeast(0)
                val ok = notify(
                    context, ID_CAT_BASE + catIdx, if (catOver > 0) "${label}超支 ¥${fmtAmount(catOver)}" else "${label}支出已达预算提醒线",
                    (ai ?: "已花 ¥${fmtAmount(spent)} / 预算 ¥${fmtAmount(b.amount)}，${label}这月得收着点。").trim(),
                    nav = "stats",   // 档零#11：直达统计页
                    aiGenerated = ai != null
                )
                if (ok) p.edit().putString("over_${b.category}", ymKey).apply()
            }
        }

        // 3) 没分类的账单攒多了 → 提醒用 AI 批量归类
        val uncat = Ledger.monthTx(txs, ym).count { it.type == "expense" && it.category == "other" }
        if (uncat >= 3 && p.getString("uncat", "") != ymKey) {
            val ok = notify(
                context, ID_UNCAT, "本月有 $uncat 笔账单归到了「其他」",
                if (com.shanji.app.data.Ledgers.offline) "在明细中检查分类，让统计更准确。" else "打开 AI 问账本，让它按你的习惯重新分分类。",
                nav = if (com.shanji.app.data.Ledgers.offline) "home" else "chat"
            )
            if (ok) p.edit().putString("uncat", ymKey).apply()
        }

        // 4) 订阅明天/今天扣款 → 提醒
        AppStore.recurring.dueWithin(1).forEach { (sub, date) ->
            val marker = date.toString()
            val key = "due_${sub.id}"
            if (p.getString(key, "") == marker) return@forEach
            val whenText = if (date == LocalDate.now()) "今天" else "明天"
            // 通知 id 用订阅 id hash（稳定唯一，同名商户不撞；D13：原来用 merchant hash 会互相顶掉）
            val ok = notify(
                context,
                ID_DUE_BASE + (sub.id.hashCode().and(0x3ff)),
                "「${sub.merchant}」${whenText}扣款 ¥${fmtAmount(sub.amount)}",
                // A-19：年付订阅原来也写「每月X号 / 约¥X/月」，按 cycle 给真实周期
                (if (sub.cycle == "yearly")
                    "每年${sub.dueMonth.coerceIn(1, 12)}月${sub.dayOfMonth}号 · ${Categories.of(sub.category).label} · 年付 ¥${fmtAmount(sub.amount)}"
                else
                    "每月${sub.dayOfMonth}号 · ${Categories.of(sub.category).label} · 上次识别约¥${fmtAmount(sub.amount)}/月")
            )
            if (ok) p.edit().putString(key, marker).apply()
        }
    }

    /* ---------------- A21：21:00 今天一笔都没记 → 提醒 ---------------- */

    private suspend fun noRecordCheck(context: Context) {
        val p = prefs(context)
        val today = LocalDate.now()
        val todayKey = today.toString()
        if (p.getString("norecord", "") == todayKey) return   // 今天已提醒过

        val db = AppDatabase.getInstance(context)
        val start = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val end = today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val count = db.txDao().queryByRange(start, end).size
        if (count > 0) return   // 今天已记过 → 不打扰，也不写 marker（明天重新判断）
        // 有过账单的用户才提醒（全新用户没习惯可言，天天弹只会被关掉通知）
        if (db.txDao().count() == 0) return
        val ok = notify(
            context, ID_NORECORD, "今天还没记账",
            "睡前花 10 秒记一笔，明天的报表才完整。", nav = "home"
        )
        if (ok) p.edit().putString("norecord", todayKey).apply()
    }

    /* ---------------- AI 文案（超时就退回本地规则文案） ---------------- */

    private fun persona(context: Context): String? =
        context.getSharedPreferences("shanji_prefs", Context.MODE_PRIVATE)
            .getString("ai_persona", null)

    private suspend fun askAi(context: Context, kind: String, stats: String): String? =
        // 15s：服务端实测 AI 耗时 3.2~8.7s，8s 会把已计费的调用掐掉、白拿模板文案
        if (com.shanji.app.data.Ledgers.offline || !enabled(context) || !SyncManager.isLoggedIn(context)) null
        else withTimeoutOrNull(15_000) {
            runCatching { AiClient.insight(context, kind, emptyList(), stats, persona(context)) }.getOrNull()
        }?.takeIf { it.isNotBlank() }

    /* ---------------- 通知 ---------------- */

    /** @return true=通知真的发出去了（调用方据此决定要不要写 marker） */
    private fun notify(
        context: Context,
        id: Int,
        title: String,
        text: String,
        nav: String? = null,
        aiGenerated: Boolean = false
    ): Boolean {
        if (!enabled(context)) return false
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return false

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, if (com.shanji.app.data.Ledgers.offline) "账本提醒" else "AI 提醒", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            nav?.let { putExtra("nav", it) }
        }
        val pi = PendingIntent.getActivity(
            context, id, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_shanji)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            // T-1：AI 生成内容必须可识别——标题前缀 + 正文脚注同时给，锁屏只看到标题时也能分辨
            .setContentTitle(if (aiGenerated) "AI 生成｜$title" else title)
            .setContentText(if (aiGenerated) "$text · AI 生成" else text)
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    if (aiGenerated) "$text\n\n（AI 生成 · 依据本地账本）" else text
                )
            )
            .apply {
                if (com.shanji.app.AppLock.enabled(context)) {
                    setStyle(null)
                    setContentTitle("账本提醒")
                    setContentText("解锁闪记查看详情")
                }
            }
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        return runCatching { nm.notify(id, n); true }.getOrDefault(false)
    }
}
