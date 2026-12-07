package com.shanji.app.data

import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * v1.37 沙盘推演引擎（L1，纯 Kotlin / 零 AI / 零网络）。
 *
 * 为什么单独一层：方案 §2.2 的分层要求「数字由账本算、AI 只解释」。
 * 这里所有输入都来自本地账本，所有数字都在这个文件里诞生，UI 只负责渲染，
 * 提示词只允许引用这里的数，不允许模型再算一次。
 *
 * 口径复用（禁止重写）：
 * - 收支结余 → [Ledger.summary] / [Ledger.monthSummary]（transfer、adjust 不计）；
 * - 账户现金 → [Ledger.accountBalance]（含初始余额与对账差额）；
 * - 目标进度 → [GoalMath.progress]；
 * - 订阅年费 → [SubscriptionCheck.yearly]。
 */

/* ---------------- 场景输入 ---------------- */

/** 用户可调的全部输入。第 N 个月 = 从下个自然月起的第 N 个月。 */
data class Scenario(
    /** 推演跨度（月），1~120 */
    val months: Int,
    /** 每月收入变化（负数=降薪/裸辞）；从 [incomeChangeFromMonth] 起生效 */
    val incomeDelta: Double = 0.0,
    /** 收入变化从第几个月开始（1 起） */
    val incomeChangeFromMonth: Int = 1,
    /** 每月支出变化（负数=砍订阅）；从第 1 个月起生效 */
    val expenseDelta: Double = 0.0,
    /** 一次性支出：第 N 月 + 金额 + 标签 */
    val oneOffs: List<OneOff> = emptyList()
)

data class OneOff(val month: Int, val amount: Double, val label: String = "一次性支出")

/* ---------------- 推演结果 ---------------- */

/**
 * 基线统计。用中位数与分位数，不用均值：
 * 收入波动大时均值会被极端月带偏（方案 §2.6），且行业共识是「过度精确的预测是负资产」。
 */
data class BaselineStats(
    val monthsUsed: Int,
    val firstMonth: YearMonth?,
    val lastMonth: YearMonth?,
    val incomeMedian: Double,
    val expenseMedian: Double,
    val balanceMedian: Double,
    val balanceP25: Double,
    val balanceP75: Double,
    /** 当前现金 = 各账户余额之和（含初始余额） */
    val startingCash: Double,
    /** 记账月数 ≥ 6 才认为基线可信 */
    val dataSufficient: Boolean
)

data class MonthPoint(
    val index: Int,
    val ym: YearMonth,
    val label: String,
    val income: Double,
    val expense: Double,
    /** 当月结余 = 收入 − 支出 */
    val balance: Double,
    /** 期末现金 = 起始现金 + 逐月结余累加 */
    val cumulative: Double,
    /** 当月一次性支出（已含在 expense 里，展示用） */
    val oneOff: Double
)

data class GoalImpact(
    val goalId: String,
    val name: String,
    val target: Double,
    val saved: Double,
    /** 按基线节奏第几个月达成；null = 基线也达不成，0 = 已达成 */
    val baselineDoneMonth: Int?,
    /** 按推演节奏第几个月达成；null = 推演期内达不成，0 = 已达成 */
    val simulatedDoneMonth: Int?,
    /** 正 = 推迟，负 = 提前；null = 无法比较 */
    val shiftMonths: Int?,
    val unreachable: Boolean
)

data class SimulationResult(
    val scenario: Scenario,
    val baseline: BaselineStats,
    val months: List<MonthPoint>,
    /** 现金还能撑几个月（累计首次 < 0 的月）；null = 按这个节奏不会见底 */
    val runwayMonths: Int?,
    /** 当月结余首次转负的月；null = 不转负 */
    val firstNegativeMonth: Int?,
    /** 推演末月的稳态月结余（不含当月一次性支出） */
    val steadyMonthlyBalance: Double,
    val goalImpacts: List<GoalImpact>,
    val dataSufficient: Boolean
)

