package com.shanji.app.data

import java.time.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class LedgerSafetyTest {
    private val cash = Account("a", "现金", "cash", 100.0, true)
    private val bank = Account("b", "银行卡", "bank", 0.0, false)
    private val tx = newTx("transfer", 18.75, "转账", "other", accountId = "a", toAccountId = "b", fee = 1.25)
    private val due = LocalDate.of(2028, 2, 29)
    private val rule = Recurring("r", "expense", 50.0, "月费", "daily", "a", 31, true, "2028-01-31")

    @Test fun transferOnlyCostsFee() {
        val rows = listOf(tx)
        assertEquals(80.0, Ledger.accountBalance(cash, rows), 0.0)
        assertEquals(18.75, Ledger.accountBalance(bank, rows), 0.0)
        assertEquals(0.0, Ledger.summary(rows).expense, 0.0)
    }

    @Test fun adjustmentChangesBalanceOnly() {
        val rows = listOf(tx.copy(type = "adjust", amount = -5.0, fee = 0.0))
        assertEquals(95.0, Ledger.accountBalance(cash, rows), 0.0)
        assertEquals(0.0, Ledger.summary(rows).balance, 0.0)
    }

    @Test fun rejectUnrelatedOrUnsupportedJson() {
        for (raw in listOf("{}", """{"version":3,"txs":[]}""", """{"notes":[]}"""))
            assertTrue(runCatching { BackupManager.parseJson(raw) }.isFailure)
    }

    @Test fun rejectDuplicateIds() {
        val raw = Json.encodeToString(listOf(tx, tx))
        assertTrue(runCatching { BackupManager.parseJson(raw) }.isFailure)
    }

    @Test fun oldBackupsRemainReadable() {
        val legacy = tx.copy(id = "tx_12345678")
        assertEquals(legacy, BackupManager.parseJson(Json.encodeToString(listOf(legacy))).txs.single())
    }

    @Test fun backupRoundTrip() {
        val data = BackupManager.BackupV2(txs = listOf(tx), accounts = listOf(cash, bank),
            budgets = listOf(Budget("total", "", 300.0)), fixeds = listOf(rule))
        val result = BackupManager.parseJson(Json.encodeToString(data))
        assertEquals(BackupManager.BackupData(data.txs, data.accounts, data.budgets, data.fixeds), result)
    }

    @Test fun idsFitServerAndRepeatByPeriod() {
        assertEquals(35, tx.id.length)
        assertEquals(35, occurrenceId("r", due).length)
        assertEquals(occurrenceId("r", due), occurrenceId(rule.id, due))
        assertNotEquals(occurrenceId("r", due), occurrenceId("r", due.plusMonths(1)))
        assertNotEquals(occurrenceId("r", due), occurrenceId("s", due))
    }

    @Test fun leapMonthReservesOnlyPendingExpenses() {
        val plan = dailyPlan(due, 150.0, 60.0, listOf(rule, rule.copy(enabled = false),
            rule.copy(lastRunDate = due.toString()), rule.copy(type = "income"),
            rule.copy(autoRecord = false), rule.copy(cycle = "yearly", dueMonth = 3)))
        assertEquals(DailyPlan(50.0, 40.0), plan)
    }

    @Test fun forecastMatchesHomeOnLastDay() {
        val forecast = SpendForecast.of(java.time.YearMonth.from(due), 60.0, 150.0, due, listOf(rule))
        assertEquals(1, forecast.daysLeft)
        assertEquals(40.0, forecast.dailyAllow, 0.0)
    }

    @Test fun dailyLimitRoundsDownAndNeverNegative() {
        assertEquals(3.33, dailyPlan(due.minusDays(2), 10.0, 0.0, emptyList()).perDay, 0.0)
        assertEquals(0.0, dailyPlan(due, 10.0, 15.0, emptyList()).perDay, 0.0)
    }
}
