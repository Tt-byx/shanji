package com.shanji.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * v1.26 月度复盘（调研 §三 机会 4「内置技能库」的第一项）。
 *
 * 纯本地计算，一次点击出整份复盘：本月收支 / 环比 / 分类变化 / 大额支出 /
 * 预算使用 / 订阅体检 / 建议。不依赖 AI（AI 只是锦上添花，断网也能用）。
 */
data class CatChange(
    val key: String,
    val label: String,
    val amount: Double,
    val prev: Double
) {
    val delta: Double get() = amount - prev
    /** 环比百分比；上月为 0 时返回 null（避免除零） */
    val ratio: Double? get() = if (prev > 0.005) delta / prev else null
}

data class MonthlyReviewData(
    val ym: YearMonth,
    val income: Double,
    val expense: Double,
    val balance: Double,
    val prevIncome: Double,
    val prevExpense: Double,
    val prevBalance: Double,
    val cats: List<CatChange>,
    val top: List<Tx>,
    val budgetTotal: Double,
    val budgetUsedRatio: Double?,
    val subs: List<SubInsight>,
    val highlights: List<String>,
    val suggestions: List<String>
)

object MonthlyReview {

    fun monthOf(ts: Long): YearMonth =
        YearMonth.from(Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()))

    fun build(
        ym: YearMonth,
        txs: List<Tx>,
        budgetTotal: Double,
        recurring: List<Recurring>
    ): MonthlyReviewData {
        val prevYm = ym.minusMonths(1)

        fun sumOf(target: YearMonth, type: String): Double =
            txs.filter { it.type == type && monthOf(it.ts) == target }.sumOf { it.amount }

        val income = sumOf(ym, "income")
        val expense = sumOf(ym, "expense")
        val prevIncome = sumOf(prevYm, "income")
        val prevExpense = sumOf(prevYm, "expense")

        val cats = Categories.all.mapNotNull { c ->
            val cur = txs.filter { it.type == "expense" && monthOf(it.ts) == ym && it.category == c.key }
                .sumOf { it.amount }
            val prev = txs.filter { it.type == "expense" && monthOf(it.ts) == prevYm && it.category == c.key }
                .sumOf { it.amount }
            if (cur <= 0.005 && prev <= 0.005) null else CatChange(c.key, c.label, cur, prev)
        }.sortedByDescending { it.amount }

        val top = txs.filter { it.type == "expense" && monthOf(it.ts) == ym }
            .sortedByDescending { it.amount }
            .take(5)

        val usedRatio = if (budgetTotal > 0.005) expense / budgetTotal else null
        val subs = SubscriptionCheck.all(recurring, txs)

        val highlights = buildList {
            add("本月支出 ¥${fmtAmount(expense)}，收入 ¥${fmtAmount(income)}，结余 ¥${fmtAmount(income - expense)}")
            if (prevExpense > 0.005) {
                val d = expense - prevExpense
                val pct = d / prevExpense * 100
                add(
                    "环比上月支出${if (d >= 0) "增加" else "减少"} ¥${fmtAmount(kotlin.math.abs(d))}" +
                        "（${if (pct >= 0) "+" else ""}${String.format(java.util.Locale.US, "%.1f", pct)}%）"
                )
            }
            // D10（v1.30）：日均统一按「已过天数」算，和预消费拦截卡同一口径。
            // 历史月份自然等于整月天数；当月用今天的日号，才和"照这个节奏"能对上。
            val days = ym.lengthOfMonth()
            val elapsed = if (YearMonth.now() == ym) {
                LocalDate.now().dayOfMonth.coerceIn(1, days)
            } else days
            add("日均支出 ¥${fmtAmount(expense / elapsed)}（按已过 $elapsed 天算）")
            top.firstOrNull()?.let { add("最大单笔：${it.merchant.ifBlank { "未命名" }} ¥${fmtAmount(it.amount)}") }
            if (subs.isNotEmpty()) {
                add("固定支出 ${subs.size} 项，年费合计 ¥${fmtAmount(SubscriptionCheck.totalYearly(recurring))}")
            }
        }

        val suggestions = buildList {
            if (usedRatio != null) {
                if (usedRatio > 1.0) add("预算已超支 ¥${fmtAmount(expense - budgetTotal)}，下月建议先降 10% 再复盘")
                else if (usedRatio > 0.9) add("预算已用 ${(usedRatio * 100).toInt()}%，只剩 ¥${fmtAmount(budgetTotal - expense)}")
            } else if (expense > 0) {
                add("本月没设总预算——先设一个，复盘才有「花超了没有」的基准")
            }
            cats.filter { it.delta > 100 && (it.ratio ?: 0.0) > 0.5 }
                .take(2)
                .forEach { add("${it.label}环比涨 ${((it.ratio ?: 0.0) * 100).toInt()}%（+¥${fmtAmount(it.delta)}），值得看一眼") }
            subs.filter { it.suspectedUnused }.forEach {
                // D6：单位跟周期走——年付写「/年」，否则用户会以为 ¥298/月
                val unit = if (it.rule.cycle == "yearly") "/年" else "/月"
                val window = com.shanji.app.data.SubscriptionCheck.unusedWindowDays(it.rule)
                add("「${it.rule.merchant}」近 ${window} 天没消费，¥${fmtAmount(it.rule.amount)}$unit 可能白扣")
            }
            subs.filter { it.priceHike }.forEach {
                add("「${it.rule.merchant}」最近扣得比登记贵，可能涨价了")
            }
            if (cats.isNotEmpty() && (cats.first().amount / maxOf(expense, 0.01)) > 0.4) {
                add("${cats.first().label}占本月支出 ${((cats.first().amount / expense) * 100).toInt()}%，是第一大项")
            }
        }

        return MonthlyReviewData(
            ym = ym,
            income = income,
            expense = expense,
            balance = income - expense,
            prevIncome = prevIncome,
            prevExpense = prevExpense,
            prevBalance = prevIncome - prevExpense,
            cats = cats,
            top = top,
            budgetTotal = budgetTotal,
            budgetUsedRatio = usedRatio,
            subs = subs,
            highlights = highlights,
            suggestions = suggestions
        )
    }
}
