package com.shanji.app.data

import android.content.Context
import com.shanji.app.data.db.AmountAgg
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.db.toDomain
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

/* 业务层：统计聚合（纯函数），对应 Web 版 ledger.js */

data class Summary(val expense: Double, val income: Double, val balance: Double)

data class DailyGroup(
    val date: LocalDate, val label: String, val items: List<Tx>, val dayExpense: Double
)

data class TrendPoint(val label: String, val expense: Double, val isCurrent: Boolean)

data class CatShare(val cat: Cat, val amount: Double, val pct: Int)

fun toLocalDateTime(ts: Long): LocalDateTime =
    Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).toLocalDateTime()

object Ledger {

    fun summary(txs: List<Tx>): Summary {
        var e = 0.0; var i = 0.0
        for (t in txs) when (t.type) {
            "expense" -> e += t.amount
            "income" -> i += t.amount
            // transfer 不计入收支（账户间划转）
            // adjust（账户对账差额）也不计入：它只修账户余额。算进支出，
            // 一次对账补差就会被当成"这个月多花了 X"，分类占比和预算累计全被顶乱。
        }
        e = round2(e); i = round2(i)
        return Summary(e, i, round2(i - e))
    }

    /**
     * 账户余额 = 初始余额 + 收入进账 - 支出付款 ± 转账 - 转账手续费 ± 对账差额。
     *
     * adjust（账户对账差额）语义：正数 = 实际余额比账面多，负数 = 少。它只改余额，
     * 绝不进收支统计/预算——账实不符（比如忘了记某笔现金支出）时用一笔 adjust 补差，
     * 历史账单不被篡改，余额也能对上。
     * fee（A9）：转账/提现/购汇的手续费挂在主账单上，从付款账户额外扣掉；
     * 不单独记一笔「其他」账单，否则统计里会凭空多出一笔消费。
     */
    fun accountBalance(account: Account, txs: List<Tx>): Double {
        var b = account.initialBalance
        for (t in txs) when {
            t.type == "expense" && t.accountId == account.id -> b -= t.amount
            t.type == "income" && t.accountId == account.id -> b += t.amount
            t.type == "transfer" && t.accountId == account.id -> b -= (t.amount + t.fee)
            t.type == "transfer" && t.toAccountId == account.id -> b += t.amount
            t.type == "adjust" && t.accountId == account.id -> b += t.amount
        }
        return round2(b)
    }

    /**
     * 账单集合的稳定数据指纹（A11）：给 UI 当 remember 的缓存 key。
     *
     * 坑：日历热力图原来用 `txs.size` 当 key——编辑一笔账单（数量不变、金额/分类变了）key 不变，
     * 热力图就不重算，颜色停在旧值上。size 只能反映"条数"，反映不了"内容"，不能当缓存 key。
     *
     * 算法：条数 + 各笔 (ts, 金额分位, category) 的稳定哈希做异或。
     * - 金额取分位（Math.round(amount * 100)）而非直接哈希 Double：8.0 与 8.001 在业务上是同一笔，
     *   浮点尾差不该引起一次重算；
     * - 异或对顺序不敏感：Room 回流顺序变化（新增同 ts 行导致排序微调）不该让 UI 白重算，
     *   我们只关心"内容变没变"；
     * - 条数单独混进去：新增/删除一笔必须改变指纹（哪怕恰好撞上异或为 0 的极端情况）。
     */
    fun dataFingerprint(txs: List<Tx>): Long {
        var h = txs.size.toLong() * 31
        for (t in txs) {
            var e = t.ts
            e = e * 31 + Math.round(t.amount * 100)
            e = e * 31 + t.category.hashCode()
            // v1.38：type/账户/商户也要混进来。原来改「支出↔收入」、改挂账户、改商户
            // 指纹都不变，统计页与热力图 remember(指纹) 不失效，停在旧值上。
            e = e * 31 + t.type.hashCode()
            e = e * 31 + t.accountId.hashCode()
            e = e * 31 + t.merchant.hashCode()
            h = h xor e
        }
        return h
    }

    /** 某账户本月收支（不含转账；adjust 对账差额也排除——它不是流水，只改余额） */
    fun accountMonthFlow(account: Account, txs: List<Tx>, ym: YearMonth): Pair<Double, Double> {
        val list = monthTx(txs, ym).filter {
            it.type != "transfer" && it.type != "adjust" && it.accountId == account.id
        }
        val income = list.filter { it.type == "income" }.sumOf { it.amount }
        val expense = list.filter { it.type == "expense" }.sumOf { it.amount }
        return round2(expense) to round2(income)
    }

    fun monthTx(txs: List<Tx>, ym: YearMonth): List<Tx> =
        txs.filter { toLocalDateTime(it.ts).let { d -> d.year == ym.year && d.monthValue == ym.monthValue } }

