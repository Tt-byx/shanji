package com.shanji.app.ui.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.shanji.app.MainActivity
import com.shanji.app.R
import com.shanji.app.data.WidgetUpdater

/* 桌面小组件：渲染 WidgetUpdater 写入的摘要快照 */
class ShanjiWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        WidgetUpdater.render(context, appWidgetManager, appWidgetIds)
    }

    companion object {
        fun refresh(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(
                ComponentName(context, ShanjiWidgetProvider::class.java)
            )
            if (ids.isNotEmpty()) {
                WidgetUpdater.render(context, mgr, ids)
            }
        }
    }
}

object WidgetViews {
    fun hidden(context: Context) = RemoteViews(context.packageName, R.layout.widget_summary).apply {
        setTextViewText(R.id.widget_month_label, "闪记")
        setTextViewText(R.id.widget_month_spend, "已隐藏")
        setTextViewText(R.id.widget_today_spend, "")
        setTextViewText(R.id.widget_budget, "打开闪记查看")
        setOnClickPendingIntent(R.id.widget_root, openApp(context, 7101, "home"))
    }


    fun build(context: Context, snapshot: WidgetUpdater.Snapshot): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_summary)
        views.setTextViewText(
            R.id.widget_month_spend,
            "¥" + String.format("%,.2f", snapshot.monthSpent)
        )
        // 月份标签原来是布局里写死的「本月支出」，跨月不清刷新时永远显示"本月"——改成快照带出来
        views.setTextViewText(R.id.widget_month_label, snapshot.monthLabel)
        views.setTextViewText(
            R.id.widget_today_spend,
            "今日 ¥" + String.format("%,.2f", snapshot.todaySpent)
        )
        val budgetText = when {
            snapshot.budget <= 0 -> "未设预算"
            snapshot.monthSpent > snapshot.budget ->
                "已超支 ¥" + String.format("%,.2f", snapshot.monthSpent - snapshot.budget)
            else -> "预算 ¥" + String.format("%,.0f", snapshot.budget) +
                    " · 已花 " + (snapshot.monthSpent / snapshot.budget * 100).toInt() + "%"
        }
        views.setTextViewText(R.id.widget_budget, budgetText)

        // 小组件原来是纯只读（无任何 setOnClickPendingIntent），点了没反应 ——
        // 主体 → 打开首页明细；金额区 / 今日 → 直接打开「记一笔」弹层。
        // 用 MainActivity 已有的 nav extra 深链协议（nav=record 由 MainActivity 负责弹记账层）。
        views.setOnClickPendingIntent(R.id.widget_root, openApp(context, 7101, "home"))
        views.setOnClickPendingIntent(R.id.widget_month_spend, openApp(context, 7102, "record"))
        views.setOnClickPendingIntent(R.id.widget_today_spend, openApp(context, 7103, "record"))
        return views
    }

    /** 深链 PendingIntent：requestCode 各不相同，否则后建的会覆盖前一个的 extra */
    private fun openApp(context: Context, requestCode: Int, nav: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("nav", nav)
        }
        return PendingIntent.getActivity(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
