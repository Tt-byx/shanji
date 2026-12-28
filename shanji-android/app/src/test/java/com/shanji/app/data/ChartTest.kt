package com.shanji.app.data

import com.shanji.app.ui.chartPeriod
import com.shanji.app.ui.compactExpense
import com.shanji.app.ui.monthComparisonPrompt
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class ChartTest {
    @Test fun adjacentTraceKeepsOneClickableAmount() {
        val link = "[¥43.29](shanji-trace:category=dining&month=2026-12)"
        assertEquals(link, TraceLinks.collapseTrace("¥43.29 $link"))
        assertEquals("¥43.28 $link", TraceLinks.collapseTrace("¥43.28 $link"))
        assertEquals("¥43.29\n$link", TraceLinks.collapseTrace("¥43.29\n$link"))
        assertEquals("¥43.29 ¥43.29", TraceLinks.collapseTrace("¥43.29 ¥43.29"))
    }

    @Test fun currencyWithUnitIsLinkedOnce() {
        val tx = newTx("expense", 12.0, "测试", "dining")
        val ym = YearMonth.from(toLocalDateTime(tx.ts))
        assertEquals("[¥12](shanji-trace:category=dining&month=$ym)元", TraceLinks.ensure("¥12元", listOf(tx), ym))
    }

    @Test fun monthDrillDown() {
        val ym = YearMonth.of(2026, 1)
        assertEquals("2025-09", chartPeriod(ym, false, 0)["month"])
        assertEquals("2026-01", chartPeriod(ym, false, null)["month"])
    }

    @Test fun weekDrillDown() {
        val ym = YearMonth.of(2026, 1)
        val day = ym.atDay(1)
        assertEquals("2025-12-29", chartPeriod(ym, true, 0, day)["day"])
        assertEquals("2026-01-04", chartPeriod(ym, true, 6, day)["day"])
        assertEquals("week", chartPeriod(ym, true, null, day)["period"])
    }

    @Test fun subYuanIsNotZero() {
        assertEquals("—", compactExpense(0.0))
        assertEquals("<1", compactExpense(.01))
    }

    @Test fun compactNumbers() {
        assertEquals("2500", compactExpense(2500.0))
        assertEquals("1.2万", compactExpense(12000.0))
        assertEquals("2.0亿", compactExpense(200000000.0))
    }

    @Test fun comparisonSpansYearBoundary() {
        val q = monthComparisonPrompt(YearMonth.of(2026, 1))
        assertTrue(q.contains("2026年1月"))
        assertTrue(q.contains("2025年12月"))
    }
}
