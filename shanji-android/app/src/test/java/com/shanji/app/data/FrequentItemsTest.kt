package com.shanji.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class FrequentItemsTest {
    private val noon = LocalDateTime.of(2026, 9, 16, 12, 10)

    private fun row(name: String, days: Long, hour: Int, cat: String = "dining", type: String = "expense") =
        Tx("$name-$days-$hour", type, 16.0, name, cat,
            ts = noon.minusDays(days).withHour(hour).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())

    @Test fun combinesLunchNamesAndChangesRankWithSelectedHour() {
        val rows = listOf(
            row("午饭大盘鸡拌面", 1, 11), row("大盘鸡拌面", 4, 12),
            row("豆浆", 2, 7), row("豆浆", 3, 8), row("豆浆", 4, 8)
        )
        assertEquals(listOf("大盘鸡拌面", "豆浆"), FrequentItems.rank(rows, "expense", noon).map { it.name })
        assertEquals("豆浆", FrequentItems.rank(rows, "expense", noon.withHour(8)).first().name)
    }

    @Test fun timeDistanceWrapsAroundMidnight() {
        val rows = (1L..3L).flatMap { listOf(row("烧烤", it, 23), row("午餐面条", it, 12)) }
        assertEquals("烧烤", FrequentItems.rank(rows, "expense", noon.withHour(0)).first().name)
    }

    @Test fun repeatedDaysAndRecentUseMatterMoreThanOneDayBursts() {
        val rows = listOf(row("面条", 1, 12), row("面条", 2, 12), row("食堂", 1, 12), row("食堂", 2, 12),
            row("食堂", 3, 12), row("饺子", 100, 12), row("饺子", 110, 12)) +
            List(15) { row("便利店", 1, 12) }
        assertEquals(listOf("食堂", "面条", "饺子"), FrequentItems.rank(rows, "expense", noon).map { it.name })
    }

    @Test fun noFutureRowsPlaceholdersOrCrossTypeLeakage() {
        val rows = (1L..2L).flatMap {
            listOf(row("餐饮", it, 12), row("  ", it, 12), row("¥12.00", it, 12), row("午饭", it, 12),
                row("转账", it, 12, "other", "transfer"), row("调账", it, 12, "other", "adjust"),
                row("助教", it, 12, "in_parttime", "income"), row("未来", -it, 12),
                row("很久以前", it + 180, 12))
        }
        assertTrue(FrequentItems.rank(rows, "expense", noon).isEmpty())
        assertTrue(FrequentItems.rank(rows, "transfer", noon).isEmpty())
        assertEquals(listOf(FrequentItem("助教", "in_parttime")), FrequentItems.rank(rows, "income", noon))
    }

    @Test fun respectsManualCategoryAndPrefixAndCapsUniqueSuggestions() {
        val ranked = listOf(FrequentItem("学校食堂", "dining"), FrequentItem("学校超市", "daily"),
            FrequentItem("学校超市", "shopping"), FrequentItem("淘宝", "shopping"), FrequentItem("咖啡", "dining"))
        assertEquals(listOf("学校食堂", "学校超市", "淘宝"), FrequentItems.suggest(ranked, "", null).map { it.name })
        assertEquals(listOf(FrequentItem("学校超市", "shopping")), FrequentItems.suggest(ranked, "学校", "shopping"))
        assertTrue(FrequentItems.suggest(ranked, "咖啡", null).isEmpty())
        assertTrue(FrequentItems.suggest(ranked, "学校", "health").isEmpty())
    }
}
