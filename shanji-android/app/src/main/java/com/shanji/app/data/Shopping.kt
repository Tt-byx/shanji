package com.shanji.app.data

import java.time.LocalDate
import java.time.YearMonth

/** Local comparisons use item names and known aliases, never the private text of a review. */
internal object Shopping {
    private val groups = listOf(
        listOf("耳机", "airpods"), listOf("键盘"), listOf("鼠标"), listOf("显示器"),
        listOf("手机", "iphone"), listOf("平板", "ipad"), listOf("笔记本电脑", "macbook"),
        listOf("相机"), listOf("手表", "腕表"), listOf("音响", "音箱"), listOf("运动鞋", "跑鞋"),
        listOf("背包", "双肩包"), listOf("充电宝", "移动电源"), listOf("电饭煲", "电饭锅")
    )
    private val generic = setOf("淘宝", "天猫", "京东", "拼多多", "闲鱼", "微信", "支付宝", "购物", "其他", "抖音", "日用品")
    private val accessory = Regex("保护套|耳机套|手机壳|手机膜|手机支架|键盘膜|键帽|鼠标垫|充电线|收纳盒")
    private fun key(name: String) = name.lowercase().filter { it.isLetterOrDigit() }

    fun similar(first: String, second: String): Boolean {
        val a = key(first)
        val b = key(second)
        if (a.length < 2 || b.length < 2 || a in generic || b in generic) return false
        if (a == b) return true
        if (accessory.containsMatchIn(a) || accessory.containsMatchIn(b)) return false
        return a.contains(b) || b.contains(a) || groups.any { names -> names.any { it in a } && names.any { it in b } }
    }

    fun history(name: String, txs: List<Tx>, book: PersonalBook, today: LocalDate) =
        txs.filter { t ->
            t.type == "expense" && toLocalDateTime(t.ts).toLocalDate() <= today &&
                (similar(name, book.names[t.id] ?: t.merchant) ||
                    (t.category == "shopping" && similar(name, t.note)))
        }.sortedByDescending { it.ts }

    /** Multiple lunch payments on the same date are one day's lunch, not several meals. */
    fun lunches(txs: List<Tx>, today: LocalDate): List<Tx> {
        val cutoff = today.minusDays(89)
        val recent = txs.filter { it.type == "expense" && it.category == "dining" &&
            toLocalDateTime(it.ts).toLocalDate() in cutoff..today }
        val habits = MealHabits(recent)
        return recent.filter { habits.label(it) == "午饭" }.sortedByDescending { it.ts }
    }

    fun lunchEquivalent(price: Double, lunches: List<Tx>): Double? {
        val days = lunches.map { toLocalDateTime(it.ts).toLocalDate() }.distinct().size
        val total = lunches.sumOf { it.amount }
        return if (days < 3 || total <= 0) null else price * days / total
    }

    fun afterBudget(price: Double, txs: List<Tx>, budget: Double, today: LocalDate): Double? =
        if (budget > 0) round2(budget - BudgetCalc.spentTotal(txs, YearMonth.from(today)) - price) else null

    fun due(t: Tx, book: PersonalBook, today: LocalDate): Boolean {
        if (t.type != "expense") return false
        val age = ownedDays(t, today) - 1
        val note = book.notes[t.id]
        if (!note?.reason.isNullOrBlank() && note?.review.isNullOrBlank()) return age >= 30 && t.id !in book.ratings
        return t.category == "shopping" && t.amount >= 100 && age >= 7 &&
            t.id !in book.ratings && note?.review.isNullOrBlank()
    }

    /** Preserves the latest reason even if it was edited while the entry sheet was open. */
    fun bought(book: PersonalBook, wish: Wish, tx: Tx): PersonalBook {
        if (tx.type != "expense") return book
        // A review on a dropped wish explains the decision not to buy. It isn't a review of the new purchase.
        val reason = book.notes[wish.id]?.reason.orEmpty()
        return book.copy(
            wishes = book.wishes.filterNot { it.id == wish.id },
            possessions = book.possessions + tx.id,
            notes = if (reason.isBlank()) book.notes - wish.id else (book.notes - wish.id) + (tx.id to PurchaseNote(reason))
        )
    }

    fun annotate(book: PersonalBook, id: String, note: PurchaseNote) =
        book.copy(notes = if (note.reason.isBlank() && note.review.isBlank()) book.notes - id
            else book.notes + (id to note))

    enum class Rule(val label: String) {
        REGRET("不买后悔的东西"), TEA("奶茶少花一半"), MEMBERSHIP("不买会员与订阅")
    }

    data class Saving(val tx: Tx, val retained: Double, val rule: Rule?)

    /** Each expense contributes once, with a full exclusion taking precedence over a reduction.
     *  Null override restores the preset; a Boolean forces explicit inclusion or exclusion. */
    fun alternatives(
        txs: List<Tx>, book: PersonalBook, today: LocalDate, rules: Set<Rule>,
        overrides: Map<String, Boolean> = emptyMap()
    ): List<Saving> {
        val start = today.minusYears(1).plusDays(1)
        return txs.asSequence().filter { it.type == "expense" && it.amount > 0 &&
            toLocalDateTime(it.ts).toLocalDate() in start..today }.distinctBy { it.id }.map { t ->
            val text = t.merchant + " " + t.note
            val rule = when {
                Rule.REGRET in rules && book.ratings[t.id] == -1 -> Rule.REGRET
                Rule.MEMBERSHIP in rules && ("会员" in text || "订阅" in text) -> Rule.MEMBERSHIP
                Rule.TEA in rules && "奶茶" in text -> Rule.TEA
                else -> null
            }
            val retained = when (overrides[t.id]) {
                true -> t.amount
                false -> 0.0
                null -> when (rule) {
                    Rule.TEA -> round2(t.amount / 2)
                    null -> 0.0
                    else -> t.amount
                }
            }
            Saving(t, retained, if (t.id in overrides) null else rule)
        }.sortedByDescending { it.tx.ts }.toList()
    }

    fun forGoal(goal: Goal, savings: List<Saving>): Double =
        round2(savings.filter { it.tx.ts >= goal.createdAt }.sumOf { it.retained })
}
