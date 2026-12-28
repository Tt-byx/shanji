package com.shanji.app.data

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** Derived only from the current ledger. No global training data or merchant uploads. */
class MealHabits(txs: List<Tx>) {
    companion object {
        val labels = listOf("早饭", "午饭", "晚饭", "夜宵")
        private val aliases = listOf("早餐|早饭", "午饭|午餐|中饭", "晚餐|晚饭", "夜宵|宵夜")
            .map { Regex(it) }
        private val snacks = Regex("零食|奶茶|咖啡|饮料|水果|矿泉水|可乐|雪糕|甜品|超市|便利店|充值|酸奶|瓶装|冰淇淋|面包店")
        private val food = Regex("面|粉|饭|饺|馄饨|包子|粥|炒菜|鸡|米线|食堂|外卖|麻辣烫|汉堡|烧烤|火锅|盖浇|馍|煎饼|饼|烤肉|快餐|豆浆|小笼|鱼|寿司")
        const val SKIP = "#不分餐"
        fun explicit(text: String) = aliases.indexOfFirst { it.containsMatchIn(text) }.let { labels.getOrNull(it) }
        private fun core(text: String) = aliases.fold(text) { s, r -> s.replace(r, "") }
            .trim(' ', '·', '，', '：', '#')
        private fun period(h: Int) = when (h) {
            in 6..9 -> "早饭"
            in 11..13 -> "午饭"
            in 17..19 -> "晚饭"
            else -> null
        }
    }

    private val hours = Array(24) { mutableListOf<String>() }
    private val dishes = mutableMapOf<String, MutableList<Pair<Int, String>>>()
    init {
        for (t in txs) {
            if (t.type != "expense" || t.category != "dining" || SKIP in t.note) continue
            val meal = explicit(t.merchant + " " + t.note) ?: continue
            val h = toLocalDateTime(t.ts).hour
            hours[h].add(meal)
            val key = core(t.merchant)
            if (key.isNotBlank()) dishes.getOrPut(key) { mutableListOf() }.add(h to meal)
        }
    }
    private fun consensus(samples: List<String>, min: Int): String? {
        val top = samples.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return null
        return top.key.takeIf { top.value >= min && top.value * 4 >= samples.size * 3 }
    }

    fun predict(name: String, note: String, hour: Int): String? {
        val text = "$name $note"
        if (SKIP in note || explicit(text) != null || snacks.containsMatchIn(text)) return null
        val known = dishes[core(name)]
        if (known == null && !food.containsMatchIn(text)) return null
        val sameTime = known.orEmpty().filter { kotlin.math.abs(it.first - hour) <= 1 }.map { it.second }
        return consensus(sameTime, 2) ?: consensus(hours[hour], 3)
            ?: period(hour).takeIf { hours[hour].size < 3 }
    }

    fun label(t: Tx): String? {
        if (t.type != "expense" || t.category != "dining" || SKIP in t.note) return null
        return explicit(t.merchant + " " + t.note) ?: predict(t.merchant, t.note, toLocalDateTime(t.ts).hour)
    }

    fun matches(t: Tx, query: String): Boolean {
        val key = query.trim()
        if (key.isEmpty() || t.merchant.contains(key, true) || t.note.contains(key, true)) return true
        val meal = explicit(key) ?: return false
        val rest = core(key)
        return label(t) == meal && (rest.isEmpty() || t.merchant.contains(rest, true) || t.note.contains(rest, true))
    }
}

@Serializable
data class Watch(val keyword: String = "", val category: String = "") {
    val title get() = listOfNotNull(category.takeIf { it.isNotEmpty() }?.let { Categories.of(it).label },
        keyword.takeIf { it.isNotBlank() }).joinToString(" · ")
    fun hits(txs: List<Tx>, habits: MealHabits, month: YearMonth) =
        Ledger.monthTx(txs, month).filter { it.type == "expense" && (category.isBlank() || it.category == category) &&
            habits.matches(it, keyword) }
    companion object {
        fun suggest(question: String): Watch {
            val word = MealHabits.explicit(question) ?: listOf("外卖","奶茶","咖啡","打车","地铁","游戏","零食","电影","淘宝","京东","大盘鸡")
                .firstOrNull { it in question }
            if (word != null) return Watch(word)
            val cat = Categories.all.firstOrNull { it.label in question }
            if (cat != null) return Watch(category = cat.key)
            val clean = question.replace(Regex("这个月|本月|上个月|上月|最近|我|帮我|请问|查一下|一共|总共|花了多少钱|花了多少|多少钱|消费|支出|费用|多少|[？?。 ]"), "")
            return Watch(clean.takeIf { it.length in 2..10 }.orEmpty())
        }
    }
}

