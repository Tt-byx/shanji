package com.shanji.app.data

import com.shanji.app.data.net.AiCardBtn
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class BudgetProposalTest {
    private fun parse(vararg fields: Pair<String, String>) = AiCardBtn(
        fn = "budget_set", params = fields.toMap().mapValues { JsonPrimitive(it.value) }
    ).budgetProposal()

    @Test fun categoryWithoutScopeOrAmount() {
        assertEquals(BudgetProposal("dining", null), parse("category" to "dining"))
    }

    @Test fun invalidCategoryNeverBecomesTotal() {
        assertNull(parse("category" to "unknown"))
        assertNull(parse("scope" to "category"))
        assertNull(parse("scope" to "total", "category" to "dining"))
        assertNull(parse("amount" to "500"))
    }

    @Test fun amountsAreEditableSuggestions() {
        assertEquals(BudgetProposal("", 500.0), parse("scope" to "total", "amount" to "500"))
        assertEquals(BudgetProposal("dining", null), parse("category" to "餐饮", "amount" to "NaN"))
    }
}
