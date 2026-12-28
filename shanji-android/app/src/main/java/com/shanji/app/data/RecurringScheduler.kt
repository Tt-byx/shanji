package com.shanji.app.data

import androidx.room.withTransaction
import com.shanji.app.data.db.*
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

    suspend fun checkAndRun(db: AppDatabase, today: LocalDate = LocalDate.now()): Int {
        var count = 0
        for (entity in db.recurringDao().listEnabled()) {
            var rule = entity.toDomain()
            var cursor = parse(rule.lastRunDate)
            if (cursor == null) {
                // 老规则只在初次加载时补锚点，不能每次启动都跳过当天。
                db.withTransaction {
                    if (db.recurringDao().get(rule.id) == entity) {
                        db.recurringDao().markRun(rule.id, today.toString(), SyncClock.now())
                    }
                }
                continue
            }
            var generated = 0
            while (generated < MAX_CATCHUP) {
                val date = nextRunAfter(rule, cursor ?: break) ?: break
                if (date > today) break
                val ts = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                if (!postOccurrence(db, rule, date, ts)) break
                rule = rule.copy(lastRunDate = date.toString())
                cursor = date
                generated++
                count++
            }
        }
        return count
    }

    private suspend fun postOccurrence(db: AppDatabase, rule: Recurring, date: LocalDate, ts: Long): Boolean {
        val dao = db.txDao()
        return db.withTransaction {
            val live = db.recurringDao().get(rule.id) ?: return@withTransaction false
            if (live.deleted != 0 || live.toDomain() != rule) return@withTransaction false
            val lock = db.monthLockDao().find(YearMonth.from(date).toString())
            if (lock != null && lock.unlockTrail.isBlank()) return@withTransaction false
            val accounts = db.accountDao().listAll()
            val account = accounts.find { it.id == rule.accountId } ?: accounts.find { it.isDefault == 1 }
                ?: return@withTransaction false
            val id = occurrenceId(rule.id, date)
            val now = SyncClock.now()
            // 已同步到本机的同一期（包括用户主动删除的记录）只推进日期，不覆盖。
            if (dao.get(id) == null) {
                val tx = newTx(rule.type, rule.amount, rule.merchant, rule.category,
                    note = "周期自动记账", ts = ts, source = "recurring", accountId = account.id)
                dao.insertNew(tx.copy(id = id).toEntity(now))
            }
            db.recurringDao().markRun(rule.id, date.toString(), now)
            true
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

internal fun occurrenceId(ruleId: String, date: LocalDate): String =
    "rc_" + java.util.UUID.nameUUIDFromBytes("$ruleId/$date".toByteArray()).toString().replace("-", "")
