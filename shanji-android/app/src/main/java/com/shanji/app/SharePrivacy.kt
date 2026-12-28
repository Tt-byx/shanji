package com.shanji.app

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption

/** Read a single immutable snapshot. A provider can report a wrong size or a different second stream. */
internal object SharePrivacy {
    private const val MAX_BYTES = 12 * 1024 * 1024
    private const val MAX_PIXELS = 64_000_000L
    private val screenshot = Regex("""shot_\d{8}_\d{6}\.jpg""")

    fun readableSource(scheme: String?, authority: String?) =
        scheme == "content" && !authority.isNullOrBlank()

    fun readBounded(input: InputStream, limit: Int = MAX_BYTES): ByteArray? {
        val bytes = ByteArrayOutputStream()
        val chunk = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(chunk)
            if (count < 0) break
            if (count == 0 || count > limit - bytes.size()) return null
            bytes.write(chunk, 0, count)
        }
        return if (bytes.size() > 0) bytes.toByteArray() else null
    }

    /** Decode at most twice the preview size along each axis, including scrolling screenshots. */
    fun sample(width: Int, height: Int): Int? {
        if (width !in 1..32768 || height !in 1..32768 || width.toLong() * height > MAX_PIXELS) return null
        var factor = 1
        while (width > 1440 * factor || height > 3600 * factor) factor *= 2
        return factor
    }

    /** Only v1.48 and earlier generated these JPEG copies. Never follow links or walk subfolders. */
    fun legacyCopies(filesDir: File): List<File> {
        val dir = File(filesDir, "shots")
        if (!Files.isDirectory(dir.toPath(), LinkOption.NOFOLLOW_LINKS)) return emptyList()
        return dir.listFiles().orEmpty().filter {
            screenshot.matches(it.name) && Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS)
        }
    }
}
