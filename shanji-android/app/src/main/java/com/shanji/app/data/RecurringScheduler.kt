package com.shanji.app.data

import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * 周期记账执行器：每次 App 启动时检查并补记。
 * A4/A23 修复：
 *  - 原来只算「当月 runDate」一个月，跨月漏记永不补 → 现在从上次生成日之后逐期推进，
 *    一次最多补 12 期（防长期没开 App 一次生成几百笔账单）；
 *  - 原来新建规则 lastRunDate="" 会立刻按当月日期回溯补一笔（11/25 建规则 day=5 → 凭空多出 11/5 的账单）
 *    → 新建时写入创建日作锚点，只生成「锚点之后」的期；
 *  - 原来完全不看 cycle/dueMonth（A23）→ yearly 规则按 dueMonth 每年一期。
 * 局限（个人项目取舍）：不依赖后台任务，不打开 App 不会生成。
 */
object RecurringScheduler {

    /** 单次运行最多补记的期数 */
    private const val MAX_CATCHUP = 12

    fun checkAndRun(store: TxStore, accounts: AccountStore, recurring: RecurringStore) {
        runBlocking {
            val rules = recurring.listEnabled()
            val today = LocalDate.now()
            for (r in rules) {
                if (!r.enabled) continue
                // 锚点：上次生成日；空 = 老数据/未跑过 → 以今天为锚，不回溯（新建规则的锚点在 add() 里写入创建日）
                val anchor = parse(r.lastRunDate) ?: today
                var cursor = anchor
                var generated = 0
                while (generated < MAX_CATCHUP) {
                    val runDate = nextRunAfter(r, cursor) ?: break
                    if (runDate.isAfter(today)) break   // 还没到点，等下次启动

                    val ts = runDate.atTime(12, 0)
                        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    val accountId = if (accounts.list.any { it.id == r.accountId }) r.accountId
                        else accounts.defaultId()
                    // v1.38：先确认账单真的写进库，再推进锚点。
                    // 原来两条写库都是 fire-and-forget：落在已结账月被拦下 / 进程在两次写入之间被杀，
                    // 锚点照常前进 → 这一期账单永久丢失且没有任何提示。
                    val ok = store.addAndWait(
                        newTx(
                            r.type, r.amount, r.merchant, r.category,
                            note = "周期自动记账", ts = ts, source = "recurring",
                            accountId = accountId
                        )
                    )
                    if (!ok) break
                    // 写库成功才推进锚点：中途被杀只丢当期，不会下次重复补
                    recurring.markRun(r.id, runDate.toString())
                    cursor = runDate
                    generated++
                }
            }
        }
    }

    /** 锚点之后的下一个生成日：monthly 按 dayOfMonth 夹取逐月推进；yearly 只在 dueMonth 每年一期 */
    private fun nextRunAfter(r: Recurring, after: LocalDate): LocalDate? {
        val day = r.dayOfMonth.coerceIn(1, 31)
        return when (r.cycle) {
            "yearly" -> {
                val month = (if (r.dueMonth in 1..12) r.dueMonth else 1)
                var year = after.year
                // 先看本年 dueMonth 那期是否已在 after 之后
                var cand = dayIn(year, month, day)
                if (!cand.isAfter(after)) {
                    year += 1
                    cand = dayIn(year, month, day)
                }
                cand
            }
            else -> {
                var ym = YearMonth.from(after)
                var cand = dayIn(ym.year, ym.monthValue, day)
                if (!cand.isAfter(after)) {
                    ym = ym.plusMonths(1)
                    cand = dayIn(ym.year, ym.monthValue, day)
                }
                cand
            }
        }
    }

    /** 某年某月的生成日（29~31 号按当月实际天数夹取，D1） */
    private fun dayIn(year: Int, month: Int, day: Int): LocalDate {
        val ym = YearMonth.of(year, month)
        return ym.atDay(day.coerceAtMost(ym.lengthOfMonth()))
    }

    private fun parse(s: String?): LocalDate? =
        if (s.isNullOrBlank()) null else runCatching { LocalDate.parse(s) }.getOrNull()
}
