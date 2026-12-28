package com.shanji.app.data

import java.time.LocalDate
import java.time.YearMonth

data class DailyPlan(val reserved: Double, val perDay: Double)

/** 只预留启用的自动支出。提醒型订阅不代表已承诺付款。 */
fun dailyPlan(today: LocalDate, budget: Double, spent: Double, rules: List<Recurring>): DailyPlan {
    val month = YearMonth.from(today)
    val reserved = rules.sumOf { rule ->
        val due = month.atDay(rule.dayOfMonth.coerceIn(1, month.lengthOfMonth()))
        val applies = rule.enabled && rule.autoRecord && rule.type == "expense" &&
            (rule.cycle == "monthly" || rule.dueMonth == month.monthValue) &&
            due >= today && rule.lastRunDate < due.toString()
        if (applies) rule.amount else 0.0
    }
    val cents = Math.round((budget - spent - reserved) * 100).coerceAtLeast(0)
    return DailyPlan(round2(reserved), (cents / (month.lengthOfMonth() - today.dayOfMonth + 1)) / 100.0)
}
