package com.shanji.app.ui

import com.shanji.app.data.Ledgers

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AppStore
import com.shanji.app.data.GoalImpact
import com.shanji.app.data.Ledger
import com.shanji.app.data.MonthPoint
import com.shanji.app.data.OneOff
import com.shanji.app.data.SandboxTemplate
import com.shanji.app.data.SandboxTemplateKind
import com.shanji.app.data.SandboxTemplates
import com.shanji.app.data.Scenario
import com.shanji.app.data.SimulationEngine
import com.shanji.app.data.SimulationResult
import com.shanji.app.data.SubscriptionCheck
import com.shanji.app.data.fmtAmount
import com.shanji.app.data.round2
import com.shanji.app.ui.common.IosBackTitle
import com.shanji.app.ui.common.IosDivider
import com.shanji.app.ui.common.IosGroup
import com.shanji.app.ui.common.IosNumberRow
import com.shanji.app.ui.common.IosRow
import com.shanji.app.ui.common.IosSectionHeader
import com.shanji.app.ui.common.IosSliderRow
import com.shanji.app.ui.common.IosSwitchRow
import com.shanji.app.ui.theme.Amber
import com.shanji.app.ui.theme.Green
import com.shanji.app.ui.theme.Primary
import com.shanji.app.ui.theme.Red
import java.time.LocalDate
import kotlin.math.abs

/**
 * v1.37 沙盘页（L3 交互层）。
 *
 * 数字全部来自 [SimulationEngine]（纯 Kotlin、复用账本口径），参数改动是本地实时重算，
 * 不发任何网络请求；「让 AI 解读」才把已经算好的结构化数字递给 AI，模型只解释不算数。
 *
 * 交互顺序照方案 §4.2：选场景 → 调参数 → 看轨迹 → 问 AI。
 */
