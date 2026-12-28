package com.shanji.app.data

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.abs

/** A suggestion deliberately has no amount, note, payment account or saved time. */
internal data class FrequentItem(val name: String, val category: String)

internal object FrequentItems {
    private val mealPrefix = Regex("^(早饭|早餐|午饭|午餐|中饭|晚饭|晚餐|夜宵|宵夜)[ ·，：:#-]*")
    private val placeholders = (Categories.all + Categories.income).map { it.label }.toSet()
    private val amountOnly = Regex("[¥￥0-9., ]+元?")

    /** Rank using the time on the form, including backdated entries. A burst on one day
     * counts once. Half the weight remains after 30 days, and nearby hours wrap at midnight.
     */
    fun rank(txs: List<Tx>, type: String, at: LocalDateTime): List<FrequentItem> {
        if (type != "expense" && type != "income") return emptyList()
        val zone = ZoneId.systemDefault()
        val cutoff = at.atZone(zone).toInstant().toEpochMilli()
        val day = at.toLocalDate()
        val start = day.minusDays(180).atStartOfDay(zone).toInstant().toEpochMilli()
        val scores = mutableMapOf<FrequentItem, MutableMap<LocalDate, Double>>()
        for (tx in txs) {
            if (tx.type != type || tx.ts !in start..cutoff) continue
            val raw = tx.merchant.trim()
            // Group 午饭大盘鸡拌面 and 大盘鸡拌面. MealChoice will infer today's meal.
            val name = if (tx.category == "dining") raw.replaceFirst(mealPrefix, "") else raw
            if (name.isBlank() || name.length > 30 || name in placeholders || amountOnly.matches(name)) continue
            val whenUsed = toLocalDateTime(tx.ts)
            val usedDay = whenUsed.toLocalDate()
            val age = day.toEpochDay() - usedDay.toEpochDay()
            val gap = abs(at.hour - whenUsed.hour)
            val timing = when (minOf(gap, 24 - gap)) {
                0 -> 5.0
                1 -> 4.0
                2 -> 2.0
                else -> 1.0
            }
            val score = timing / (1 + age / 30.0)
            val item = FrequentItem(name, alignCategoryToType(type, tx.category))
            val days = scores.getOrPut(item) { mutableMapOf() }
            days[usedDay] = maxOf(days[usedDay] ?: 0.0, score)
        }
        return scores.entries.filter { it.value.size >= 2 }
            .map { it.key to it.value.values.sum() }
            .sortedWith(compareByDescending<Pair<FrequentItem, Double>> { it.second }
                .thenBy { it.first.name }.thenBy { it.first.category })
            .map { it.first }
    }

    fun suggest(ranked: List<FrequentItem>, typed: String, category: String?): List<FrequentItem> {
        val prefix = typed.trim()
        return ranked.asSequence()
            .filter { category == null || category == it.category }
            .filter { it.name.length > prefix.length && it.name.startsWith(prefix, ignoreCase = true) }
            .distinctBy { it.name.lowercase() }
            .take(3).toList()
    }
}
