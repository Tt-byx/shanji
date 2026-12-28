package com.shanji.app.data

import java.io.InputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * .sjbk v1 = magic | version | iterations (big-endian) | salt | nonce | ciphertext | tag.
 * The header is authenticated as additional data. v1 accepts only its fixed KDF parameters.
 * Decryption verifies the entire payload before any JSON is decoded or shown for confirmation.
 */
internal object EncryptedBackup {
    private val magic = "SHANJIBK".encodeToByteArray()
    private const val VERSION: Byte = 1
    private const val ROUNDS = 600_000
    private const val SALT_SIZE = 16
    private const val NONCE_SIZE = 12
    private const val TAG_SIZE = 16
    private val headerSize = magic.size + 1 + 4 + SALT_SIZE + NONCE_SIZE
    private val overhead = headerSize + TAG_SIZE
    private val random = SecureRandom()

    class Unsupported : java.io.IOException("请使用支持此备份版本的闪记")

    sealed interface Selection {
        class Protected(val file: ByteArray) : Selection
        class Plain(val data: BackupManager.BackupData) : Selection
    }

    fun read(input: InputStream): Selection {
        val bytes = BackupManager.readBounded(input, BackupManager.MAX_BYTES + overhead)
        if (bytes.size >= magic.size && magic.indices.all { bytes[it] == magic[it] }) {
            header(bytes)
            return Selection.Protected(bytes)
        }
        return Selection.Plain(parseAndClear(bytes))
    }

    fun validPassword(value: CharArray): Boolean =
        value.size <= 256 && Character.codePointCount(value, 0, value.size) in 10..128 &&
            value.any { !it.isWhitespace() } &&
            value.indices.all { i ->
                when {
                    value[i].isHighSurrogate() -> i < value.lastIndex && value[i + 1].isLowSurrogate()
                    value[i].isLowSurrogate() -> i > 0 && value[i - 1].isHighSurrogate()
                    else -> !value[i].isISOControl()
                }
            }

    private fun cipher(mode: Int, password: CharArray, salt: ByteArray, nonce: ByteArray): Cipher {
        require(validPassword(password))
        val spec = PBEKeySpec(password, salt, ROUNDS, 256)
        val raw = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(raw, "AES"), GCMParameterSpec(TAG_SIZE * 8, nonce))
            }
        } finally {
            raw.fill(0)
        }
    }

    fun seal(bytes: ByteArray, password: CharArray): ByteArray {
        if (bytes.size > BackupManager.MAX_BYTES) throw BackupManager.SizeLimit()
        require(bytes.isNotEmpty())
        val salt = ByteArray(SALT_SIZE).also(random::nextBytes)
        val nonce = ByteArray(NONCE_SIZE).also(random::nextBytes)
        val result = ByteArray(overhead + bytes.size)
        ByteBuffer.wrap(result).put(magic).put(VERSION).putInt(ROUNDS).put(salt).put(nonce)
        val encryptor = cipher(Cipher.ENCRYPT_MODE, password, salt, nonce)
        encryptor.updateAAD(result, 0, headerSize)
        check(encryptor.doFinal(bytes, 0, bytes.size, result, headerSize) == bytes.size + TAG_SIZE)
        return result
    }

    private fun header(file: ByteArray): ByteBuffer {
        if (file.size > BackupManager.MAX_BYTES + overhead) throw BackupManager.SizeLimit()
        require(file.size > overhead)
        val source = ByteBuffer.wrap(file)
        require(magic.all { it == source.get() })
        if (source.get() != VERSION) throw Unsupported()
        require(source.int == ROUNDS)
        return source
    }

    fun unlock(file: ByteArray, password: CharArray): BackupManager.BackupData {
        val source = header(file)
        val salt = ByteArray(SALT_SIZE).also { source.get(it) }
        val nonce = ByteArray(NONCE_SIZE).also { source.get(it) }
        val decryptor = cipher(Cipher.DECRYPT_MODE, password, salt, nonce)
        decryptor.updateAAD(file, 0, headerSize)
        return parseAndClear(decryptor.doFinal(file, headerSize, file.size - headerSize))
    }

    private fun parseAndClear(bytes: ByteArray): BackupManager.BackupData = try {
        if (bytes.size > BackupManager.MAX_BYTES) throw BackupManager.SizeLimit()
        BackupManager.parseJson(bytes.decodeToString(throwOnInvalidSequence = true))
    } finally {
        bytes.fill(0)
    }
}
