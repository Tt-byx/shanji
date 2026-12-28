package com.shanji.app.data

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class TodayTest {
    private val noon = LocalDateTime.of(2026, 12, 16, 12, 0)
    private val day = noon.toLocalDate()
    private fun tx(name: String, days: Long, amount: Double = 15.0, hour: Int = 12, note: String = "",
                   type: String = "expense", cat: String = "dining") =
        Tx("$name-$days-$hour", type, amount, name, cat, note,
            noon.minusDays(days).withHour(hour).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())

    @Test fun combinesNamedMealsAndIgnoresVaguePurchasesAndFuture() {
        val rows = listOf(tx("午饭大盘鸡拌面", 3, 16.0), tx("大盘鸡拌面", 4, 13.0),
            tx("晚饭大盘鸡拌面", 3, 40.0, 18), tx("食堂", 2, note = "午饭"),
            tx("美团外卖", 3, note = "午饭"), tx("午饭", 1), tx("饮料", 1),
            tx("牛肉面", -1), tx("鸡排饭", 0, hour = 13), tx("面包", 1, note = "#不分餐"),
            tx("饭卡", 2, type = "income"), tx("米饭", 2, cat = "daily"))
        val menu = buildMenu(rows, PersonalBook(), noon, 0.0)
        val item = menu.choices("午饭", MenuMode.REGULAR).single()
        assertEquals("大盘鸡拌面", item.name)
        assertEquals("大盘鸡拌面", item.presetName)
        assertEquals(2, item.days)
        assertEquals(14.5, item.median, .001)
        assertEquals(3L, item.gap)
        assertEquals(40.0, menu.choices("晚饭", MenuMode.REGULAR).single().median, .001)
        assertEquals("晚饭大盘鸡拌面", menu.choices("晚饭", MenuMode.REGULAR).single().presetName)
        assertTrue(menu.choices("早饭", MenuMode.REGULAR).isEmpty())
        assertNull(menu.left)
        assertEquals(item.name, widgetMeal(rows, PersonalBook(), noon))
    }

    @Test fun respectsRatingsRecencyAndDistinctModes() {
        val liked = tx("牛肉面", 4, 26.0)
        val no = tx("素面", 5, 3.0)
        val rows = listOf(liked, no, tx("馄饨", 1, 7.0), tx("馄饨", 2, 7.0),
            tx("饺子", 20, 9.0), tx("小笼包", 8, 20.0))
        val book = PersonalBook(ratings = mapOf(liked.id to 1, no.id to -1))
        val menu = buildMenu(rows, book, noon, 0.0)
        fun top(mode: MenuMode) = menu.choices("午饭", mode).first().name
        assertEquals("牛肉面", top(MenuMode.REGULAR))
        assertEquals("牛肉面", top(MenuMode.FAVORITE))
        assertEquals("饺子", top(MenuMode.RETURN))
        assertEquals("馄饨", top(MenuMode.LIGHT))
        assertEquals(1, menu.choices("午饭", MenuMode.PICK).size)
        assertEquals(top(MenuMode.PICK), buildMenu(rows.reversed(), book, noon, 0.0)
            .choices("午饭", MenuMode.PICK).single().name)
        assertFalse(menu.dishes.any { it.name == "素面" })
    }

    @Test fun tightDiningBudgetAffectsOrderAndCompletedMealHidesWidget() {
        val paid = tx("牛肉面", 4, 26.0)
        val rows = listOf(paid, tx("饺子", 5, 9.0))
        val book = PersonalBook(ratings = mapOf(paid.id to 1))
        assertEquals("牛肉面", widgetMeal(rows, book, noon))
        assertEquals("饺子", widgetMeal(rows, book, noon, 195.0))
        assertEquals(160.0, buildMenu(rows, book, noon, 195.0).left!!, .001)
        assertNull(widgetMeal(rows + tx("午饭", 0, hour = 11), book, noon))
        assertNull(widgetMeal(emptyList(), book, noon))
    }

    @Test fun timeMachineUsesRealPastDatesAndKeepsTransfersOutOfExpenses() {
        val salary = tx("工资", 365, 8000.0, type = "income", cat = "in_salary")
        val asset = tx("键盘", 367, cat = "shopping")
        val rows = listOf(salary, asset, tx("饺子", 14), tx("饺子", 20),
            tx("还款", 365, 800.0, 9, type = "transfer"), tx("未来", -1))
        val book = PersonalBook(possessions = setOf(asset.id), chapters = listOf(Chapter("a", "搬家", day.toString())))
        val memories = memoryDays(rows, book, buildMenu(rows, book, noon, 0.0), noon)
        assertEquals(day, memories.single { it.title == "搬家" }.date)
        assertEquals(day.minusYears(1), memories.single { it.title == "1 年前的今天" }.date)
        assertEquals("工资", memories.single { it.title == "第一笔收入" }.caption)
        assertEquals("键盘", memories.single { it.title == "陪伴最久的物品" }.caption)
        assertEquals(day.minusDays(14), memories.single { it.title == "饺子" }.date)
        val old = pastDay(rows, day.minusYears(1), noon)
        assertEquals(2, old.size)
        assertEquals(0.0, Ledger.summary(old).expense, .001)
        assertEquals(8000.0, Ledger.summary(old).income, .001)
        assertTrue(pastDay(rows, day.plusDays(1), noon).isEmpty())
    }

    @Test fun leapDayDoesNotInventAnAnniversaryOnFeb28() {
        val leap = LocalDateTime.of(2024, 2, 29, 12, 0)
        val rows = listOf(tx("饺子", 0).copy(ts = leap.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()))
        val next = leap.plusYears(1)
        val book = PersonalBook()
        val memories = memoryDays(rows, book, buildMenu(rows, book, next, 0.0), next)
        assertFalse(memories.any { it.title.contains("年前的今天") })
    }
}
