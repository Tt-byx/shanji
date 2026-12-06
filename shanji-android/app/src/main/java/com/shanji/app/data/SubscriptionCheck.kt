package com.shanji.app.data

/**
 * v1.26 订阅体检（调研 §三 机会 6 / v1.26 三个杀手级任务之一）。
 *
 * 纯本地规则，不调 AI：
 * - 年费：月付 × 12，年付取原值；
 * - 疑似不用：近 90 天没有同商户消费（说明可能已经不用了，但仍在扣费）；
 * - 涨价：最近一笔同类消费 > 固定支出金额 × 1.10（实际扣得比登记的贵）。
 *
 * 只给结论，不代劳取消 —— 平台规则也不允许自动退订（调研 §三 机会 6 红线）。
 */
data class SubInsight(
    val rule: Recurring,
    val yearly: Double,
    val suspectedUnused: Boolean,
    val priceHike: Boolean,
    /** 最近一次同商户消费时间戳；0 = 从未 */
    val lastSeen: Long
)

object SubscriptionCheck {

    /**
     * 「疑似不用」的判定窗口（v1.30 D6 修）。
     *
     * 原来的固定 90 天对年付订阅是**结构性误判**：年付一年才扣一次，lastSeen 最大 365 天，
     * 必然 >90 → 永远被判"白扣"。窗口必须跟着周期走：年付给 400 天（一年 + 缓冲）。
     */
    fun unusedWindowDays(r: Recurring): Long = if (r.cycle == "yearly") 400L else 90L

    private const val HIKE_RATIO = 1.10

    fun yearly(r: Recurring): Double =
        if (r.cycle == "yearly") round2(r.amount) else round2(r.amount * 12)

    fun totalYearly(list: List<Recurring>): Double =
        round2(list.filter { it.enabled }.sumOf { yearly(it) })

    fun insight(r: Recurring, txs: List<Tx>, now: Long = System.currentTimeMillis()): SubInsight {
        val similar = txs.filter {
            it.type == "expense" &&
                (it.merchant.contains(r.merchant) || r.merchant.contains(it.merchant))
        }
        val lastSeen = similar.maxOfOrNull { it.ts } ?: 0L
        val unused = lastSeen == 0L || (now - lastSeen) > unusedWindowDays(r) * 86_400_000L
        val latest = similar.maxByOrNull { it.ts }
        val hike = latest != null && latest.amount > r.amount * HIKE_RATIO
        return SubInsight(r, yearly(r), unused, hike, lastSeen)
    }

    fun all(list: List<Recurring>, txs: List<Tx>, now: Long = System.currentTimeMillis()): List<SubInsight> =
        list.filter { it.enabled }.map { insight(it, txs, now) }
}