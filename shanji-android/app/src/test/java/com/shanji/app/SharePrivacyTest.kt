package com.shanji.app

import com.shanji.app.capture.CaptureParse
import com.shanji.app.data.AiUsage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class SharePrivacyTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun imageSharesOnlyAcceptNamedContentProviders() {
        assertTrue(SharePrivacy.readableSource("content", "media"))
        assertFalse(SharePrivacy.readableSource("content", ""))
        assertFalse(SharePrivacy.readableSource("file", "media"))
        assertFalse(SharePrivacy.readableSource("https", "example.org"))
        assertFalse(SharePrivacy.readableSource("android.resource", "com.shanji.app"))
    }

    @Test fun byteLimitDoesNotTrustStreamMetadata() {
        val content = ByteArray(32768) { it.toByte() }
        assertArrayEquals(content, SharePrivacy.readBounded(content.inputStream(), 32768))
        assertNull(SharePrivacy.readBounded(content.inputStream(), 32767))
        assertNull(SharePrivacy.readBounded(ByteArray(0).inputStream()))
    }

    @Test fun decodeLimitsApplyToTallAndWideImages() {
        assertEquals(1, SharePrivacy.sample(1200, 2670))
        assertEquals(8, SharePrivacy.sample(1200, 16000))
        assertEquals(8, SharePrivacy.sample(9000, 700))
        assertNull(SharePrivacy.sample(0, 400))
        assertNull(SharePrivacy.sample(Int.MAX_VALUE, Int.MAX_VALUE))
        assertNull(SharePrivacy.sample(8000, 9000))
    }

    @Test fun cleanupIsLimitedToLegacyFilesInTheDedicatedFolder() {
        val dir = temporary.newFolder("shots")
        val legacy = File(dir, "shot_20260101_193000.jpg").apply { createNewFile() }
        File(dir, "user.jpg").createNewFile()
        File(dir, "shot_20260101_193000.jpg.bak").createNewFile()
        File(dir, "shot_20261101_193000.jpg").mkdir()
        val original = temporary.newFile("shot_20260201_193000.jpg")
        // Windows developer machines do not necessarily allow creating test symlinks.
        runCatching { Files.createSymbolicLink(File(dir, original.name).toPath(), original.toPath()) }
        assertEquals(listOf(legacy), SharePrivacy.legacyCopies(temporary.root))
        assertTrue(original.exists())
    }

    @Test fun verificationNoticesNeverBecomePaymentDrafts() {
        assertNull(CaptureParse.parse("付款验证码 123456，消费 19.00元"))
        assertNull(CaptureParse.parse("支付宝：支付 ¥20，OTP 123456"))
        assertNotNull(CaptureParse.parse("支付宝：支付 ¥20，收款方：试点咖啡"))
    }

    @Test fun aiUsageStoresOnlyFixedErrorCategories() {
        assertEquals("网络异常或超时", AiUsage.failureCategory("网络连接超时 session=secret"))
        assertEquals("需要重新登录", AiUsage.failureCategory("授权失效 / token=secret"))
        assertEquals("调用失败", AiUsage.failureCategory("订单付款 ¥199.99"))
    }
}
