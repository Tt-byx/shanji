package com.shanji.app.data

import java.time.LocalDate
import java.time.temporal.ChronoUnit.DAYS
import kotlin.math.abs

private val mealPrefix = Regex("^(早饭|早餐|午饭|午餐|中饭|晚饭|晚餐|夜宵|宵夜)[ ·，：:#-]*")
private val generic = Categories.all.map { it.label }.toSet() + setOf(
    "消费", "支出", "付款", "转账", "未知", "未填商户", "未分类", "微信", "支付宝", "淘宝", "京东",
    "超市", "便利店", "食堂", "美团", "饿了么", "外卖", "美团外卖", "拼多多", "零食", "打车"
)
private val mixed = Regex("拼单|合单|代付|报销|加料|加蛋|加肉|双人|多人|团购|满减|优惠|折扣|退款|[2-9两二三四五六七八九十]份|[×xX] *[2-9]")

private fun itemName(name: String, category: String): String? {
    val clean = if (category == "dining") name.trim().replaceFirst(mealPrefix, "") else name.trim()
    return clean.takeIf { it.length in 2..30 && it !in generic && it.any(Char::isLetter) }
}

private fun Tx.comparableName(): String? {
    if (type != "expense" || !amount.isFinite() || amount < 0.01 ||
        mixed.containsMatchIn(merchant) || mixed.containsMatchIn(note)) return null
    return itemName(merchant, category)
}

private val Tx.date get() = toLocalDateTime(ts).toLocalDate()

/** Previous amount actually paid. Never substitutes an amount in the editor. */
fun previousPrice(txs: List<Tx>, name: String, category: String, before: Long): Double? {
    val key = itemName(name, category) ?: return null
    return txs.asSequence().filter { it.ts < before && it.category == category && it.comparableName() == key }
        .maxByOrNull { it.ts }?.amount
}

internal data class PriceLine(val name: String, val category: String, val old: List<Tx>, val recent: List<Tx>) {
    val oldTotal = round2(old.sumOf { it.amount })
    val newTotal = round2(recent.sumOf { it.amount })
    val oldMean = oldTotal / old.size
    val newMean = newTotal / recent.size
    val change = round2(newTotal - oldTotal)
    // Attribute the interaction to the second step. Keep rounding residuals in that step too.
    val frequency = round2((recent.size - old.size) * oldMean)
    val paid = round2(change - frequency)
    val sameCount = round2(old.size * newMean)
    val percent = (newMean / oldMean - 1) * 100
}

internal class PriceReport(val lines: List<PriceLine>, val count: Int) {
    val covered = lines.sumOf { it.old.size + it.recent.size }
    val previous = round2(lines.sumOf { it.oldTotal })
    val atCurrentMeans = round2(lines.sumOf { it.sameCount })
    val percent = if (previous > 0) (atCurrentMeans / previous - 1) * 100 else null
}

/** Fixed previous quantities, not an unweighted average of percentage changes. */
internal fun priceReport(txs: List<Tx>, today: LocalDate, days: Int): PriceReport {
    require(days > 0)
    val split = today.minusDays(days - 1L)
    val start = split.minusDays(days.toLong())
    val expenses = txs.filter { it.type == "expense" && it.date in start..today }
    val lines = expenses.mapNotNull { t -> t.comparableName()?.let { (it to t.category) to t } }
        .groupBy({ it.first }, { it.second }).mapNotNull { (key, rows) ->
            if (rows.size < 4 || rows.maxOf { it.amount } > rows.minOf { it.amount } * 1.5) return@mapNotNull null
            val (old, recent) = rows.sortedBy { it.ts }.partition { it.date < split }
            if (old.firstOrNull()?.date == old.lastOrNull()?.date ||
                recent.firstOrNull()?.date == recent.lastOrNull()?.date) return@mapNotNull null
            PriceLine(key.first, key.second, old, recent)
        }.sortedWith(compareByDescending<PriceLine> { abs(it.sameCount - it.oldTotal) }
            .thenByDescending { it.old.size + it.recent.size }.thenBy { it.name })
    return PriceReport(lines, expenses.size)
}

internal class LifeComparison(val days: Long, val before: List<Tx>, val after: List<Tx>) {
    val previous = Ledger.summary(before)
    val current = Ledger.summary(after)
    val comparable = before.any { it.type == "expense" } && after.any { it.type == "expense" }
}

/** Exclude the partial current day and cap both periods at the recorded history. */
internal fun compareLife(txs: List<Tx>, since: LocalDate, today: LocalDate, days: Int): LifeComparison {
    require(days > 0)
    val rows = txs.filter { it.type == "expense" || it.type == "income" }
    val earliest = rows.minOfOrNull { it.date } ?: since
    val span = minOf(days.toLong(), DAYS.between(earliest, since), DAYS.between(since, today)).coerceAtLeast(0)
    val start = since.minusDays(span)
    val end = since.plusDays(span)
    val (before, after) = rows.filter { it.date >= start && it.date < end }.partition { it.date < since }
    return LifeComparison(span, before, after)
}

