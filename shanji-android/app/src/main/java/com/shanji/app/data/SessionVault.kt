package com.shanji.app.data

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.shanji.app.BuildConfig
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// No generated toString containing bearer credentials. Reference identity also distinguishes logins.
@Serializable
internal class UserSession(val username: String, val token: String) {
    init {
        require(username.isNotBlank() && token.isNotBlank())
    }
}

/** The dedicated auth preferences contain one sealed session and its sync cursors.
 * The OS generates a fresh IV for every write. The key never leaves Android Keystore. */
internal class SessionVault(
    private val prefs: SharedPreferences,
    private val alias: String = "shanji.login.v1"
) {
    private companion object {
        const val RECORD = "session.v1"
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }

    private val purpose = ("$RECORD|" + BuildConfig.SERVER_URL).encodeToByteArray()
    private var cache: Pair<String, UserSession>? = null

    private fun keyStore() = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun newKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(KeyGenParameterSpec.Builder(
            alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build())
        return generator.generateKey()
    }

    private fun seal(session: UserSession): String {
        val secret = keyStore().getKey(alias, null) as? SecretKey ?: newKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secret)
        cipher.updateAAD(purpose)
        val iv = cipher.iv
        check(iv.size == IV_SIZE)
        val sealed = cipher.doFinal(Json.encodeToString(session).encodeToByteArray())
        return Base64.encodeToString(iv + sealed, Base64.NO_WRAP)
    }

    private fun open(record: String): UserSession {
        val raw = Base64.decode(record, Base64.NO_WRAP)
        require(raw.size > IV_SIZE + 16)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keyStore().getKey(alias, null) as SecretKey,
            GCMParameterSpec(128, raw, 0, IV_SIZE))
        cipher.updateAAD(purpose)
        val bytes = cipher.doFinal(raw, IV_SIZE, raw.size - IV_SIZE)
        return Json.decodeFromString<UserSession>(bytes.decodeToString())
    }

    @Synchronized
    fun read(): UserSession? {
        val values = prefs.all
        val legacy = "token" in values || "username" in values
        return try {
            when {
                RECORD in values -> {
                    val encoded = values[RECORD] as String
                    val active = cache?.takeIf { it.first == encoded }?.second ?: open(encoded).also {
                        cache = encoded to it
                    }
                    if (legacy) check(prefs.edit().remove("username").remove("token").commit())
                    active
                }
                legacy -> UserSession(values["username"] as String, values["token"] as String).also {
                    persist(it, keepCursors = true)
                }
                else -> null
            }
        } catch (_: Exception) {
            // No plaintext fallback on tampering, key loss, or a broken migration.
            erase()
            null
        }
    }

    private fun persist(session: UserSession, keepCursors: Boolean) {
        val record = seal(session)
        val editor = prefs.edit()
        if (!keepCursors) editor.clear()
        check(editor.remove("username").remove("token").putString(RECORD, record).commit())
        cache = record to session
    }

    @Synchronized
    fun save(username: String, token: String) {
        try {
            persist(UserSession(username, token), keepCursors = read()?.username == username)
        } catch (_: Exception) {
            erase()
            error("无法安全保存登录信息，请检查设备锁屏和存储空间后重试")
        }
    }

    /** An old 401 response cannot sign out a newer login. */
    @Synchronized
    fun clear(expected: UserSession? = null): Boolean {
        if (expected != null && read() !== expected) return false
        erase()
        return true
    }

    private fun erase() {
        cache = null
        prefs.edit().clear().commit()
        runCatching { keyStore().deleteEntry(alias) }
    }
}
