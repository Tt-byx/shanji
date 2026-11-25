package com.shanji.app.data

import java.time.temporal.ChronoUnit

/**
 * 重复/可疑账单检测（v1.21 调研文档①，首推）。
 *
 * 为什么按内容比、不按指纹：
 * CSV 导入用 `fp_` 指纹去重，但那个指纹只覆盖 **CSV 内部**——同一次导入不会重复。
 * 跨来源是零防线：手工先记了一笔，后来又把同一笔从账单/CSV 导入进来（或反过来），
 * 两笔各自的来源指纹完全不同，指纹去重根本看不见。所以这里只能按「商户 + 金额 + 时间」比对内容。
 *
 * 为什么必须建议式、绝不自动合并：
 * 这只是一组启发式判据，"同商户同金额同一天"完全可能是用户真的买了两次（两杯咖啡、两趟地铁）。
 * 自动合并会吃掉真实账目且不可逆；只提示、由用户逐条确认，误报的代价是"多点一下"，
 * 误删的代价是"账丢了"。所以：宁可少报，不可多报，更不可自动合并。
 */
data class DuplicateGroup(
    val ids: List<String>,
    val txs: List<Tx>,
    /** 给用户看的中文短语，如「同商户同金额同一天」「同商户同金额隔 1 天」 */
    val reason: String
)

object DuplicateDetector {

    private const val DAY_MS = 86_400_000L

    /** 商户归一化：trim + 小写 + 去全部空白。
     *  与 CategoryLearner 的 norm 同一思路（"星巴克 " / "星 巴克" / "STarbucks " 视为同一商户），
     *  但那边是 private 且属于规则库文件，这里独立实现一份，不为一行归一化去改规则库。 */
    private fun normalizeMerchant(s: String): String =
        s.trim().lowercase().replace(Regex("\\s+"), "")

    /** 金额转分：直接比 Double 会因浮点尾差把 8.0 与 8.001 判成不同 */
    private fun cents(amount: Double): Long = Math.round(amount * 100)

    /**
     * 找可疑重复组。
     *
     * 判据（全部满足才算同一组）：
     * 1. 只比 expense：收入/转账/对账各有各的语义（工资每月同额、对账差额本就可能重复），
     *    拿来比只会刷屏；
     * 2. 金额完全相同（按分位比较，避免 8.0 vs 8.001 的浮点尾差）；
     * 3. 商户归一化后相同且非空（没填商户的"同金额同天"误报太多，宁可不判）；
     * 4. 时间差 ≤ windowDays 天；
     * 5. 每组至少 2 笔。
     *
     * 性能：先用 (归一化商户, 金额分位) 建 Map 分桶，桶内才比时间。
     * 只有「同商户 + 同金额」的极少数行会进入比较，正常数据每桶 0~2 笔，整体接近 O(n)；
     * 全表两两比是 O(n²)，上万笔账单会把统计线程卡死。
     * 桶内先按 ts 升序，再用「锚点滑动」线性扫：以组内第一笔为锚，超出窗口就另起一组。
     * 故意不用传递闭包（A-B 差 1 天、B-C 差 1 天 ⇒ A 和 C 差 2 天也拉进一组）：
     * 连续三天在同一家店花同样的钱（每天真的买一杯咖啡）不该被滚成一个三天的大组，
     * 用锚点能压住这种正常消费的误报。
     *
     * @return 每个组内 txs/ids 按时间升序；组列表按各组首笔时间升序，方便 UI 顺日历展示
     */
    fun findDuplicates(txs: List<Tx>, windowDays: Long = 1): List<DuplicateGroup> {
        // windowDays 传 0/负数会让判据退化成"必须同一毫秒"，那比不比都一样：兜到 1 天
        val windowMs = windowDays.coerceAtLeast(1L) * DAY_MS

        // 1) 分桶：key = (归一化商户, 金额分位)。这一步把 O(n²) 的候选对压到"同商户同金额"的少数桶
        val buckets = HashMap<Pair<String, Long>, MutableList<Tx>>()
        for (t in txs) {
            if (t.type != "expense") continue       // 只比支出
            if (t.amount <= 0) continue             // 0/负数支出本身是脏数据，报成"重复"只会干扰
            val m = normalizeMerchant(t.merchant)
            if (m.isEmpty()) continue               // 没商户就无从判断"同商户"，跳过
            buckets.getOrPut(m to cents(t.amount)) { ArrayList() }.add(t)
        }

        // 2) 桶内按时间排序，锚点滑动：只有相邻且落在窗口内的才算一组
        val groups = mutableListOf<DuplicateGroup>()
        for (list in buckets.values) {
            if (list.size < 2) continue             // 单笔桶不可能重复
            val sorted = list.sortedBy { it.ts }
            var start = 0
            for (i in 1..sorted.size) {
                // i == sorted.size 时把最后一组刷出去；注意 || 短路，不会越界取 sorted[i]
                val overWindow = i == sorted.size || sorted[i].ts - sorted[start].ts > windowMs
                if (!overWindow) continue
                if (i - start >= 2) {               // 至少 2 笔才是"可疑重复"
                    val members = sorted.subList(start, i).toList()
                    groups.add(
                        DuplicateGroup(
                            ids = members.map { it.id },
                            txs = members,
                            reason = reasonOf(members.first().ts, members.last().ts)
                        )
                    )
                }
                start = i
            }
        }

        // 3) 组按首笔时间升序返回
        return groups.sortedBy { it.txs.first().ts }
    }

    /**
     * 组内首尾两笔的间隔文案（给用户看的中文短语）。
     * 按日历日算而不是按毫秒四舍五入：用户感知的是"今天/昨天"，
     * 上午一笔、下午一笔应该算"同一天"，不该被 12 小时的折算说成"隔 1 天"。
     */
    private fun reasonOf(firstTs: Long, lastTs: Long): String {
        val days = ChronoUnit.DAYS.between(
            toLocalDateTime(firstTs).toLocalDate(),
            toLocalDateTime(lastTs).toLocalDate()
        )
        return when {
            days <= 0L -> "同商户同金额同一天"
            days == 1L -> "同商户同金额隔 1 天"
            else -> "同商户同金额隔 $days 天"
        }
    }
}
