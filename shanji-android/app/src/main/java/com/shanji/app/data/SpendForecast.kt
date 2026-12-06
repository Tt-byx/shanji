package com.shanji.app.data

import java.time.LocalDate
import java.time.YearMonth

/**
 * 预消费拦截的纯算（v1.29，调研 §三 机会 6）。
 *
 * 调研给的两件事：
 * - 「超支预提醒」：基于历史节奏预测「照今天这样花，月底会超 ¥X」；
 * - 「本月还能花多少」：日均可用余额。
 *
 * 口径说明（重要，避免和预算卡各算一套）：
 * - 节奏 = 本月已花 ÷ 已过天数，再乘整月天数；这是"保持当前速度"的预测，不是"预测你会失控"；
 * - 预算 ≤ 0 时不做超支判断（没设预算就不制造焦虑），只给「还能花」；
 * - 今天之前的月份不预测（历史月份谈"月底会超"没有意义），由调用方只在当前月使用。
 */
object SpendForecast {

    data class Result(
        val daysInMonth: Int,
        val dayOfMonth: Int,
        /** 剩余天数（含今天之后的，今天当天不计） */
        val daysLeft: Int,
        val spent: Double,
        val budget: Double,
        /** 按当前节奏外推的整月支出 */
        val projected: Double,
        /** 预算 > 0 且预测超支 */
        val overBudget: Boolean,
        /** 预测超出金额（未超 = 0） */
        val overAmount: Double,
        /** 预算内还可花（可为负 = 已超） */
        val remain: Double,
        /** 剩余天数里每天还能花多少（预算已超 / 没设预算 = 0） */
        val dailyAllow: Double,
        /** 当前日均已花 */
        val pace: Double
    ) {
        /** 是否值得提醒（只在"当前节奏会超"或"已经超了"时提醒，否则安静） */
        val shouldWarn: Boolean get() = budget > 0 && (overBudget || remain < 0)
    }

    fun of(ym: YearMonth, spent: Double, budget: Double, today: LocalDate = LocalDate.now()): Result {
        val daysInMonth = ym.lengthOfMonth()
        // 历史月份按整月看（不预测）；当月按"已过天数"算节奏；未来月份按 1 天兜底
        val isCurrent = YearMonth.from(today) == ym
        val isPast = ym < YearMonth.from(today)
        val dayOfMonth = when {
            isPast -> daysInMonth
            !isCurrent -> 1
            else -> today.dayOfMonth
        }.coerceIn(1, daysInMonth)
        val daysLeft = (daysInMonth - dayOfMonth).coerceAtLeast(0)
        val pace = if (dayOfMonth > 0) round2(spent / dayOfMonth) else 0.0
        val projected = round2(pace * daysInMonth)
        val over = budget > 0 && projected > budget
        val overAmount = if (over) round2(projected - budget) else 0.0
        val remain = if (budget > 0) round2(budget - spent) else 0.0
        val dailyAllow = when {
            budget <= 0 -> 0.0
            remain <= 0 -> 0.0
            daysLeft <= 0 -> 0.0
            else -> round2(remain / daysLeft)
        }
        return Result(
            daysInMonth = daysInMonth, dayOfMonth = dayOfMonth, daysLeft = daysLeft,
            spent = round2(spent), budget = round2(budget), projected = projected,
            overBudget = over, overAmount = overAmount, remain = remain,
            dailyAllow = dailyAllow, pace = pace
        )
    }

    /** 给人看的一行（统计页卡片用）：先说结论，再给数字 */
    fun line(r: Result): String {
        val head = when {
            r.budget <= 0 -> "照这个节奏，月底约 ¥${fmtAmount(r.projected)}"
            r.remain < 0 -> "已超预算 ¥${fmtAmount(-r.remain)}"
            r.overBudget -> "照这个节奏月底约 ¥${fmtAmount(r.projected)}，会超 ¥${fmtAmount(r.overAmount)}"
            else -> "照这个节奏月底约 ¥${fmtAmount(r.projected)}，预算内还剩 ¥${fmtAmount(r.remain)}"
        }
        val tail = if (r.budget > 0 && r.daysLeft > 0 && r.remain > 0) {
            " · 剩 ${r.daysLeft} 天，每天还能花 ¥${fmtAmount(r.dailyAllow)}"
        } else if (r.budget > 0 && r.remain < 0) {
            " · 这个月别再花了"
        } else ""
        return head + tail
    }

    /** 注入 AI 上下文的一行（让模型知道"现在什么节奏、还剩多少可花"） */
    fun aiLine(r: Result): String =
        // D10：日均标注口径，避免和"整月天数"的算法各说一套
        "本月已花 ¥${fmtAmount(r.spent)}，日均 ¥${fmtAmount(r.pace)}（按已过 ${r.dayOfMonth} 天算），" +
            "按节奏月底约 ¥${fmtAmount(r.projected)}" +
            if (r.budget > 0) "，预算 ¥${fmtAmount(r.budget)}，剩余可花 ¥${fmtAmount(r.remain)}，日均可用 ¥${fmtAmount(r.dailyAllow)}" else ""
}