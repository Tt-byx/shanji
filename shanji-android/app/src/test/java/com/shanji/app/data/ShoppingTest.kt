package com.shanji.app.data

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ShoppingTest {
    private val today = LocalDate.of(2026, 10, 12)
    private fun tx(id: String, merchant: String = "蓝牙耳机", price: Double = 90.0, age: Long = 0) =
        Tx(id, "expense", price, merchant, "shopping",
            ts = today.minusDays(age).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())

    @Test fun recalledItemsAreMatchedLocallyWithoutFutureOrUnrelatedResults() {
        val named = tx("a", "京东", age = 12)
        val note = tx("b", "淘宝", age = 21).copy(note = "耳机")
        val book = PersonalBook(names = mapOf("a" to "AirPods Pro"))
        val rows = listOf(note, tx("z", "耳机套"), named, tx("c", age = -1), tx("d").copy(type = "income"))
        assertEquals(listOf(named, note), Shopping.history("降噪耳机", rows, book, today))
        assertFalse(Shopping.similar("", ""))
        assertFalse(Shopping.similar("京东", "京东"))
        assertFalse(Shopping.similar("耳机", "耳机套"))
        assertTrue(Shopping.similar("耳机", "AirPods"))
    }

    @Test fun reasonTransfersOnlyAfterExpenseAndOnlyReasonSurvives() {
        val wish = Wish("耳机", 90.0, today.toString(), 1, id = "wish")
        val book = PersonalBook(wishes = listOf(wish), notes = mapOf("wish" to PurchaseNote("通勤", "先不买")))
        val purchase = tx("new", age = 30)
        assertEquals(book, Shopping.bought(book, wish, purchase.copy(type = "income")))
        val result = Shopping.bought(book, wish, purchase)
        assertTrue(result.wishes.isEmpty())
        assertEquals(setOf("new"), result.possessions)
        assertEquals(mapOf("new" to PurchaseNote("通勤")), result.notes)
        assertFalse(Shopping.due(purchase, result, today.minusDays(1)))
        assertTrue(Shopping.due(purchase, result, today))
        assertFalse(Shopping.due(purchase, result.copy(ratings = mapOf("new" to 1)), today))
        val reviewed = Shopping.annotate(result, purchase.id, PurchaseNote("通勤", "好用"))
        assertFalse(Shopping.due(purchase, reviewed, today))
        assertTrue(Shopping.annotate(reviewed, purchase.id, PurchaseNote()).notes.isEmpty())
    }

    @Test fun oldSevenDayQueueAndBudgetExcludeTransfers() {
        val t = tx("a", price = 100.0, age = 7)
        assertTrue(Shopping.due(t, PersonalBook(), today))
        assertFalse(Shopping.due(t, PersonalBook(), today.minusDays(1)))
        val rows = listOf(t, tx("b").copy(type = "transfer"), tx("c", age = 30))
        assertNull(Shopping.afterBudget(50.0, rows, 0.0, today))
        assertEquals(-30.0, Shopping.afterBudget(50.0, rows, 120.0, today)!!, 0.01)
    }

    @Test fun lunchSampleUsesDatesAndExcludesOldOrNonMeals() {
        fun lunch(key: String, age: Long) = tx(key, "午饭", 10.0, age).copy(category = "dining")
        val rows = listOf(lunch("a", 1), lunch("b", 1), lunch("c", 2), lunch("d", 90), lunch("e", -1),
            lunch("f", 2).copy(merchant = "晚饭"))
        assertNull(Shopping.lunchEquivalent(40.0, Shopping.lunches(rows, today)))
        val three = Shopping.lunches(rows + lunch("g", 89), today)
        assertEquals(3.0, Shopping.lunchEquivalent(40.0, three)!!, 0.001)
    }

    @Test fun alternativeSpendingDoesNotDoubleCountAndGoalsStartAtCreation() {
        val book = PersonalBook(ratings = mapOf("a" to -1))
        val a = tx("a", "奶茶会员", 50.0, 2)
        val b = tx("b", "奶茶", 9.99, 1)
        val rows = listOf(a, b, a, tx("c", age = 365), tx("d").copy(type = "income"), tx("e", age = -1))
        val rules = Shopping.Rule.entries.toSet()
        val result = Shopping.alternatives(rows, book, today, rules)
        assertEquals(2, result.size)
        assertEquals(55.0, result.sumOf { it.retained }, 0.001)
        assertEquals(5.0, Shopping.forGoal(Goal("g", "目标", 500.0, createdAt = b.ts), result), 0.001)
        assertEquals(9.99, Shopping.alternatives(rows, book, today, rules,
            mapOf("a" to false, "b" to true)).sumOf { it.retained }, 0.001)
    }
}
