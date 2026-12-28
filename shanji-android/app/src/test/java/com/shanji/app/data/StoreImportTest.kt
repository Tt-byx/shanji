package com.shanji.app.data

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class StoreImportTest {
    private val csv = "交易时间,金额(元),交易对方,收/支,fee\n"
    private val date = "2026-03-12 12:30"
    private fun input(amount: String = "18", fee: String = "0") = "$date,$amount,大盘鸡拌面,支出,$fee\n"

    @Test fun handlesChineseStatementPreambleAndEncoding() {
        val text = "交易记录明细\n共 1 笔\n" + csv + input()
        for (charset in listOf(Charsets.UTF_8, charset("GB18030"))) {
            val decoded = BackupManager.readDocument(text.byteInputStream(charset), csv = true)
            val result = BackupManager.parseCsv(decoded)
            assertEquals(1, result.total)
            assertEquals(0, result.failedCount)
            assertEquals("大盘鸡拌面", result.txs.single().merchant)
        }
    }

    @Test fun badRowsDoNotPoisonBackup() {
        val text = csv + input("0") + input("NaN") + input("0.001") +
            input(fee = "-1") + input(fee = "Infinity") + input(fee = "NaN") + input()
        val result = BackupManager.parseCsv(text)
        assertEquals(6, result.failedCount)
        assertEquals(18.0, result.txs.single().amount, 0.001)
        BackupManager.validate(BackupManager.BackupData(result.txs))
    }

    @Test fun preservesSignedAdjustments() {
        val tx = newTx("adjust", -12.0, "余额差额", "other")
        val result = BackupManager.parseCsv(BackupManager.toCsv(listOf(tx)))
        assertEquals(-12.0, result.txs.single().amount, 0.001)
    }

    @Test fun limitsUntrustedFilesWithoutLength() {
        val stream = object : java.io.InputStream() {
            override fun read() = 1
            override fun read(buffer: ByteArray, off: Int, len: Int) = len
        }
        assertThrows(BackupManager.SizeLimit::class.java) { BackupManager.readDocument(stream) }
        assertThrows(BackupManager.CsvFormatException::class.java) { BackupManager.parseCsv(csv + "\"unfinished") }
        assertThrows(BackupManager.CsvFormatException::class.java) { BackupManager.parseCsv(",".repeat(200)) }
    }

    @Test fun lunchDoesNotNeedCloud() {
        for (phrase in listOf("午餐 18 元", "大盘鸡拌面18元")) {
            val result = requireNotNull(LocalParser.parse(phrase))
            assertEquals("dining", result.category)
            assertEquals(18.0, result.amount, .001)
        }
        assertNull(LocalParser.parse("大盘鸡拌面"))
    }

    @Test fun rejectsLowOutlierInRegularPayments() {
        fun charges(first: Double) = listOf(first, 30.0, 30.0).mapIndexed { i, amount ->
            val ts = LocalDate.of(2026, i + 1, 24).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            newTx("expense", amount, "月卡", "transport", ts = ts)
        }
        assertTrue(SubscriptionDetector.detect(charges(12.0)).isEmpty())
        assertEquals(1, SubscriptionDetector.detect(charges(29.0)).size)
    }
}
