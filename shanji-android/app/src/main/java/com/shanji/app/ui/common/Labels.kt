package com.shanji.app.ui.common

import com.shanji.app.data.fmtAmount
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/**
 * 全 App 统一的展示文案口径（v1.39）。
 *
 * 为什么要有这一层：v1.38 审计发现同一个月在不同页面有五套长相——
 * `8/17`（搜索筛选）、`8月17日`（日历）、`2026 年 12 月`（复盘，年月之间还有空格）、
 * `MM-dd HH:mm`（我的页）、手打 `yyyy-MM-dd`（目标截止日）。用户读起来像五个 App。
 *
 * 口径（跟随 iOS 中文习惯，不是 ISO）：
 * - 今年内：`8月17日`；跨年：`2025年8月17日`
 * - 年月：`2026年12月`
 * - 年月日 + 时刻：`8月17日 14:30`
 */

/** 月份标题：`2026年12月`（不加空格，中文排版里年月之间不空） */
fun ymLabel(year: Int, month: Int): String = "${year}年${month}月"

fun ymLabel(ym: YearMonth): String = ymLabel(ym.year, ym.monthValue)

/** 日期：今年省略年份，跨年补上 */
fun dateLabel(date: LocalDate, today: LocalDate = LocalDate.now()): String =
    if (date.year == today.year) "${date.monthValue}月${date.dayOfMonth}日"
    else "${date.year}年${date.monthValue}月${date.dayOfMonth}日"

/** 日期 + 时刻 */
fun dateTimeLabel(dt: LocalDateTime, today: LocalDate = LocalDate.now()): String {
    val hh = dt.hour.toString().padStart(2, '0')
    val mm = dt.minute.toString().padStart(2, '0')
    return "${dateLabel(dt.toLocalDate(), today)} $hh:$mm"
}

/** 金额：统一带千分位与两位小数（展示层唯一入口，别再手写 String.format） */
fun money(n: Double): String = "¥${fmtAmount(n)}"

/** 带方向符号的金额：支出 −¥x / 收入 +¥x / 其余原样 */
fun signedMoney(n: Double, type: String): String = when (type) {
    "expense" -> "−${money(n)}"
    "income" -> "+${money(n)}"
    else -> money(n)
}