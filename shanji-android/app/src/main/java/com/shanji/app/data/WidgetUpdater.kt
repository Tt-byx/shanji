package com.shanji.app.data

import android.appwidget.AppWidgetManager
import android.content.Context
import com.shanji.app.data.db.toDomain
import com.shanji.app.ui.widget.ShanjiWidgetProvider
import com.shanji.app.ui.widget.MealWidgetProvider
import com.shanji.app.ui.widget.WidgetViews
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

/* 桌面小组件数据通道：写库后把摘要快照写 prefs，Provider 读快照渲染（RemoteViews 不能直接查 Room） */
object WidgetUpdater {

    data class Snapshot(
        val monthSpent: Double,
        val todaySpent: Double,
        val budget: Double,
        /** 月份标签（"11月支出" / "2025年12月支出"）：跨年后要带年份，原来是布局里写死的"本月支出" */
        val monthLabel: String = "本月支出"
    )

    private const val PREFS = "shanji_widget_snapshot"

    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    /**
     * 数据变化后调用：重算快照并刷新桌面小组件。
     * D3：查询与写 prefs 都在内部 IO 协程完成，调用方（notifyChanged，写库协程/UI 线程）
     * 不再被 runBlocking 卡住。
     */
    fun hide(context: Context) {
        context.getSharedPreferences(com.shanji.app.data.Ledgers.key(context, PREFS), Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun update(context: Context) {
        if (com.shanji.app.AppLock.enabled(context)) {
            hide(context)
            ShanjiWidgetProvider.refresh(context)
            MealWidgetProvider.refresh(context)
            return
        }
        if (!PrivacyChoice.optional(context)) return
        val bookId = Ledgers.id(context)
        MealWidgetProvider.refresh(context)
        scope.launch {
            runCatching {
                val db = com.shanji.app.data.db.AppDatabase.getInstance(context)
                val txs = db.txDao().listAll().map { it.toDomain() }
                val budget = db.budgetDao().listAll()
                    .firstOrNull { it.scope == "total" }?.amount ?: 0.0
                val today = LocalDate.now()
                val ym = YearMonth.now()
                val snap = Snapshot(
                    monthSpent = BudgetCalc.spentTotal(txs, ym),
                    todaySpent = round2(
                        txs.filter {
                            it.type == "expense" &&
                                    java.time.Instant.ofEpochMilli(it.ts)
                                        .atZone(java.time.ZoneId.systemDefault())
                                        .toLocalDate() == today
                        }.sumOf { it.amount }
                    ),
                    budget = budget,
                    // 小组件固定展示"当前月"，所以标签就是 M 月支出（跨年也不用带年份：它就是本月）
                    monthLabel = "${ym.monthValue}月支出"
                )
                if (bookId != Ledgers.id(context) || !PrivacyChoice.optional(context) ||
                    com.shanji.app.AppLock.enabled(context)) return@runCatching
                context.getSharedPreferences(com.shanji.app.data.Ledgers.key(context, PREFS), Context.MODE_PRIVATE).edit()
                    .putFloat("monthSpent", snap.monthSpent.toFloat())
                    .putFloat("todaySpent", snap.todaySpent.toFloat())
                    .putFloat("budget", snap.budget.toFloat())
                    .putString("monthLabel", snap.monthLabel)
                    .apply()
                ShanjiWidgetProvider.refresh(context)
            }
        }
    }

    /** Provider 侧：读快照并渲染到全部小组件实例 */
    fun render(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray
    ) {
        if (!PrivacyChoice.optional(context) || com.shanji.app.AppLock.enabled(context)) {
            manager.updateAppWidget(ids, WidgetViews.hidden(context))
            return
        }
        val prefs = context.getSharedPreferences(com.shanji.app.data.Ledgers.key(context, PREFS), Context.MODE_PRIVATE)
        val snap = Snapshot(
            monthSpent = prefs.getFloat("monthSpent", 0f).toDouble(),
            todaySpent = prefs.getFloat("todaySpent", 0f).toDouble(),
            budget = prefs.getFloat("budget", 0f).toDouble(),
            monthLabel = prefs.getString("monthLabel", null) ?: "本月支出"
        )
        val views = WidgetViews.build(context, snap)
        manager.updateAppWidget(ids, views)
    }
}