    fun monthSummary(txs: List<Tx>, ym: YearMonth): Summary = summary(monthTx(txs, ym))

    fun monthOverMonth(txs: List<Tx>, ym: YearMonth): Triple<Double, Double, Double> {
        val cur = monthSummary(txs, ym).expense
        val prev = monthSummary(txs, ym.minusMonths(1)).expense
        return Triple(cur, prev, round2(cur - prev))
    }

    fun dailyGroups(txs: List<Tx>, ym: YearMonth): List<DailyGroup> {
        val today = LocalDate.now()
        val yesterday = today.minusDays(1)
        return monthTx(txs, ym)
            .groupBy { toLocalDateTime(it.ts).toLocalDate() }
            .toSortedMap(compareByDescending { it })
            .map { (date, items) ->
                DailyGroup(
                    date = date,
                    label = when (date) {
                        today -> "今天"
                        yesterday -> "昨天"
                        else -> "${date.monthValue}月${date.dayOfMonth}日"
                    },
                    items = items.sortedByDescending { it.ts },
                    dayExpense = round2(items.filter { it.type == "expense" }.sumOf { it.amount })
                )
            }
    }

    fun monthlyTrend(txs: List<Tx>, ym: YearMonth, n: Int = 5): List<TrendPoint> =
        (n - 1 downTo 0).map { i ->
            val m = ym.minusMonths(i.toLong())
            val cur = i == 0
            TrendPoint(
                label = if (m.year == ym.year) "${m.monthValue}月" else "${m.year}年${m.monthValue}月",
                expense = monthSummary(txs, m).expense,
                isCurrent = cur
            )
        }

    fun categoryBreakdown(txs: List<Tx>): List<CatShare> {
        val expenses = txs.filter { it.type == "expense" }
        val sum = expenses.sumOf { it.amount }
        if (sum <= 0) return emptyList()
        return expenses.groupBy { it.category }
            .map { (key, items) ->
                val amount = round2(items.sumOf { it.amount })
                CatShare(Categories.of(key), amount, Math.round(amount / sum * 100).toInt())
            }
            .sortedByDescending { it.amount }
    }

    fun weekRange(base: LocalDate = LocalDate.now()): Pair<LocalDateTime, LocalDateTime> {
        val monday = base.minusDays(((base.dayOfWeek.value + 6) % 7).toLong())
        return Pair(monday.atStartOfDay(), monday.plusDays(7).atStartOfDay())
    }

    fun weekSummary(txs: List<Tx>): Summary {
        val (s, e) = weekRange()
        return summary(txs.filter { val t = toLocalDateTime(it.ts); t >= s && t < e })
    }

    fun weekOverWeek(txs: List<Tx>): Triple<Double, Double, Double> {
        val (s, e) = weekRange()
        val cur = summary(txs.filter { val t = toLocalDateTime(it.ts); t >= s && t < e }).expense
        val (ps, pe) = weekRange(LocalDate.now().minusDays(7))
        val prev = summary(txs.filter { val t = toLocalDateTime(it.ts); t >= ps && t < pe }).expense
        return Triple(cur, prev, round2(cur - prev))
    }

    /**
     * 上周（周一~周日） vs 前一周——周报专用。
     * 周一早上推送时「本周」才过了几小时，拿它比完整一周会得出误导结论（实测 9 小时 vs 7 天）。
     */
    fun lastWeekOverWeek(txs: List<Tx>): Triple<Double, Double, Double> {
        val (s, e) = weekRange(LocalDate.now().minusDays(7))   // 上周一 ~ 本周一
        val cur = summary(txs.filter { val t = toLocalDateTime(it.ts); t >= s && t < e }).expense
        val (ps, pe) = weekRange(LocalDate.now().minusDays(14)) // 前一周
        val prev = summary(txs.filter { val t = toLocalDateTime(it.ts); t >= ps && t < pe }).expense
        return Triple(cur, prev, round2(cur - prev))
    }

    /** 某时间段内的支出分类占比（周报用：上周哪类花得最多） */
    fun categoryBetween(txs: List<Tx>, s: LocalDateTime, e: LocalDateTime): List<CatShare> =
        categoryBreakdown(txs.filter { val t = toLocalDateTime(it.ts); t >= s && t < e })

    fun weekDaily(txs: List<Tx>): List<TrendPoint> {
        val monday = LocalDate.now().minusDays(((LocalDate.now().dayOfWeek.value + 6) % 7).toLong())
        val names = listOf("一", "二", "三", "四", "五", "六", "日")
        return (0 until 7).map { i ->
            val d = monday.plusDays(i.toLong())
            val s = d.atStartOfDay(); val e = d.plusDays(1).atStartOfDay()
            TrendPoint(
                label = names[i],
                expense = round2(txs.filter { it.type == "expense" }
                    .filter { val t = toLocalDateTime(it.ts); t >= s && t < e }
                    .sumOf { it.amount }),
                isCurrent = d == LocalDate.now()
            )
        }
    }