@Serializable
data class Wish(val name: String, val price: Double, val since: String, val days: Int, val dropped: Boolean = false, val id: String = "") {
    fun remaining(today: LocalDate) = ChronoUnit.DAYS.between(today, LocalDate.parse(since).plusDays(days.toLong())).coerceAtLeast(0)
}

@Serializable
data class PurchaseNote(val reason: String = "", val review: String = "")

@Serializable
data class Chapter(val id: String, val name: String, val since: String)

@Serializable
data class WorkPay(val salary: Double, val costs: Double, val hours: Double, val commute: Double) {
    val hourly: Double get() = (salary - costs) / (hours + commute)
}

@Serializable
data class Trial(
    val id: String, val keyword: String, val since: String, val days: Int, val limit: Double,
    val weekdays: Boolean = false, val perEntry: Boolean = true, val related: String = "",
    val until: String = "", val verdict: String = ""
) {
    val start get() = LocalDate.parse(since)
    val end get() = if (until.isNotEmpty()) LocalDate.parse(until) else start.plusDays(days - 1L)
}

@Serializable
data class PersonalBook(
    val watches: List<Watch> = emptyList(),
    val ratings: Map<String, Int> = emptyMap(),
    val possessions: Set<String> = emptySet(),
    val names: Map<String, String> = emptyMap(),
    val wishes: List<Wish> = emptyList(),
    val notes: Map<String, PurchaseNote> = emptyMap(),
    val chapters: List<Chapter> = emptyList(),
    val trials: List<Trial> = emptyList(),
    val pay: WorkPay? = null
) {
    fun reviewed(txs: List<Tx>) = txs.filter { it.type == "expense" && it.id in ratings }
    fun regret(txs: List<Tx>): Double? {
        val rated = reviewed(txs)
        val sum = rated.sumOf { it.amount }
        return if (sum <= 0) null else rated.filter { ratings[it.id] == -1 }.sumOf { it.amount } / sum * 100
    }
}

fun ownedDays(tx: Tx, today: LocalDate) =
    (ChronoUnit.DAYS.between(toLocalDateTime(tx.ts).toLocalDate(), today) + 1).coerceAtLeast(1)

/** Exact month totals are available offline. Leave compound requests to the agent. */
fun mealAnswer(question: String, txs: List<Tx>, current: YearMonth): String? {
    val meal = MealHabits.explicit(question) ?: return null
    val plain = question.replace(Regex("[ ，。？?！]"), "")
    if (!Regex("(帮我|请|我|查一下|看看|算一下)*(上个月|上月|这个月|本月)?(我|的)*(午餐|午饭|中饭|早餐|早饭|晚饭|晚餐|夜宵|宵夜)(的|一共|总共|累计|总计|总)*(花了多少钱|花了多少|多少钱|花费多少|支出多少|支出|消费多少|消费了多少|几笔|多少笔|花了几笔)").matches(plain)) return null
    val month = if ("上月" in plain || "上个月" in plain) current.minusMonths(1) else current
    val habits = MealHabits(txs)
    val hits = Watch(meal, "dining").hits(txs, habits, month)
    val estimated = hits.count { MealHabits.explicit(it.merchant + " " + it.note) == null }
    val summary = "${month.year} 年 ${month.monthValue} 月，$meal 共 ${hits.size} 笔，合计 ¥${fmtAmount(hits.sumOf { it.amount })}。"
    val note = if (estimated > 0) "其中 $estimated 笔按菜名和用餐时段推测。" else ""
    return summary + note + "\n#CARD#" +
        """{"title":"$meal · $month","lines":[],"buttons":[{"label":"查看明细","fn":"queryTx","params":{"origin":"mealLocal","month":"$month","keyword":"$meal","category":"dining","type":"expense"}}]}"""
}