@Composable
fun SandboxScreen(
    onBack: () -> Unit,
    onAskAi: (prompt: String) -> Unit = {}
) {
    val txs = AppStore.store.txs
    val accounts = AppStore.accounts.list
    val goals = AppStore.goals.list
    val recurrings = AppStore.recurring.list
    val version = AppStore.version.value

    var templateId by remember { mutableStateOf(SandboxTemplates.all.first().id) }
    var horizon by remember { mutableStateOf(12f) }
    var quitStart by remember { mutableStateOf(3f) }
    var oneOffAmount by remember { mutableStateOf("10000") }
    var oneOffMonth by remember { mutableStateOf(3f) }
    var incomePct by remember { mutableStateOf(-15f) }

    val subCandidates = remember(version) {
        recurrings.filter { it.enabled && it.type == "expense" }
            .map { it to SubscriptionCheck.insight(it, txs) }
    }
    // 默认勾掉「疑似不用」的订阅：那批才是真正该砍的，用户不用自己挑
    var cutIds by remember(version) {
        mutableStateOf(subCandidates.filter { it.second.suspectedUnused }.map { it.first.id }.toSet())
    }

    val fp = Ledger.dataFingerprint(txs)
    val accKey = accounts.joinToString("|") { "${it.id}:${it.initialBalance}" }
    val goalKey = goals.joinToString("|") { "${it.id}:${it.target}:${it.deadline}:${it.createdAt}:${it.done}" }
    val today = remember(fp, accKey) { LocalDate.now() }
    val baseline = remember(fp, accKey, today) {
        SimulationEngine.baseline(txs, accounts, today)
    }

    val template = SandboxTemplates.all.first { it.id == templateId }
    val selectedSubs = subCandidates.filter { it.first.id in cutIds }
    val monthlySaving = round2(selectedSubs.sumOf { SubscriptionCheck.yearly(it.first) } / 12.0)

    val scenario = remember(
        template, baseline, horizon, quitStart, oneOffAmount, oneOffMonth, incomePct, monthlySaving
    ) {
        val months = horizon.toInt().coerceIn(1, 120)
        when (template.kind) {
            SandboxTemplateKind.Quit -> Scenario(
                months = months,
                incomeDelta = -baseline.incomeMedian,
                incomeChangeFromMonth = quitStart.toInt()
            )
            SandboxTemplateKind.OneOff -> Scenario(
                months = months,
                oneOffs = listOf(
                    OneOff(
                        month = oneOffMonth.toInt(),
                        amount = oneOffAmount.toDoubleOrNull() ?: 0.0,
                        label = "一笔大额"
                    )
                )
            )
            SandboxTemplateKind.IncomeChange -> Scenario(
                months = months,
                incomeDelta = round2(baseline.incomeMedian * incomePct / 100.0)
            )
            SandboxTemplateKind.CutSubscriptions -> Scenario(
                months = months,
                expenseDelta = -monthlySaving
            )
        }
    }
    val result = remember(scenario, fp, accKey, goalKey, today) {
        SimulationEngine.run(txs, accounts, goals, scenario, today)
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
    ) {
        Box(Modifier.padding(horizontal = 8.dp)) {
            IosBackTitle("沙盘", onBack)
        }
        Text(
            "如果……会怎样",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 24.dp, bottom = 6.dp)
        )

        IosSectionHeader("场景")
        IosGroup {
            SandboxTemplates.all.forEachIndexed { i, t ->
                if (i > 0) IosDivider()
                IosRow(
                    title = t.name,
                    subtitle = t.hint,
                    leading = { TemplateIcon(t.icon) },
                    trailing = {
                        if (t.id == templateId) {
                            Text("✓", fontSize = 17.sp, color = Primary)
                        }
                    },
                    onClick = { templateId = t.id }
                )
            }
        }

        if (baseline.monthsUsed == 0) {
            IosSectionHeader("参数")
            IosGroup {
                IosRow(
                    "先记几笔账再来推演",
                    titleColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(96.dp))
            return@Column
        }

        IosSectionHeader("参数")
        IosGroup {
            when (template.kind) {
                SandboxTemplateKind.Quit -> IosSliderRow(
                    label = "从第几个月起没有收入",
                    valueLabel = "第 ${quitStart.toInt().coerceIn(1, horizon.toInt())} 月",
                    value = quitStart,
                    range = 1f..horizon,
                    steps = (horizon.toInt() - 2).coerceAtLeast(0)
                ) { quitStart = it }

                SandboxTemplateKind.OneOff -> {
                    IosNumberRow(
                        label = "金额",
                        value = oneOffAmount,
                        onChange = { oneOffAmount = it.take(9) },
                        suffix = "元"
                    )
                    IosDivider()
                    IosSliderRow(
                        label = "第几个月花",
                        valueLabel = "第 ${oneOffMonth.toInt().coerceIn(1, horizon.toInt())} 月",
                        value = oneOffMonth,
                        range = 1f..horizon,
                        steps = (horizon.toInt() - 2).coerceAtLeast(0)
                    ) { oneOffMonth = it }
                }

                SandboxTemplateKind.IncomeChange -> {
                    IosSliderRow(
                        label = "收入变化",
                        valueLabel = (if (incomePct > 0) "+" else "") + "${incomePct.toInt()}%",
                        value = incomePct,
                        range = -30f..30f,
                        steps = 11
                    ) { incomePct = it }
                    IosDivider()
                    IosRow(
                        "变化后月收入",
                        value = "¥" + fmtAmount((baseline.incomeMedian * (1 + incomePct / 100.0)).coerceAtLeast(0.0))
                    )
                }

                SandboxTemplateKind.CutSubscriptions -> {
                    if (subCandidates.isEmpty()) {
                        IosRow(
                            "没有可取消的固定支出",
                            titleColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        subCandidates.forEachIndexed { i, (r, _) ->
                            if (i > 0) IosDivider()
                            IosSwitchRow(
                                label = "${r.merchant} · ¥${fmtAmount(r.amount)}" +
                                    (if (r.cycle == "yearly") "/年" else "/月"),
                                checked = r.id in cutIds
                            ) { on ->
                                cutIds = if (on) cutIds + r.id else cutIds - r.id
                            }
                        }
                        IosDivider()
                        IosRow(
                            "每月少花",
                            value = "¥" + fmtAmount(monthlySaving),
                            valueColor = if (monthlySaving > 0) Green
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        IosSectionHeader("推演周期")
        IosGroup {
            IosSliderRow(
                label = "月数",
                valueLabel = "${horizon.toInt()} 个月",
                value = horizon,
                range = 6f..36f,
                steps = 29
            ) { horizon = it }
        }

        if (!result.dataSufficient) {
            IosGroup {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "账本只有 ${result.baseline.monthsUsed} 个月，满 6 个月更准",
                        fontSize = 13.sp, color = Amber
                    )
                }
            }
        }

        ResultSummaryCard(result)
        BalanceChartCard(result)
        MonthRows(result)

        if (result.goalImpacts.isNotEmpty()) {
            IosSectionHeader("目标影响")
            IosGroup {
                result.goalImpacts.forEachIndexed { i, g ->
                    if (i > 0) IosDivider()
                    GoalImpactRow(g)
                }
            }
        }

        if (!Ledgers.offline) {
            IosSectionHeader("解读")
            IosGroup {
                IosRow("让 AI 解读", chevron = true) {
                    onAskAi(buildSandboxPrompt(template, result))
                }
            }
        }

        Spacer(Modifier.height(96.dp))
    }
}

@Composable
private fun TemplateIcon(icon: String) {
    Box(
        Modifier.size(34.dp)
            .background(
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                RoundedCornerShape(9.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(icon, fontSize = 18.sp)
    }
}

/** 三个关键数字：跑道 / 结余转负 / 调整后月结余。数字大、说明小，AI 文字是辅助。 */
@Composable
private fun ResultSummaryCard(r: SimulationResult) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
            .padding(16.dp)
    ) {
        Row(Modifier.fillMaxWidth()) {
            val runwayMonths = r.runwayMonths
            Metric(
                "现金缺口",
                runwayLabel(r),
                when {
                    runwayMonths == null -> Green
                    runwayMonths <= 6 -> Red
                    else -> Amber
                }
            )
            Metric(
                "结余转负",
                r.firstNegativeMonth?.let { "第 $it 月" } ?: "不转负",
                if (r.firstNegativeMonth != null) Red else Green
            )
            Metric(
                "月结余",
                signedMoney(r.steadyMonthlyBalance),
                if (r.steadyMonthlyBalance >= 0) Green else Red
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "现金 ¥${fmtAmount(r.baseline.startingCash)} · 月结余区间 " +
                "¥${fmtAmount(r.baseline.balanceP25)} ~ ¥${fmtAmount(r.baseline.balanceP75)}",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Metric(
    label: String,
    value: String,
    color: Color
) {
    Column(Modifier.weight(1f)) {
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(2.dp))
        Text(
            value, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
            color = color, maxLines = 1
        )
    }
}

/** 余额轨迹：累计现金曲线 + 零线；零线以下用红点标出来。 */
@Composable
private fun BalanceChartCard(r: SimulationResult) {
    val points = r.months
    if (points.isEmpty()) return
    val last = points.last()
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "余额轨迹", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            Text(
                "期末 ${signedMoney(last.cumulative)}",
                fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                color = if (last.cumulative >= 0) Green else Red
            )
        }
        Spacer(Modifier.height(10.dp))
        BalanceChart(points)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            Text(
                points.first().label, fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            Text(
                "逐月累计", fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            Text(
                points.last().label, fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun BalanceChart(points: List<MonthPoint>) {
    val line = Primary
    val grid = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
    val maxV = points.maxOf { it.cumulative }.coerceAtLeast(0.0)
    val minV = points.minOf { it.cumulative }.coerceAtMost(0.0)
    val span = (maxV - minV).let { if (it <= 0.0) 1.0 else it }

    Canvas(Modifier.fillMaxWidth().height(170.dp)) {
        val pad = 8.dp.toPx()
        val w = size.width - pad * 2
        val h = size.height - pad * 2
        val step = if (points.size <= 1) 0f else w / (points.size - 1)

        fun px(i: Int) = pad + step * i
        fun py(v: Double) = pad + (h * ((maxV - v) / span)).toFloat()

        val zeroY = py(0.0)
        drawLine(
            color = grid, start = Offset(pad, zeroY),
            end = Offset(pad + w, zeroY), strokeWidth = 1.dp.toPx()
        )

        val path = Path()
        points.forEachIndexed { i, p ->
            if (i == 0) path.moveTo(px(i), py(p.cumulative))
            else path.lineTo(px(i), py(p.cumulative))
        }
        drawPath(
            path = path, color = line,
            style = Stroke(
                width = 2.5.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )

        // 曲线与零线之间的淡色填充：正区间在上、负区间在下
        if (points.size > 1) {
            val fill = Path().apply {
                addPath(path)
                lineTo(px(points.lastIndex), zeroY)
                lineTo(px(0), zeroY)
                close()
            }
            drawPath(
                path = fill,
                brush = Brush.verticalGradient(
                    listOf(line.copy(alpha = 0.16f), line.copy(alpha = 0.02f)),
                    startY = py(maxV), endY = py(minV)
                )
            )
        }

        points.forEachIndexed { i, p ->
            drawCircle(
                color = if (p.cumulative < 0) Red else line,
                radius = 2.5.dp.toPx(),
                center = Offset(px(i), py(p.cumulative))
            )
        }
    }
}

@Composable
private fun MonthRows(r: SimulationResult) {
    IosSectionHeader("逐月")
    IosGroup {
        r.months.forEachIndexed { i, p ->
            if (i > 0) IosDivider()
            val detail = buildString {
                append("累计 ${signedMoney(p.cumulative)}")
                if (p.oneOff > 0) append(" · 含一次性 ¥${fmtAmount(p.oneOff)}")
            }
            IosRow(
                title = "第 ${p.index} 月 · ${p.label}",
                subtitle = detail,
                value = "结余 ${signedMoney(p.balance)}",
                valueColor = if (p.balance >= 0) Green else Red
            )
        }
    }
}

@Composable
private fun GoalImpactRow(g: GoalImpact) {
    val shift = g.shiftMonths
    val (short, color) = when {
        g.target <= g.saved -> "已达成" to Green
        g.unreachable || g.simulatedDoneMonth == null -> "达不成" to Red
        g.baselineDoneMonth == null -> "第 ${g.simulatedDoneMonth} 月可达" to Green
        shift == null -> "第 ${g.simulatedDoneMonth} 月" to MaterialTheme.colorScheme.onSurfaceVariant
        shift > 0 -> "推迟 $shift 月" to Red
        shift < 0 -> "提前 ${-shift} 月" to Green
        else -> "不变" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    val baseText = g.baselineDoneMonth?.let {
        if (it == 0) "已达成" else "基线第 $it 月"
    } ?: "基线达不成"
    val simText = g.simulatedDoneMonth?.let {
        if (it == 0) "已达成" else "推演第 $it 月"
    } ?: "推演期内达不成"
    IosRow(
        title = g.name,
        subtitle = "$baseText · $simText",
        value = short,
        valueColor = color
    )
}

/* ---------------- 文案与 AI 提示词 ---------------- */

private fun runwayLabel(r: SimulationResult): String {
    val months = r.runwayMonths
    return when {
        months != null -> "第 $months 月"
        else -> "期内无"
    }
}

private fun signedMoney(n: Double): String =
    (if (n >= 0) "+" else "-") + "¥" + fmtAmount(abs(n))

private fun goalPromptText(g: GoalImpact): String {
    val base = g.baselineDoneMonth?.let { if (it == 0) "已达成" else "基线第 $it 个月达成" }
        ?: "基线达不成"
    val sim = g.simulatedDoneMonth?.let { if (it == 0) "已达成" else "推演第 $it 个月达成" }
        ?: "推演期内达不成"
    return "$base，$sim"
}

/**
 * 交给 AI 的解读请求。
 *
 * 关键边界：所有数字都在这里给定，提示词要求「只引用、不重算、不出现列表之外的数字」。
 * 服务端专用端点与输出后校验（方案 §2.4）留给 v1.38；v1.37 先走既有 AI 对话。
 */
private fun buildSandboxPrompt(template: SandboxTemplate, r: SimulationResult): String {
    val b = r.baseline
    val sb = StringBuilder()
    sb.append("请解读这次「沙盘」推演。下面的数字全部由账本算出：只能引用，")
    sb.append("禁止重新计算，也禁止出现下面没有的金额、月份、比例。\n\n")

    sb.append("[场景] ${template.name}：${template.hint}，推演 ${r.months.size} 个月")
    if (r.scenario.incomeDelta != 0.0) {
        sb.append("；收入变化 ${signedMoney(r.scenario.incomeDelta)}/月，从第 ${r.scenario.incomeChangeFromMonth} 个月起")
    }
    if (r.scenario.expenseDelta != 0.0) {
        sb.append("；支出变化 ${signedMoney(r.scenario.expenseDelta)}/月")
    }
    r.scenario.oneOffs.forEach {
        sb.append("；第 ${it.month} 个月一次性支出 ¥${fmtAmount(it.amount)}")
    }
    sb.append("\n")

    sb.append("[基线] 记账 ${b.monthsUsed} 个月")
    b.firstMonth?.let { first ->
        val last = b.lastMonth ?: first
        sb.append("（${first.year} 年 ${first.monthValue} 月 ~ ${last.monthValue} 月）")
    }
    sb.append("；月收入中位 ¥${fmtAmount(b.incomeMedian)}")
    sb.append("；月支出中位 ¥${fmtAmount(b.expenseMedian)}")
    sb.append("；月结余中位 ¥${fmtAmount(b.balanceMedian)}")
    sb.append("；月结余区间 ¥${fmtAmount(b.balanceP25)} ~ ¥${fmtAmount(b.balanceP75)}\n")

    sb.append("[结论] 现在现金 ¥${fmtAmount(b.startingCash)}")
    sb.append("；首次现金缺口：${runwayLabel(r)}")
    sb.append("；结余首次转负：${r.firstNegativeMonth?.let { "第 $it 个月" } ?: "不转负"}")
    sb.append("；调整后月结余 ${signedMoney(r.steadyMonthlyBalance)}\n")

    sb.append("[逐月] ")
    // 36 个月全量塞进对话气泡会太长：超过 12 个月只给首 6 + 末 6，
    // 趋势与关键结论（跑道/转负月/期末）已经在 [结论] 里，模型不需要中间每月的原值。
    val months = r.months
    val shown = if (months.size > 12) months.take(6) + months.takeLast(6) else months
    shown.forEach { p ->
        sb.append("第${p.index}月(${p.label}) 收入¥${fmtAmount(p.income)} 支出¥${fmtAmount(p.expense)} ")
        sb.append("结余${signedMoney(p.balance)} 期末${signedMoney(p.cumulative)}；")
    }
    if (months.size > shown.size) {
        sb.append("（中间省略 ${months.size - shown.size} 个月）")
    }
    sb.append("\n")

    if (r.goalImpacts.isNotEmpty()) {
        sb.append("[目标] ")
        r.goalImpacts.forEach { g ->
            sb.append("「${g.name}」（需 ¥${fmtAmount(g.target)}，已存 ¥${fmtAmount(g.saved)}）：")
            sb.append(goalPromptText(g)).append("；")
        }
        sb.append("\n")
    }
    if (!r.dataSufficient) {
        sb.append("[注意] 记账不足 6 个月，先用一句话说明数据不足，再给结论。\n")
    }

    sb.append("\n[要求] ①开头用「能 / 紧 / 不能」给判断；")
    sb.append("②给 2~3 个可执行方案，每个写「改什么 → 结果变成什么 → 代价」，")
    sb.append("结果与代价只能引用上面的数字；")
    sb.append("③结尾一句问我要不要把某个方案落成预算；")
    sb.append("④不要复述逐月流水，总长不超过 250 字。")
    return sb.toString()
}
