package com.shanji.app.data

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class LifeAnalysisTest {
    private val today = LocalDate.of(2026, 1, 19)
    private fun row(age: Int, amount: Double = 15.0, name: String = "拌面", category: String = "dining",
                    type: String = "expense", hour: Int = 12, note: String = ""): Tx {
        val ts = today.minusDays(age.toLong()).atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        return Tx("$ts-$name", type, amount, name, category, note, ts)
    }

    @Test fun priceEffectsReconcileToTotalAndDoNotDoubleCount() {
        val old = (30..37).map { row(it, 15.0, "午饭拌面") }
        val recent = (0..9).map { row(it, 16.0) }
        val report = priceReport(old + recent, today, 30)
        val item = report.lines.single()
        assertEquals(18, report.covered)
        assertEquals(40.0, item.change, .001)
        assertEquals(30.0, item.frequency, .001)
        assertEquals(10.0, item.paid, .001)
        assertEquals(128.0, report.atCurrentMeans, .001)
        assertEquals(6.6667, report.percent!!, .001)
    }

    @Test fun fixedCountsWeightPricesAndFilterOutMixedOrMissingRows() {
        val days = listOf(0, 29, 30, 59)
        val rows = days.flatMap { age -> listOf(
            row(age, if (age < 30) 13.0 else 10.0),
            row(age, if (age < 30) 27.0 else 30.0, "理发", "daily"),
            row(age, 22.0, "午饭"), row(age, 3.0, "超市"),
            row(age, if (age == 0) 30.0 else 12.0, "米线"),
            row(age, 18.0, "饺子", note = "拼单"),
            row(age, type = "income"), row(age, type = "transfer")
        ) } + listOf(row(60), row(-1), row(0, 9.0, "咖啡"), row(30, 9.0, "咖啡"),
            row(0, 9.0, "咖啡", hour = 10), row(30, 9.0, "咖啡", hour = 10))
        val report = priceReport(rows, today, 30)
        assertEquals(28, report.count)
        assertEquals(8, report.covered)
        assertEquals(2, report.lines.size)
        assertEquals(0.0, report.percent!!, .001)
        assertNull(priceReport(emptyList(), today, 30).percent)
    }

    @Test fun excludesUnrelatedEntriesInEditor() {
        val time = row(0).ts
        val rows = listOf(row(1, 19.0, "午饭拌面"), row(0, hour = 8, note = "加蛋"), row(3),
            row(0, category = "other", hour = 9), row(0, type = "income", hour = 9), row(0), row(-1))
        assertEquals(19.0, previousPrice(rows, "拌面", "dining", time)!!, .001)
        assertNull(previousPrice(rows, "午餐", "dining", time))
        assertNull(previousPrice(rows, "拌面", "dining", row(3).ts))
    }

    @Test fun comparesOnlyEqualCompletedWindowsIncludingMilestoneDay() {
        val rows = listOf(row(100), row(6), row(5, 10.0), row(4, 500.0, type = "income"),
            row(3, 20.0), row(2, type = "adjust"), row(1, 99.0), row(0), row(-1))
        val c = compareLife(rows, today.minusDays(3), today, 30)
        assertEquals(3L, c.days)
        assertEquals(25.0, c.previous.expense, .001)
        assertEquals(500.0, c.previous.income, .001)
        assertEquals(119.0, c.current.expense, .001)
        assertTrue(c.comparable)
        assertFalse(compareLife(rows, today, today, 30).comparable)
        assertFalse(compareLife(rows, today.minusDays(110), today, 30).comparable)
        val partial = compareLife(listOf(row(6), row(5)), today.minusDays(5), today, 30)
        assertEquals(1L, partial.days)
    }

    @Test fun sparseOrMissingWindowsDoNotProduceComparisons() {
        val rows = listOf(row(25), row(1, type = "income"), row(6))
        assertFalse(compareLife(rows, today.minusDays(5), today, 7).comparable)
        assertFalse(compareLife(emptyList(), today.minusDays(3), today, 30).comparable)
    }

    @Test fun observationsRequireDistinctDaysAndTraceBothGroups() {
        val rows = (1..8).map { row(it, name = "服装", category = "shopping", hour = if (it % 2 == 0) 23 else 6) }
        val food = (1..4).map { row(it) }
        val findings = lifeFindings(rows + food + row(-1) + row(90), PersonalBook(), today, 90)
        assertEquals(2, findings.size)
        assertEquals(food, findings.single { it.title == "回头客" }.rows)
        assertEquals(rows, findings.single { it.title == "深夜购物者" }.rows)
        assertTrue(lifeFindings(List(20) { row(1) }, PersonalBook(), today, 90).isEmpty())
    }

    @Test fun salaryWindowsDoNotDuplicateShoppingAndUnratedIsNotRegret() {
        val pay = listOf(5, 6, 34, 64).map { row(it, 900.0, "工资", "in_salary", "income") }
        val shopping = listOf(3, 4, 5, 6, 12, 34, 45, 48, 64, 77, 83).mapIndexed { i, age ->
            row(age, name = "衣服", category = "shopping", hour = if (i < 5) 22 else 8)
        }
        val book = PersonalBook(ratings = shopping.dropLast(1).mapIndexed { i, tx ->
            tx.id to if (i < 3) -1 else 0
        }.toMap())
        val facts = lifeFindings(pay + shopping + row(1, 800.0, "工资", "in_salary", "income"), book, today, 90)
        val payroll = facts.single { it.title == "发薪日附近" }
        assertEquals(pay + shopping, payroll.rows)
        assertTrue(payroll.fact.contains("10 天"))
        assertTrue(payroll.fact.contains("11 笔购物中的 6 笔"))
        assertEquals(shopping.dropLast(1), facts.single { it.title == "夜里的决定" }.rows)
    }
}
