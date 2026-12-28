package com.shanji.app.data

internal data class LocalShortcut(val tool: String, val name: String = "", val price: Double = 0.0)

private val purchasePrompt = Regex("""(?:我?想买|购买分析|买前分析)[ ：:]*([^?？！，,。]{1,30}?)[ ，,]*[¥￥]?(\d{1,8}(?:\.\d{1,2})?)元?""")

/** Only explicit local commands. Complex questions stay in chat. */
internal fun localShortcut(input: String): LocalShortcut? {
    val q = input.trim().trimEnd('?', '？', '。')
    return when (q) {
        "今天吃什么", "今天吃啥", "吃什么", "今天吃点什么" -> LocalShortcut("今天吃什么")
        "生活实验室", "开始生活实验" -> LocalShortcut("生活实验室")
        "买前分析", "购买分析" -> LocalShortcut("购买分析")
        else -> purchasePrompt.matchEntire(q)?.let { result ->
            val name = result.groupValues[1].trim()
            val price = result.groupValues[2].toDoubleOrNull() ?: return null
            // Do not interpret an item model number as its price.
            val suffix = q.substringAfter(name)
            if (name.isBlank() || price <= 0 || !q.endsWith('元') && suffix.firstOrNull() !in listOf(' ', '，', ',', '￥', '¥')) return null
            LocalShortcut("购买分析", name, price)
        }
    }
}
