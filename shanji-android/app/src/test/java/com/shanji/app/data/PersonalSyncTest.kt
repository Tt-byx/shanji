package com.shanji.app.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PersonalSyncTest {
    private val asset = Tx("a", "expense", 25.0, "耳机", "shopping", ts = 1L)
    private val book = PersonalBook(
        listOf(Watch("午餐")), mapOf(asset.id to 1), setOf(asset.id), mapOf(asset.id to "耳机"),
        listOf(Wish("笔", 40.0, "2026-10-10", 7))
    )

    @Test fun migrationHasStableIdentityAndNoOwnerLeakage() {
        val raw = Json.encodeToString(book)
        val a = PersonalStore.legacy("owner1", raw)
        val b = PersonalStore.legacy("owner2", raw)
        assertTrue(a.all { it.owner == "owner1" && it.dirty == 1 })
        assertEquals(a.map { it.itemKey }, b.map { it.itemKey })
        val wish = PersonalStore.decode(a).wishes.single()
        assertTrue(wish.id.isNotEmpty())
        assertEquals(book, PersonalStore.decode(a).copy(wishes = listOf(wish.copy(id = ""))))
    }

    @Test fun guestImportPreservesAccountEditsAndIsRepeatable() {
        val guest = book.copy(ratings = mapOf(asset.id to -1), watches = listOf(Watch("晚餐")))
        val merged = PersonalStore.combine(book, guest)
        assertEquals(1, merged.ratings[asset.id])
        assertEquals(2, merged.watches.size)
        assertEquals(merged, PersonalStore.combine(merged, guest))
    }

    @Test fun legacyFilesDoNotReplacePersonalContent() {
        assertNull(BackupManager.parseJson("[]").personal)
        assertNull(BackupManager.parseJson("""{"version":2,"txs":[]}""").personal)
        val empty = BackupManager.parseJson("""{"version":3,"txs":[],"personal":{}}""")
        assertEquals(PersonalBook(), empty.personal)
    }

    @Test fun invalidMetadataDoesNotPassImport() {
        fun fails(b: PersonalBook) = assertTrue(runCatching { b.validateForImport() }.isFailure)
        fails(book.copy(ratings = mapOf("id" to 7)))
        fails(book.copy(watches = listOf(Watch("午饭"), Watch("午饭"))))
        fails(book.copy(names = mapOf("unknown" to "耳机")))
        fails(book.copy(wishes = listOf(book.wishes.first().copy(days = -1))))
        val orphan = BackupManager.BackupV2(version = 3, personal = book)
        assertTrue(runCatching { BackupManager.parseJson(Json { encodeDefaults = true }.encodeToString(orphan)) }.isFailure)
    }
}
