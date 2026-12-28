package com.shanji.app.data

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.roundToLong

/** Compare matching weekdays, never mixing partial and full-duration windows.
 * Missing entries are unknown. A trial never changes the ledger. */
data class TrialPeriod(
    val from: LocalDate, val to: LocalDate, val main: List<Tx>, val related: List<Tx>,
    val recordedDays: Int
) {
    val spent = round2(main.sumOf { it.amount })
    val extras = round2(related.sumOf { it.amount })
    val average = if (main.isEmpty()) null else spent / main.size
}

data class TrialReport(
    val current: TrialPeriod, val previous: TrialPeriod, val days: Int, val hits: Int
) {
    val averageDifference: Double? get() {
        val a = current.average ?: return null
        val b = previous.average ?: return null
        return round2((a - b) * current.main.size)
    }
    val netChange: Double? get() =
        if (previous.recordedDays == 0 || current.recordedDays == 0) null
        else round2(current.spent + current.extras - previous.spent - previous.extras)
}

fun Trial.report(txs: List<Tx>, today: LocalDate): TrialReport? {
    if (today < start) return null
    val stop = minOf(today, end)
    val length = ChronoUnit.DAYS.between(start, stop).toInt() + 1
    // Keep a stable baseline for the duration of the trial. Mondays are compared to Mondays.
    val gap = 7L * ((days + 6) / 7)
    val history = txs.filter { it.type == "expense" && toLocalDateTime(it.ts).toLocalDate() <= today }
    val habits = MealHabits(history)
    fun period(a: LocalDate, b: LocalDate): TrialPeriod {
        val primary = mutableListOf<Tx>()
        val secondary = mutableListOf<Tx>()
        val recorded = mutableSetOf<LocalDate>()
        for (t in history) {
            val day = toLocalDateTime(t.ts).toLocalDate()
            if (day !in a..b || weekdays && day.dayOfWeek.value > 5) continue
            recorded.add(day)
            fun matches(s: String) = Categories.of(t.category).label == s || habits.matches(t, s)
            if (matches(keyword)) primary += t
            else if (related.isNotBlank() && matches(related)) secondary += t
        }
        return TrialPeriod(a, b, primary.sortedByDescending { it.ts }, secondary.sortedByDescending { it.ts }, recorded.size)
    }
    val current = period(start, stop)
    return TrialReport(current, period(start.minusDays(gap), stop.minusDays(gap)), length,
        current.main.count { it.amount <= limit })
}

fun WorkPay.duration(amount: Double): String {
    if (amount == 0.0) return "0 分钟"
    val minutes = (amount / hourly * 60).roundToLong()
    return when {
        minutes < 1 -> "不足 1 分钟"
        minutes < 60 -> "$minutes 分钟"
        minutes >= 600000 -> "约 ${minutes / 60} 小时"
        minutes % 60 == 0L -> "${minutes / 60} 小时"
        else -> "${minutes / 60} 小时 ${minutes % 60} 分"
    }
}
