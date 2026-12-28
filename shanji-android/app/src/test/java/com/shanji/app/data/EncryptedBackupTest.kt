package com.shanji.app.data

import org.junit.Assert.*
import org.junit.Test
import javax.crypto.BadPaddingException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class EncryptedBackupTest {
    private val password = "雾天散步·门前那盏灯-51".toCharArray()
    private val tx = newTx("expense", 19.25, "加密专属商户", "dining")
    private val book = BackupManager.BackupV2(version = 4, txs = listOf(tx), personal = PersonalBook())
    private val bytes = Json { encodeDefaults = true }.encodeToString(book).encodeToByteArray()

    @Test fun protectedJsonRoundTripAndRandomness() {
        val first = EncryptedBackup.seal(bytes, password)
        val second = EncryptedBackup.seal(bytes, password)
        assertFalse(first.contentEquals(second))
        assertFalse(first.decodeToString().contains(tx.merchant))
        assertFalse(first.decodeToString().contains(password.concatToString()))
        val chosen = EncryptedBackup.read(first.inputStream()) as EncryptedBackup.Selection.Protected
        val data = EncryptedBackup.unlock(chosen.file, password)
        assertEquals(4, data.version)
        assertEquals(book.txs, data.txs)
        assertEquals(book.personal, data.personal)
    }

    @Test fun wrongPasswordOrModifiedFileCannotUnlock() {
        val file = EncryptedBackup.seal(bytes, password)
        assertThrows(BadPaddingException::class.java) {
            EncryptedBackup.unlock(file, "an incorrect password".toCharArray())
        }
        for (index in listOf(13, 36, 43, file.lastIndex)) {
            val copy = file.copyOf()
            copy[index] = (copy[index].toInt() xor 1).toByte()
            assertThrows(BadPaddingException::class.java) { EncryptedBackup.unlock(copy, password) }
        }
    }

    @Test fun boundedVersionAndParameters() {
        val file = EncryptedBackup.seal(bytes, password)
        assertThrows(EncryptedBackup.Unsupported::class.java) {
            EncryptedBackup.read(file.copyOf().apply { this[8] = 99 }.inputStream())
        }
        assertThrows(IllegalArgumentException::class.java) {
            EncryptedBackup.read(file.copyOf().apply { this[9] = 127 }.inputStream())
        }
        assertThrows(IllegalArgumentException::class.java) {
            EncryptedBackup.read(file.copyOf(20).inputStream())
        }
        assertThrows(BackupManager.SizeLimit::class.java) {
            EncryptedBackup.seal(ByteArray(BackupManager.MAX_BYTES + 1), password)
        }
    }

    @Test fun oldPlainBackupIsStillRecognized() {
        val old = Json.encodeToString(listOf(tx)).byteInputStream()
        val backup = EncryptedBackup.read(old) as EncryptedBackup.Selection.Plain
        assertEquals(1, backup.data.version)
        assertEquals(listOf(tx), backup.data.txs)
        val current = EncryptedBackup.read(bytes.inputStream()) as EncryptedBackup.Selection.Plain
        assertEquals(4, current.data.version)
        assertEquals(book.personal, current.data.personal)
    }

    @Test fun passwordValidationPreservesUnicodeAndSpaces() {
        assertFalse(EncryptedBackup.validPassword("abc".toCharArray()))
        assertFalse(EncryptedBackup.validPassword(" ".repeat(16).toCharArray()))
        assertFalse(EncryptedBackup.validPassword("a".repeat(129).toCharArray()))
        assertFalse(EncryptedBackup.validPassword("abcdefghij\uD800".toCharArray()))
        assertTrue(EncryptedBackup.validPassword("灯".repeat(10).toCharArray()))
        assertTrue(EncryptedBackup.validPassword("📔".repeat(128).toCharArray()))
        assertTrue(EncryptedBackup.validPassword(password))
    }
}
