package com.shanji.app.data

import java.time.YearMonth

/**
 * 客户端补链（v1.22 T-2 可核验）。
 *
 * 背景：`shanji-trace:` 原来只靠模型"自觉"输出——它不提，用户就没有任何可点的出处。
 * 本工具在渲染前扫一遍 AI 文案里的金额，按 **(分类, 月份)** 反查本机账本：
 * 只有当这个金额在当月**唯一**对应一个分类时才挂链接，宁可不挂，也不挂错。
 *
 * 安全性（这是"可核验"的底线）：
 * - 只读本机账本，不发网络；
 * - 金额必须能在账本里找到精确到分的同值（分类合计或单笔），否则原文不动；
 * - 一个金额对应多个分类（例如两类的合计都恰好是 100）时不挂，避免"看起来能点、点开却是错的"；
 * - 已经是 markdown 链接里的金额不重复处理；
 * - 最多补 [MAX_LINKS] 条，防止整段数字全变蓝。
 */
object TraceLinks {

    private const val MAX_LINKS = 8

    // 有些回答会把金额和同额的明细链接相邻输出。只合并同一行、文字完全相同的链接。
    private val repeatedTrace = Regex("""([¥￥][0-9][0-9,]*(?:\.[0-9]{1,2})?)[ \t]+(?=\[\1\]\(shanji-trace:[^)\r\n]+\))""")
    internal fun collapseTrace(text: String): String = repeatedTrace.replace(text, "")
    private val YEN = Regex("""[¥￥]\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""")
    private val YUAN = Regex("""([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s*元""")

    private data class Hit(val start: Int, val end: Int, val label: String, val cents: Long)

    /**
     * @param text AI 原文（可能已含 shanji-trace 链接）
     * @param txs  本机全部账单
     * @param ym   这篇文案对应的月份（洞察/月报都是"本月"）
     */
    fun ensure(text: String, txs: List<Tx>, ym: YearMonth): String {
        if (text.isBlank() || text.length > 20_000) return text
        return linkAmounts(collapseTrace(text), txs, ym)
    }

    private fun linkAmounts(text: String, txs: List<Tx>, ym: YearMonth): String {
        val monthTxs = Ledger.monthTx(txs, ym)
        if (monthTxs.isEmpty()) return text

        // 金额（分）→ 可能的分类集合。分类合计 + 单笔都算，但必须唯一。
        val byAmount = HashMap<Long, MutableSet<String>>()
        fun add(amount: Double, cat: String) {
            if (amount <= 0 || cat.isBlank()) return
            val cents = Math.round(amount * 100)
            byAmount.getOrPut(cents) { mutableSetOf() }.add(cat)
        }
        Ledger.categoryBreakdown(monthTxs).forEach { add(it.amount, it.cat.key) }
        monthTxs.forEach { if (it.type == "expense") add(it.amount, it.category) }

        val hits = mutableListOf<Hit>()
        fun scan(re: Regex, withYen: Boolean) {
            re.findAll(text).forEach { m ->
                val value = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return@forEach
                if (value <= 0 || value > 1_000_000) return@forEach
                val cats = byAmount[Math.round(value * 100)] ?: return@forEach
                if (cats.size != 1) return@forEach
                val start = m.range.first
                // 已经在 [文字](链接) 里的不重复挂：左边最近的 '[' 比最近的 ']' 更近 = 在链接文字内
                if (text.lastIndexOf('[', start) > text.lastIndexOf(']', start)) return@forEach
                hits += Hit(start, m.range.last + 1, m.value.trim(), Math.round(value * 100))
            }
        }
        scan(YEN, withYen = true)
        scan(YUAN, withYen = false)
        if (hits.isEmpty()) return text

        // “¥12元”会被两个模式命中，重叠替换会破坏链接。
        val unique = mutableListOf<Hit>()
        for (hit in hits.sortedBy { it.start }) {
            if (hit.start < (unique.lastOrNull()?.end ?: 0)) continue
            unique += hit
            if (unique.size == MAX_LINKS) break
        }

        val sb = StringBuilder(text)
        for (h in unique.asReversed()) {
            val cats = byAmount[h.cents] ?: continue
            val cat = cats.firstOrNull() ?: continue
            val link = "[${h.label}](shanji-trace:category=$cat&month=$ym)"
            sb.replace(h.start, h.end, link)
        }
        return sb.toString()
    }
}
