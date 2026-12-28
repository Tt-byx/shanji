package com.shanji.app.data

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Test
import org.junit.Assert.*

class TrialTest {
    private val monday = LocalDate.parse("2026-12-07")
    private val trial = Trial("id", "午饭", monday.toString(), 14, 15.0, true, related = "饮料")
    private fun tx(offset: Long, name: String, price: Int) = Tx("$offset$name", "expense", price.toDouble(),
        name, "dining", ts = monday.plusDays(offset).atTime(12, 10).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())

    @Test fun alignedDaysAndRelatedSpending() {
        val txs = listOf(tx(-14,"午饭",20), tx(-13,"午饭",18), tx(0,"午饭",12), tx(1,"午饭饮料",18),
            tx(1,"饮料",6), tx(2,"午饭",88), tx(-1,"午饭",300))
        val r = trial.report(txs, monday.plusDays(1))!!
        assertEquals(1, r.hits)
        assertEquals(2, r.current.main.size)
        assertEquals(30.0, r.current.spent, 0.0)
        assertEquals(6.0, r.current.extras, 0.0)
        assertEquals(-8.0, r.averageDifference!!, 0.001)
        assertEquals(-2.0, r.netChange!!, 0.001)
    }

    @Test fun excludeWeekendsAndEarlyStop() {
        val r = trial.copy(until = monday.plusDays(6).toString()).report(
            listOf(tx(5,"午饭",25), tx(7,"午饭",18), tx(0,"午饭",12)), monday.plusWeeks(3))!!
        assertEquals(7, r.days)
        assertEquals(12.0, r.current.spent, 0.0)
        assertNull(r.netChange)
        assertNull(r.averageDifference)
        assertNull(trial.report(emptyList(), monday.minusDays(1)))
    }

    @Test fun validateTrialAndPay() {
        fun invalid(b: PersonalBook) = assertTrue(runCatching { b.validateForImport() }.isFailure)
        invalid(PersonalBook(trials = listOf(trial.copy(days = 1))))
        invalid(PersonalBook(trials = listOf(trial.copy(until = "2027-01-01"))))
        invalid(PersonalBook(notes = mapOf("t" to PurchaseNote("a".repeat(121)))))
        invalid(PersonalBook(pay = WorkPay(5300.0, 5300.0, 10.0, 3.0)))
        invalid(PersonalBook(pay = WorkPay(5300.0, 0.0, 500.0, 300.0)))
        val p = WorkPay(8000.0, 1154.0, 180.0, 30.0)
        assertEquals(32.6, p.hourly, 0.001)
        assertEquals("10 小时 6 分", p.duration(329.0))
    }

    @Test fun localOnlyForSpecificRequests() {
        assertEquals("今天吃什么", localShortcut("今天吃啥？")!!.tool)
        assertEquals(LocalShortcut("购买分析", "耳机", 299.0), localShortcut("我想买耳机299元"))
        assertNull(localShortcut("想买 iPhone17"))
        assertNull(localShortcut("买个手机 6000 元会影响我的生活吗？"))
        assertNull(localShortcut("帮我记一笔午饭 15"))
    }
}