internal data class LifeFinding(val title: String, val fact: String, val rows: List<Tx>)

/** Descriptive observations with exact supporting rows. No inference of intent or personality. */
internal fun lifeFindings(txs: List<Tx>, book: PersonalBook, today: LocalDate, days: Int): List<LifeFinding> {
    val start = today.minusDays(days - 1L)
    val rows = txs.filter { it.type == "expense" && it.date in start..today }
    fun List<Tx>.dates() = mapTo(hashSetOf()) { it.date }.size
    fun List<Tx>.sum() = "¥" + fmtAmount(sumOf { it.amount })
    return buildList {
        val favorite = rows.filter { it.category == "dining" }
            .groupBy { itemName(it.merchant, it.category) }.filterKeys { it != null }
            .entries.maxByOrNull { it.value.dates() }
        if (favorite != null && favorite.value.dates() >= 4) {
            val hits = favorite.value
            add(LifeFinding("回头客", "有 ${hits.dates()} 天记过「${favorite.key}」，共 ${hits.size} 笔，合计 ${hits.sum()}。", hits))
        }
        val leisure = rows.filter { it.category == "entertainment" }
        val weekend = leisure.filter { it.date.dayOfWeek.value >= 6 }
        if (leisure.dates() >= 5 && weekend.size * 3 >= leisure.size * 2)
            add(LifeFinding("周末体验派", "${leisure.size} 笔娱乐支出里，${weekend.size} 笔在周末，周末合计 ${weekend.sum()}。", leisure))

        val shopping = rows.filter { it.category == "shopping" }
        val late = shopping.filter { toLocalDateTime(it.ts).hour !in 5..21 }
        if (shopping.size >= 8 && late.dates() >= 4 && late.size * 2 >= shopping.size)
            add(LifeFinding("深夜购物者", "${shopping.size} 笔购物里，有 ${late.size} 笔记在夜间 22 时至次日 5 时前，共 ${late.sum()}。", shopping))

        val rated = book.reviewed(rows)
        val worth = rated.filter { book.ratings[it.id] == 1 }
        if (rated.dates() >= 5 && worth.size * 4 >= rated.size * 3)
            add(LifeFinding("满意之选", "在已评价的 ${rated.size} 笔支出里，你把 ${worth.size} 笔评为值得，合计 ${worth.sum()}。", rated))

        val ratedShopping = book.reviewed(shopping)
        val (night, day) = ratedShopping.partition { toLocalDateTime(it.ts).hour !in 5..21 }
        if (night.dates() >= 5 && day.dates() >= 5) {
            val badNight = night.count { book.ratings[it.id] == -1 }
            val badDay = day.count { book.ratings[it.id] == -1 }
            if (badNight >= 3 && badNight.toDouble() / night.size - badDay.toDouble() / day.size >= .2)
                add(LifeFinding("夜里的决定", "已评价的购物中，夜间 22 时至次日 5 时前有 $badNight / ${night.size} 笔标为后悔，其余时段为 $badDay / ${day.size} 笔。", ratedShopping))
        }
        val salaries = txs.filter { it.type == "income" && it.category == "in_salary" &&
            it.date in start..today.minusDays(3) }
        if (salaries.dates() >= 3 && shopping.dates() >= 8) {
            val salaryDays = salaries.mapTo(hashSetOf()) { it.date }
            val window = salaryDays.flatMap { listOf(it, it.plusDays(1), it.plusDays(2)) }.toSet()
            val close = shopping.filter { it.date in window }
            if (close.dates() >= 4 && close.size.toLong() * days >= 2L * window.size * shopping.size)
                add(LifeFinding("发薪日附近", "看已过满 3 天的 ${salaryDays.size} 个发薪日。到账当天及之后两天共覆盖 ${window.size} 天，记下了 ${shopping.size} 笔购物中的 ${close.size} 笔。", salaries + shopping))
        }

        val routes = rows.filter { it.category == "transport" }
        val rail = routes.filter { "地铁" in it.merchant || "地铁" in it.note }
        if (rail.dates() >= 6 && rail.size * 2 >= routes.size)
            add(LifeFinding("地铁常客", "${routes.size} 笔交通支出里，${rail.size} 笔提到了地铁，分布在 ${rail.dates()} 天。", routes))

        val fridays = rows.filter { it.date.dayOfWeek.value == 5 && toLocalDateTime(it.ts).hour >= 18 }
        val others = rows.filter { it.date.dayOfWeek.value <= 4 && toLocalDateTime(it.ts).hour >= 18 }
        if (fridays.dates() >= 4 && others.dates() >= 8) {
            val a = fridays.sumOf { it.amount } / fridays.dates()
            val b = others.sumOf { it.amount } / others.dates()
            if (a >= b * 1.2) add(LifeFinding("星期五之夜",
                "只看有记账的晚上，周五 18 时后平均 ¥${fmtAmount(a)}，周一至周四为 ¥${fmtAmount(b)}。", fridays + others))
        }
    }
}
