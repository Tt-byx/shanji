package com.shanji.app.data

import com.shanji.app.data.net.AiVisionData
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ShoppingVisionTest {
    @Test fun oldPaymentResponseIsStillSupported() {
        val data = Json.decodeFromString<AiVisionData>("""{"amount":19.9,"merchant":"午饭","category":"dining"}""")
        assertEquals(AiResult(19.9, "午饭", null, "dining"), data.toAiResult())
    }

    @Test fun quoteCannotPopulatePaymentFieldsEvenWhenResponseIsMixed() {
        val result = AiVisionData(99.0, "订单", "2026-01-01 10:00", "shopping", true, "耳机", 90.0).toAiResult()
        assertTrue(result.product)
        assertEquals("耳机", result.productName)
        assertEquals(90.0, result.productPrice!!, 0.01)
        assertNull(result.amount)
        assertNull(result.time)
        assertNull(result.merchant)
        assertNull(result.category)
        assertNull(AiVisionData(product = true, productPrice = -5.0).toAiResult().productPrice)
    }
}
