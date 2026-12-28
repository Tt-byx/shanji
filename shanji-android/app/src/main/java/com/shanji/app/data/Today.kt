package com.shanji.app.data

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.MonthDay
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.ln

internal enum class MenuMode(val title: String) {
    REGULAR("随便吃点"), LIGHT("省一点"), FAVORITE("犒劳自己"), RETURN("好久没吃"), PICK("帮我决定")
}

internal data class Dish(
    val name: String,
    val meal: String,
    val entries: List<Tx>,
    val days: Int,
    val gap: Long,
    val median: Double,
    val liked: Boolean,
    val presetName: String
) {
    val last: LocalDate get() = toLocalDateTime(entries.first().ts).toLocalDate()
}

internal data class Menu(
    val dishes: List<Dish>,
    val recorded: Set<String>,
    val left: Double?,
    val today: LocalDate
) {
    // Pinned to the date so returning from another page (or the widget) won't roll a new dish.
    fun choices(meal: String, mode: MenuMode): List<Dish> {
        val candidates = dishes.filter { it.meal == meal && it.gap > 0 }
        val daily = left?.coerceAtLeast(0.0)?.div(today.lengthOfMonth() - today.dayOfMonth + 1)
        fun score(dish: Dish): Double {
            val recent = when (dish.gap) { 1L -> .2; 2L -> .55; else -> 1.0 }
            val budget = if (daily != null && dish.median > daily) .55 else 1.0
            return (1 + ln(dish.days.toDouble())) * recent * budget * (if (dish.liked) 1.65 else 1.0)
        }
        val regular = compareByDescending<Dish> { score(it) }.thenBy { it.name }
        return when (mode) {
            MenuMode.REGULAR -> candidates.sortedWith(regular)
            MenuMode.LIGHT -> candidates.sortedWith(compareBy<Dish> { it.median }.then(regular))
            MenuMode.FAVORITE -> candidates.sortedWith(compareByDescending<Dish> { it.liked }
                .thenByDescending { it.days >= 2 && it.gap >= 7 }.then(regular))
            MenuMode.RETURN -> candidates.sortedWith(compareByDescending<Dish> { it.gap }.then(regular))
            MenuMode.PICK -> candidates.sortedWith(regular).take(3)
                .shuffled(kotlin.random.Random(today.toEpochDay() + meal.hashCode())).take(1)
        }
    }
}

internal fun mealNow(hour: Int) = when (hour) {
    in 5..9 -> "早饭"
    in 10..14 -> "午饭"
    in 15..20 -> "晚饭"
    else -> "夜宵"
}

private val prefix = Regex("^(早饭|早餐|午餐|午饭|中饭|晚饭|晚餐|夜宵|宵夜)[ ·，：:#-]*")
private val placeholder = Regex("美团(外卖)?|饿了么|外卖|餐饮|.*食堂|吃饭|.*超市|.*便利店|拼单|[¥￥0-9., ]+元?")
private val drink = Regex("咖啡|奶茶|蜜雪冰城|饮料|零食|水果|矿泉水|可乐|雪糕|甜品|充值|酸奶|冰淇淋")

