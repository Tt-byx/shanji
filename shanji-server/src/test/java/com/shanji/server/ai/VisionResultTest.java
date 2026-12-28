package com.shanji.server.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanji.server.common.BizException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VisionResultTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test void productPriceIsNeverReturnedInReceiptFields() throws Exception {
        var result = AiService.parseVision(json.readTree("""
            {"kind":"product","productName":"无线耳机","productPrice":1299.01,"time":"2026-03-03 12:34"}
            """));
        assertTrue(result.product());
        assertEquals("无线耳机", result.productName());
        assertEquals(1299.01, result.productPrice(), 0.001);
        assertNull(result.amount());
        assertNull(result.time());
        assertNull(result.merchant());
        assertNull(result.category());
    }

    @Test void ambiguousOrConflictingProductPricesLeaveAnEditableBlank() throws Exception {
        for (String fields : new String[]{"\"productPrice\":\"99-129\"", "\"productPrice\":null",
                "\"productPrice\":-1", "\"productPrice\":1.231", "\"productPrice\":20,\"amount\":19"}) {
            var result = AiService.parseVision(json.readTree("{\"kind\":\"product\",\"productName\":\"耳机\"," + fields + "}"));
            assertTrue(result.product());
            assertNull(result.amount());
            assertNull(result.productPrice());
        }
    }

    @Test void paidReceiptRetainsExistingFields() throws Exception {
        var result = AiService.parseVision(json.readTree("""
            {"kind":"paid","merchant":"食堂","amount":12.50,"category":"dining","time":"2026-03-03 12:34"}
            """));
        assertFalse(result.product());
        assertEquals(12.50, result.amount(), 0.001);
        assertEquals("食堂", result.merchant());
        assertEquals("dining", result.category());
        assertEquals("2026-03-03 12:34", result.time());
        assertNull(result.productPrice());
    }

    @Test void unconfirmedPaymentsAreRejected() {
        for (String input : new String[]{"{\"amount\":12}", "{\"kind\":\"unknown\",\"amount\":122}",
                "{\"kind\":\"paid\",\"amount\":100,\"productPrice\":200}", "{\"kind\":\"paid\",\"amount\":0}"}) {
            assertThrows(BizException.class, () -> AiService.parseVision(json.readTree(input)));
        }
    }
}