    /** 消费洞察（规则引擎），最多 3 条 */
    fun insights(txs: List<Tx>, ym: YearMonth): List<String> {
        val out = mutableListOf<String>()
        val month = monthTx(txs, ym).filter { it.type == "expense" }
        if (month.isEmpty()) return out
        val total = month.sumOf { it.amount }
        if (total <= 0) return out
        val fmt = { n: Double -> String.format(java.util.Locale.US, "%,.2f", n) }

        categoryBreakdown(month).firstOrNull()?.let { top ->
            out.add("本月「${top.cat.label}」花了 ¥${fmt(top.amount)}，占总支出 ${Math.round(top.amount / total * 100)}%")
        }
        val coffee = month.filter { Regex("咖啡|瑞幸|星巴克|奶茶|蜜雪").containsMatchIn(it.merchant + it.note) }
        if (coffee.size >= 2) {
            out.add("本月咖啡奶茶喝了 ${coffee.size} 次、共 ¥${fmt(coffee.sumOf { it.amount })}，试试隔天自己做？")
        }
        val waimai = month.filter { Regex("外卖").containsMatchIn(it.merchant + it.note) }
        if (waimai.size >= 3) {
            out.add("外卖共 ${waimai.size} 单、占比 ${Math.round(waimai.sumOf { it.amount } / total * 100)}%，本周挑两天自己带饭吧")
        }
        val (cur, prev, diff) = monthOverMonth(txs, ym)
        if (prev > 0 && Math.abs(diff) >= 50) {
            out.add(if (diff < 0) "比上月少花 ¥${fmt(-diff)}，继续保持" else "比上月多花 ¥${fmt(diff)}，看看钱花哪去了")
        }
        return out.take(3)
    }

    /** 某月的毫秒区间：月初 0 点 ~ 下月月初 0 点（左闭右开），给 SQL 聚合当边界（A14）。
     *  用系统时区的本地月初，与 [toLocalDateTime] / [monthTx] 的"本地月"判定保持同一口径。 */
    fun monthRange(ym: YearMonth): Pair<Long, Long> =
        ym.atDay(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() to
            ym.plusMonths(1).atDay(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /* ---------------- A14：SQL 聚合入口 ----------------
     * 现状：每次写库都整表重读 + 全量映射，账单多了以后统计页每次刷新都是 O(n)。
     * 这里把过滤/求和下推给 SQLite，只回一个小结果。
     * 为什么挂在 Ledger 而不是让 UI 直接摸 Dao：UI 继续只依赖业务层，DAO 只属于数据层；
     * 为什么是 suspend：查询要下 DB，不能在组合函数里同步跑（会卡主线程）。 */

    /** 某时间段某类型的笔数与总额。type 只该传 expense / income：adjust 是对账差额，不进收支统计 */
    suspend fun sumByType(context: Context, type: String, fromTs: Long, toTs: Long): AmountAgg =
        AppDatabase.getInstance(context).txDao().sumByType(type, fromTs, toTs)

    /** 用 SQL 算某月收支（A14）：口径与 [monthSummary] 一致（transfer/adjust 都不计），但不搬整表 */
    suspend fun monthSummaryDb(context: Context, ym: YearMonth): Summary {
        val (from, to) = monthRange(ym)
        val e = sumByType(context, "expense", from, to).total
        val i = sumByType(context, "income", from, to).total
        return Summary(round2(e), round2(i), round2(i - e))
    }
}

/** 展示用金额：显式 Locale.US —— 德语区默认输出 "1.234,56"，回填输入框会被解析成 1.2345 */
fun fmtAmount(n: Double): String = String.format(java.util.Locale.US, "%,.2f", n)

/**
 * 数字**输入框**专用格式化：不带千分位。
 *
 * NumberField 的约定是"受控值是原始字符串"；把 fmtAmount 的结果（`8,000.00`）塞进输入框后，
 * 提交端 `toDoubleOrNull()` 直接失败——保存按钮变灰且不说明原因（AI 一句话/截图/复制上一笔
 * 回填 1000 以上金额就踩这个坑，编辑预算还会被静默写成 0）。回填一律用这个。
 */
fun fmtInput(n: Double): String = String.format(java.util.Locale.US, "%.2f", n)

/**
 * 解析输入框里的金额：容忍千分位逗号与首尾空白。
 *
 * 兜住三件事：老版本回填留下的逗号、用户从别处粘贴的"¥1,234.56"、输入法带出的全角空格。
 * 解析失败返回 null（调用方各自决定是报错还是保留原值）。
 */
fun parseInputMoney(s: String): Double? = s.replace(",", "").trim().toDoubleOrNull()
