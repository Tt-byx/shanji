package com.shanji.app.data

import com.shanji.app.data.net.AiCardBtn
import kotlinx.serialization.json.JsonPrimitive

data class BudgetProposal(val key: String, val amount: Double?)

/** 分类缺失或无法识别时，不能默认为修改总预算。金额缺失时允许用户填入。 */
fun AiCardBtn.budgetProposal(): BudgetProposal? {
    if (fn != "budget_set") return null
    fun param(name: String) = (params[name] as? JsonPrimitive)?.content?.trim()
    val category = param("category").orEmpty()
    val key = when (param("scope")) {
        "total" -> if (category.isBlank()) "" else return null
        "category", null -> Categories.all.firstOrNull { it.key == category || it.label == category }?.key ?: return null
        else -> return null
    }
    val amount = param("amount")?.toDoubleOrNull()?.takeIf { it in 0.01..99999999.99 }
    return BudgetProposal(key, amount)
}
