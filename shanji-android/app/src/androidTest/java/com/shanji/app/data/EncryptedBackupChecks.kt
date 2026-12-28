package com.shanji.app.data

import android.content.Context
import com.shanji.app.data.db.AppDatabase

/** Called by BookChecks with its in-memory database and temporary snapshot directory. */
internal suspend fun checkEncryptedBackup(context: Context, db: AppDatabase) {
    val password = ("模拟账本 " + java.util.UUID.randomUUID()).toCharArray()
    val before = db.txDao().listAll()
    val raw = BookRestore.export(context, db).second
    val expected = BackupManager.parseJson(raw.decodeToString())
    val file = EncryptedBackup.seal(raw, password)
    raw.fill(0)
    val opened = EncryptedBackup.read(file.inputStream()) as EncryptedBackup.Selection.Protected
    check(EncryptedBackup.unlock(opened.file, password) == expected)
    check(runCatching { EncryptedBackup.unlock(file, password.reversedArray()) }.isFailure)
    file[file.lastIndex] = (file.last().toInt() xor 1).toByte()
    check(runCatching { EncryptedBackup.unlock(file, password) }.isFailure)
    check(runCatching { BookRestore.restore(context, expected, false, db, "different") }.isFailure)
    check(runCatching { BookRestore.export(context, db, "different") }.isFailure)
    check(before == db.txDao().listAll())
    password.fill('\u0000')
}
