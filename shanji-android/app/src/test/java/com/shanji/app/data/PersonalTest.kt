package com.shanji.app.data

import org.junit.Assert.*
import org.junit.Test
import java.time.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class PersonalTest {
    private val today = LocalDate.of(2026, 10, 2)
    private fun meal(h: Int, name: String = "大盘鸡拌面", note: String = "") =
        Tx("$name$h$note", "expense", 16.0, name, "dining", note,
            today.atTime(h, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())

    @Test fun lunchIsNotDinner() {
        val habits = MealHabits(listOf(meal(11, "午饭大盘鸡拌面"), meal(12, note = "午餐")))
        assertEquals("午饭", habits.label(meal(12)))
        assertEquals("晚饭", habits.label(meal(17)))
        assertNull(habits.label(meal(20)))
        assertTrue(habits.matches(meal(12), "中饭"))
        assertTrue(habits.matches(meal(12), "午餐大盘鸡"))
        assertFalse(habits.matches(meal(12), "午餐汉堡"))
    }
    @Test fun explicitOverridesAndSkips() {
        val h = MealHabits(emptyList())
        assertEquals("早饭", h.label(meal(12, note = "早餐")))
        assertNull(h.label(meal(12, note = MealHabits.SKIP)))
        assertNull(h.label(meal(12, "奶茶")))
        assertNull(h.label(meal(12).copy(type = "income")))
        assertNull(h.label(meal(12).copy(category = "shopping")))
    }
    @Test fun learnedTimesAndDishes() {
        val h = MealHabits(listOf(meal(14, "阿敏", "午餐"), meal(14, "午饭阿敏"), meal(14, "中饭炒粉")))
        assertEquals("午饭", h.label(meal(14, "阿敏")))
        assertEquals("午饭", h.label(meal(14, "炒面")))
        assertNull(h.label(meal(20, "阿敏")))
    }
    @Test fun watchExcludesIncomeAndOtherMonths() {
        val lunch = meal(12)
        val rows = listOf(lunch, meal(18), lunch.copy(type = "income"), lunch.copy(ts = 0))
        assertEquals(listOf(lunch), Watch.suggest("我这个月午餐花了多少钱").hits(rows, MealHabits(rows), YearMonth.from(today)))
        assertEquals(Watch("外卖"), Watch.suggest("我这个月点外卖花了多少钱"))
        assertEquals(Watch(category = "dining"), Watch.suggest("餐饮支出前三名"))
    }
    @Test fun amountWeightedAndRemoved() {
        val one = meal(12)
        val two = meal(18).copy(amount = 48.0)
        val b = PersonalBook(ratings = mapOf(one.id to -1, two.id to 1))
        assertEquals(25.0, b.regret(listOf(one, two, meal(11)))!!, 0.001)
        assertNull(b.regret(emptyList()))
        assertEquals(0.0, b.regret(listOf(two))!!, 0.001)
    }
    @Test fun calendarDaysAndPersistence() {
        val item = meal(12)
        val w = Wish("耳机", 99.0, today.toString(), 3)
        assertEquals(3L, w.remaining(today))
        assertEquals(0L, w.remaining(today.plusDays(3)))
        assertEquals(0L, w.remaining(today.plusDays(7)))
        assertEquals(1L, ownedDays(item, today))
        assertEquals(7L, ownedDays(item, today.plusDays(6)))
        val b = PersonalBook(listOf(Watch("耳机")), mapOf(item.id to -1), setOf(item.id), wishes = listOf(w))
        assertEquals(b, Json.decodeFromString<PersonalBook>(Json.encodeToString(b)))
    }
    @Test fun exactMealAnswerIsLocalAndScoped() {
        val rows = listOf(meal(12), meal(17))
        val month = YearMonth.from(today)
        val result = mealAnswer("我这个月午饭花了多少钱？", rows, month)!!
        assertTrue(result.contains("¥16.00"))
        assertTrue(result.contains("1 笔按"))
        assertNull(mealAnswer("午饭和晚饭哪个贵", rows, month))
        assertTrue(mealAnswer("上个月午餐支出", rows, month)!!.contains("¥0.00"))
    }
    @Test fun mealToolRoutesLocally() {
        assertTrue(AiTools.requestTools(meals = true).toString().contains("query_meal"))
        assertFalse(AiTools.requestTools(meals = true).toString().contains("query_tx"))
        assertFalse(AiTools.requestTools(setOf("query_tx"), true).toString().contains("query_meal"))
        assertEquals("queryTx", AiTools.parseAct("""{"toolCalls":[{"name":"query_meal","arguments":{"keyword":"午餐"}}]}""").single().fn)
    }
}
