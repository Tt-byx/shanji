package com.shanji.app.data

import android.content.Context
import java.security.KeyStore
import java.util.UUID

/** Uses dedicated preferences and a unique Keystore alias. Never reads or replaces the user's login. */
internal fun checkSessions(context: Context) {
    // Inspect the prepared clip without reading or changing the user's actual clipboard.
    val clip = com.shanji.app.ui.credentialClip("sample")
    check(clip.description.extras?.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE) == true)
    check(clip.getItemAt(0).text.toString() == "sample")
    val id = "test-session-" + UUID.randomUUID()
    val prefs = context.getSharedPreferences(id, Context.MODE_PRIVATE)
    val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    fun fresh() = SessionVault(prefs, id)
    val token = UUID.randomUUID().toString()
    try {
        check(fresh().read() == null)
        check(prefs.edit().putString("username", "测试账户").putString("token", token)
            .putLong("lastSyncAt", 38).putLong("syncDeferredFrom", 8).commit())
        val migrated = checkNotNull(fresh().read())
        check(migrated.username == "测试账户" && migrated.token == token)
        check(!prefs.contains("token") && !prefs.contains("username"))
        val sealed = prefs.getString("session.v1", null)!!
        check(!sealed.contains(token) && !sealed.contains("测试账户"))
        check(keys.getKey(id, null).encoded == null)
        val vault = fresh()
        val original = checkNotNull(vault.read())
        check(original.token == token && original.username == "测试账户")
        vault.save(original.username, token)
        check(prefs.getString("session.v1", null) != sealed)
        check(prefs.getLong("lastSyncAt", -1) == 38L)
        vault.save("another", "replacement")
        check(!vault.clear(original) && vault.read()?.username == "another")
        check(!prefs.contains("lastSyncAt") && !prefs.contains("syncDeferredFrom"))
        check(vault.clear(vault.read()))
        check(prefs.all.isEmpty() && !keys.containsAlias(id))

        // A ciphertext restored without its key does not silently recreate the login.
        check(prefs.edit().putString("session.v1", sealed).commit())
        check(fresh().read() == null && prefs.all.isEmpty())
        fresh().save("new", token)
        val old = prefs.getString("session.v1", null)!!
        val edited = (if (old[0] == 'A') "B" else "A") + old.drop(1)
        check(prefs.edit().putString("session.v1", edited).putString("username", "unsafe")
            .putString("token", "unsafe").commit())
        check(fresh().read() == null && prefs.all.isEmpty())
        check(prefs.edit().putString("token", token).commit())
        check(fresh().read() == null && prefs.all.isEmpty())
    } finally {
        keys.deleteEntry(id)
        context.deleteSharedPreferences(id)
    }
}
