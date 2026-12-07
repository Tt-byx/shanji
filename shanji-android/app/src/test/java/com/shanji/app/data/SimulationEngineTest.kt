package com.shanji.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * v1.37 L1 推演引擎单测（方案 §2.3 要求 ≥8 个用例）。
 *
 * 全部用固定数据 + 固定 today，不依赖 Android、不依赖设备日期：
 * 同样输入必定同样输出，这是 L1 可审计的前提。
 */
class SimulationEngineTest {

    private val today = LocalDate.of(2026, 12, 7)

    private fun account(initial: Double = 20_000.0) =
        Account(id = "acc_cash", name = "现金", type = "cash", initialBalance = initial, isDefault = true)

    private fun tx(type: String, amount: Double, ym: YearMonth, day: Int = 15): Tx {
        val ts = ym.atDay(day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        return Tx(
            id = "t_${type}_${ym}_$amount", type = type, amount = amount,
            merchant = "m", category = "dining", ts = ts
        )
    }

    /** 两个月：每月收入 5000 / 支出 3000 → 月结余 2000 */
    private fun twoMonths(): List<Tx> = listOf(
        tx("income", 5000.0, YearMonth.of(2026, 10)),
        tx("expense", 3000.0, YearMonth.of(2026, 10)),
        tx("income", 5000.0, YearMonth.of(2026, 11)),
        tx("expense", 3000.0, YearMonth.of(2026, 11))
    )

    private fun run(txs: List<Tx>, scenario: Scenario, goals: List<Goal> = emptyList()) =
        SimulationEngine.run(txs, listOf(account()), goals, scenario, today)

    @Test
    fun baseline_uses_completed_months_and_flags_insufficient() {
        val b = SimulationEngine.baseline(twoMonths(), listOf(account()), today)
        assertEquals(2, b.monthsUsed)
        assertEquals(5000.0, b.incomeMedian, 0.001)
        assertEquals(3000.0, b.expenseMedian, 0.001)
        assertEquals(2000.0, b.balanceMedian, 0.001)
        // 现金 = 初始 20000 + 已发生的收入 10000 − 已发生的支出 6000
        assertEquals(24_000.0, b.startingCash, 0.001)
        assertFalse(b.dataSufficient)
    }

    @Test
    fun baseline_median_ignores_extreme_month() {
        val txs = twoMonths() + listOf(
            tx("income", 90_000.0, YearMonth.of(2026, 9)),
            tx("expense", 3000.0, YearMonth.of(2026, 9))
        )
        val b = SimulationEngine.baseline(txs, listOf(account()), today)
        assertEquals(3, b.monthsUsed)
        // 三个月的收入 5000/5000/90000，中位仍是 5000（均值会是 33,333）
        assertEquals(5000.0, b.incomeMedian, 0.001)
        assertEquals(2000.0, b.balanceMedian, 0.001)
    }

    @Test
    fun quit_runway_is_first_month_cash_goes_negative() {
        // 从第 3 个月起收入为 0：前两月各 +2000，之后每月 -3000
        val r = run(
            twoMonths(),
            Scenario(
                months = 12,
                incomeDelta = -5000.0,
                incomeChangeFromMonth = 3
            )
        )
        assertEquals(2000.0, r.months[0].balance, 0.001)
        assertEquals(-3000.0, r.months[2].balance, 0.001)
        assertEquals(3, r.firstNegativeMonth)
        // 现金 24000：前两月 +2000 → 28000，之后每月 -3000，第 12 个月末转负
        assertEquals(12, r.runwayMonths)
        assertEquals(4000.0, r.months[9].cumulative, 0.001)
        assertEquals(-2000.0, r.months[11].cumulative, 0.001)
    }

    @Test
    fun one_off_expense_lands_on_exact_month() {
        val r = run(
            twoMonths(),
            Scenario(months = 12, oneOffs = listOf(OneOff(3, 10_000.0, "大额")))
        )
        assertEquals(-8000.0, r.months[2].balance, 0.001)
        assertEquals(20_000.0, r.months[2].cumulative, 0.001)
        assertEquals(22_000.0, r.months[3].cumulative, 0.001)
        assertEquals(3, r.firstNegativeMonth)
        // 现金 24000 足够扛住这一笔，只是当月结余转负，不会见底
        assertNull(r.runwayMonths)
    }

    @Test
    fun income_raise_is_linear_and_exact() {
        val r = run(
            twoMonths(),
            Scenario(months = 12, incomeDelta = 500.0, incomeChangeFromMonth = 1)
        )
        assertTrue(r.months.all { it.balance == 2500.0 })
        // 现金 24000 + 12 × 2500
        assertEquals(54_000.0, r.months.last().cumulative, 0.001)
        assertNull(r.runwayMonths)
    }

    @Test
    fun cutting_subscriptions_reduces_expense() {
        val r = run(twoMonths(), Scenario(months = 12, expenseDelta = -500.0))
        assertEquals(2500.0, r.months[0].expense, 0.001)
        assertEquals(2500.0, r.months[0].balance, 0.001)
        assertEquals(2500.0, r.steadyMonthlyBalance, 0.001)
    }

    @Test
    fun goal_impact_compares_baseline_and_simulation() {
        val goal = Goal(id = "g1", name = "旅行", target = 30_000.0, createdAt = 0L)
        val r = run(
            twoMonths(),
            Scenario(months = 12, incomeDelta = 500.0),
            listOf(goal)
        )
        val impact = r.goalImpacts.single()
        // 已存 4000，缺 26000：基线 2000/月 → 13 个月；推演 2500/月 → 11 个月
        assertEquals(13, impact.baselineDoneMonth)
        assertEquals(11, impact.simulatedDoneMonth)
        assertEquals(-2, impact.shiftMonths)
        assertFalse(impact.unreachable)
    }

    @Test
    fun goal_becomes_unreachable_after_quitting() {
        val goal = Goal(id = "g1", name = "旅行", target = 30_000.0, createdAt = 0L)
        val r = run(
            twoMonths(),
            Scenario(months = 12, incomeDelta = -5000.0, incomeChangeFromMonth = 3),
            listOf(goal)
        )
        val impact = r.goalImpacts.single()
        assertNull(impact.simulatedDoneMonth)
        assertTrue(impact.unreachable)
    }

    @Test
    fun zero_balance_is_not_a_runway() {
        val txs = listOf(
            tx("income", 5000.0, YearMonth.of(2026, 10)),
            tx("expense", 5000.0, YearMonth.of(2026, 10))
        )
        val r = SimulationEngine.run(
            txs, listOf(account(1000.0)), emptyList(), Scenario(months = 3), today
        )
        assertNull(r.runwayMonths)
        assertNull(r.firstNegativeMonth)
        assertEquals(1000.0, r.months.last().cumulative, 0.001)
    }

    @Test
    fun no_data_does_not_crash() {
        val r = SimulationEngine.run(emptyList(), emptyList(), emptyList(), Scenario(months = 6), today)
        assertEquals(0, r.baseline.monthsUsed)
        assertFalse(r.dataSufficient)
        assertEquals(6, r.months.size)
        assertNull(r.runwayMonths)
        assertNull(r.firstNegativeMonth)
    }

    @Test
    fun horizon_is_clamped() {
        assertEquals(1, run(twoMonths(), Scenario(months = 0)).months.size)
        assertEquals(120, run(twoMonths(), Scenario(months = 999)).months.size)
    }
}