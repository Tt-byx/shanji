package com.shanji.app.data

import com.shanji.app.ui.applyAmountKey
import com.shanji.app.ui.validAmountInput
import org.junit.Assert.*
import org.junit.Test

class QuickPadTest {
    @Test fun decimalInput() {
        assertEquals("0.", applyAmountKey("", "."))
        assertEquals("1.23", applyAmountKey("1.23", "4"))
        assertEquals("1.2", applyAmountKey("1.2", "."))
        assertFalse(validAmountInput("12.349"))
    }
    @Test fun correction() {
        assertEquals("", applyAmountKey("", "delete"))
        assertEquals("2.", applyAmountKey("2.6", "delete"))
        assertEquals("9", applyAmountKey("0", "9"))
        assertTrue(validAmountInput("1234.50"))
    }
}