/* ---------------- 场景模板 ---------------- */

enum class SandboxTemplateKind { Quit, OneOff, IncomeChange, CutSubscriptions }

data class SandboxTemplate(
    val id: String,
    val name: String,
    val icon: String,
    val hint: String,
    val kind: SandboxTemplateKind
)

object SandboxTemplates {
    val all = listOf(
        SandboxTemplate(
            "sc_quit", "裸辞过渡", "🛫",
            "从第 N 个月起没有收入，看现金能撑多久", SandboxTemplateKind.Quit
        ),
        SandboxTemplate(
            "sc_oneoff", "一笔大额", "💸",
            "第 N 个月花一笔钱，看后面还转不转得动", SandboxTemplateKind.OneOff
        ),
        SandboxTemplate(
            "sc_income", "涨薪 / 降薪", "📈",
            "收入按比例变，看月结余与目标达成怎么变", SandboxTemplateKind.IncomeChange
        ),
        SandboxTemplate(
            "sc_sub", "砍掉订阅", "✂️",
            "取消选中的固定订阅，看每月能多出多少", SandboxTemplateKind.CutSubscriptions
        )
    )
}

/* ---------------- 引擎 ---------------- */

object SimulationEngine {

    /** 基线取最近几个「已结束」的自然月（当月还没过完，算进去会低估计支出） */
    private const val LOOKBACK = 6
    /** 少于 6 个记账月就明说数据不足，不硬给一个像承诺的数字 */
    private const val MIN_MONTHS = 6
    /** 目标达成的封顶月数：超过就当作「按这个节奏看不到头」，避免给出 400 个月这种假精确 */
    private const val GOAL_CAP = 360

    fun baseline(
        txs: List<Tx>,
        accounts: List<Account>,
        today: LocalDate = LocalDate.now()
    ): BaselineStats {
        val thisYm = YearMonth.from(today)
        // 最近 6 个已结束的自然月里，有记账的那些月；一个都没有（新用户只在本月记）就把本月算进来，
        // 否则沙盘对刚记账的人直接空白，比给「数据不足」的参考值更差。
        val completed = (1..LOOKBACK)
            .map { thisYm.minusMonths(it.toLong()) }
            .filter { ym -> hasData(txs, ym) }
            .sorted()
        val used = if (completed.isNotEmpty()) completed else listOf(thisYm).filter { hasData(txs, it) }

        val summaries = used.map { Ledger.monthSummary(txs, it) }
        val incomes = summaries.map { it.income }.sorted()
        val expenses = summaries.map { it.expense }.sorted()
        val balances = summaries.map { it.balance }.sorted()

        val cash = accounts.sumOf { Ledger.accountBalance(it, txs) }
        return BaselineStats(
            monthsUsed = used.size,
            firstMonth = used.firstOrNull(),
            lastMonth = used.lastOrNull(),
            incomeMedian = median(incomes),
            expenseMedian = median(expenses),
            balanceMedian = median(balances),
            balanceP25 = percentile(balances, 0.25),
            balanceP75 = percentile(balances, 0.75),
            startingCash = round2(cash),
            dataSufficient = used.size >= MIN_MONTHS
        )
    }