internal fun buildMenu(txs: List<Tx>, book: PersonalBook, now: LocalDateTime, diningBudget: Double): Menu {
    val today = now.toLocalDate()
    val zone = ZoneId.systemDefault()
    val start = today.minusYears(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val end = now.atZone(zone).toInstant().toEpochMilli()
    val dining = txs.filter { it.type == "expense" && it.category == "dining" && it.ts in start..end && it.amount > 0 }
    val habits = MealHabits(dining)
    val recorded = mutableSetOf<String>()
    val records = mutableMapOf<Pair<String, String>, MutableList<Tx>>()
    for (t in dining) {
        val meal = habits.label(t) ?: continue
        if (toLocalDateTime(t.ts).toLocalDate() == today) recorded += meal
        val name = t.merchant.trim().replaceFirst(prefix, "").trim()
        if (name.isBlank() || name.length > 30 || placeholder.matches(name) || drink.containsMatchIn(name)) continue
        records.getOrPut(meal to name) { mutableListOf() }.add(t)
    }
    val dishes = records.mapNotNull { (key, rows) ->
        val ordered = rows.sortedByDescending { it.ts }
        val latestRating = ordered.firstNotNullOfOrNull { book.ratings[it.id] }
        if (latestRating == -1) return@mapNotNull null
        val dates = ordered.map { toLocalDateTime(it.ts).toLocalDate() }.distinct()
        val costs = rows.map { it.amount }.sorted()
        val median = round2((costs[(costs.size - 1) / 2] + costs[costs.size / 2]) / 2)
        val (meal, name) = key
        val preset = if (name.length <= 28 && habits.predict(name, "", now.hour) != meal) meal + name else name
        Dish(name, meal, ordered, dates.size, ChronoUnit.DAYS.between(dates.first(), today),
            median, latestRating == 1, preset)
    }
    val left = diningBudget.takeIf { it > 0 }?.let {
        round2(it - BudgetCalc.spentOf(dining, YearMonth.from(today), "dining"))
    }
    return Menu(dishes, recorded, left, today)
}

fun widgetMeal(txs: List<Tx>, book: PersonalBook, now: LocalDateTime, diningBudget: Double = 0.0): String? {
    val menu = buildMenu(txs, book, now, diningBudget)
    val meal = mealNow(now.hour)
    if (meal in menu.recorded) return null
    return menu.choices(meal, MenuMode.REGULAR).firstOrNull()?.name
}

internal data class MemoryDay(val date: LocalDate, val title: String, val caption: String)

internal fun memoryDays(txs: List<Tx>, book: PersonalBook, menu: Menu, now: LocalDateTime): List<MemoryDay> {
    val today = now.toLocalDate()
    val end = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val rows = txs.filter { (it.type == "expense" || it.type == "income") && it.ts <= end }
    fun date(t: Tx) = toLocalDateTime(t.ts).toLocalDate()
    return buildList {
        book.chapters.map { it to LocalDate.parse(it.since) }
            .filter { (_, d) -> d <= today }.sortedByDescending { it.second }
            .forEach { (chapter, d) ->
                add(MemoryDay(d, chapter.name, "人生切片"))
            }
        rows.map(::date).filter { it < today && MonthDay.from(it) == MonthDay.from(today) }
            .distinct().sortedDescending().forEach { d ->
                add(MemoryDay(d, "${today.year - d.year} 年前的今天", "同一天的收支"))
            }
        rows.minByOrNull { it.ts }?.let { add(MemoryDay(date(it), "账本的第一笔收支", it.merchant)) }
        rows.filter { it.type == "income" }.minByOrNull { it.ts }?.let {
            add(MemoryDay(date(it), "第一笔收入", it.merchant))
        }
        rows.filter { it.type == "income" && it.category == "in_salary" }.minByOrNull { it.ts }?.let {
            add(MemoryDay(date(it), "第一笔工资", it.merchant))
        }
        rows.filter { it.type == "expense" && it.id in book.possessions }.minByOrNull { it.ts }?.let {
            add(MemoryDay(date(it), "陪伴最久的物品", book.names[it.id] ?: it.merchant))
        }
        menu.dishes.filter { it.gap >= 14 && it.days >= 2 }
            .sortedByDescending { it.days }.take(3).forEach {
                add(MemoryDay(it.last, it.name, "上次记这份${it.meal}，距今 ${it.gap} 天"))
            }
    }
}

internal fun pastDay(txs: List<Tx>, date: LocalDate, now: LocalDateTime): List<Tx> {
    val zone = ZoneId.systemDefault()
    val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
    val end = minOf(date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1,
        now.atZone(zone).toInstant().toEpochMilli())
    return txs.filter { it.ts in start..end }.sortedBy { it.ts }
}