    /**
     * 跑一次推演。纯函数：同样输入必定同样输出，可单测。
     *
     * 第 1 个月 = 下个自然月；逐月：
     * 收入 = 基期中位收入 + 收入变化（从指定月起）
     * 支出 = 基期中位支出 + 支出变化 + 当月一次性支出
     * 现金 = 起始现金 + 逐月结余累加
     */
    fun run(
        txs: List<Tx>,
        accounts: List<Account>,
        goals: List<Goal>,
        scenario: Scenario,
        today: LocalDate = LocalDate.now()
    ): SimulationResult {
        val b = baseline(txs, accounts, today)
        val horizon = scenario.months.coerceIn(1, 120)
        val start = YearMonth.from(today).plusMonths(1)
        val from = scenario.incomeChangeFromMonth.coerceIn(1, horizon)

        var cash = b.startingCash
        var runway: Int? = null
        var firstNegative: Int? = null
        val points = ArrayList<MonthPoint>(horizon)

        for (i in 1..horizon) {
            val incomeDelta = if (i >= from) scenario.incomeDelta else 0.0
            val oneOff = round2(scenario.oneOffs.filter { it.month == i }.sumOf { it.amount })
            val income = round2(max(0.0, b.incomeMedian + incomeDelta))
            val expense = round2(max(0.0, b.expenseMedian + scenario.expenseDelta) + oneOff)
            val balance = round2(income - expense)
            cash = round2(cash + balance)
            if (firstNegative == null && balance < 0) firstNegative = i
            if (runway == null && cash < 0) runway = i
            val ym = start.plusMonths((i - 1).toLong())
            points += MonthPoint(
                index = i, ym = ym, label = "${ym.monthValue}月",
                income = income, expense = expense, balance = balance,
                cumulative = cash, oneOff = oneOff
            )
        }

        val last = points.lastOrNull()
        val steady = if (last != null) round2(last.income - (last.expense - last.oneOff)) else b.balanceMedian

        val impacts = goals.filter { !it.done }.map { g ->
            val p = GoalMath.progress(g, txs, today)
            val gap = p.gap
            val baseDone = monthsToReach(gap, b.balanceMedian)
            val simDone = firstMonthReached(gap, points)
            GoalImpact(
                goalId = g.id, name = g.name, target = g.target, saved = p.saved,
                baselineDoneMonth = baseDone,
                simulatedDoneMonth = simDone,
                shiftMonths = if (baseDone != null && simDone != null) simDone - baseDone else null,
                unreachable = simDone == null
            )
        }

        return SimulationResult(
            scenario = scenario,
            baseline = b,
            months = points,
            runwayMonths = runway,
            firstNegativeMonth = firstNegative,
            steadyMonthlyBalance = steady,
            goalImpacts = impacts,
            dataSufficient = b.dataSufficient
        )
    }

    private fun hasData(txs: List<Tx>, ym: YearMonth): Boolean {
        val zone = java.time.ZoneId.systemDefault()
        return txs.any {
            val d = java.time.Instant.ofEpochMilli(it.ts).atZone(zone).toLocalDate()
            YearMonth.from(d) == ym
        }
    }

    /** 按固定月结余，还差多少个月达成；null = 按这个节奏达不成 */
    private fun monthsToReach(gap: Double, monthlyBalance: Double): Int? {
        if (gap <= 0.0) return 0
        if (monthlyBalance <= 0.0) return null
        val m = ceil(gap / monthlyBalance).toInt()
        return if (m in 1..GOAL_CAP) m else null
    }

    /** 按逐月轨迹，累计结余（不含现有现金）首次够到缺口的月份 */
    private fun firstMonthReached(gap: Double, points: List<MonthPoint>): Int? {
        if (gap <= 0.0) return 0
        var acc = 0.0
        for (p in points) {
            acc = round2(acc + p.balance)
            if (acc >= gap) return p.index
        }
        return null
    }

    private fun median(sorted: List<Double>): Double = percentile(sorted, 0.5)

    /** 线性插值分位数；空列表返回 0（调用方用 monthsUsed 判断「没有数据」） */
    private fun percentile(sorted: List<Double>, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        if (sorted.size == 1) return round2(sorted[0])
        val pos = p * (sorted.size - 1)
        val lo = floor(pos).toInt().coerceIn(0, sorted.lastIndex)
        val hi = ceil(pos).toInt().coerceIn(0, sorted.lastIndex)
        val v = if (lo == hi) sorted[lo] else sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo)
        return round2(v)
    }
}