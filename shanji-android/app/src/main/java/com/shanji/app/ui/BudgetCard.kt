package com.shanji.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AppStore
import com.shanji.app.data.BudgetCalc
import com.shanji.app.data.Categories
import com.shanji.app.data.fmtAmount
import com.shanji.app.data.fmtInput
import com.shanji.app.data.parseInputMoney
import com.shanji.app.ui.common.IosDivider
import com.shanji.app.ui.common.IosFormSheetOverlay
import com.shanji.app.ui.common.IosGroup
import com.shanji.app.ui.common.IosNumberRow
import com.shanji.app.ui.common.IosProgressBar
import com.shanji.app.ui.common.IosSectionHeader
import com.shanji.app.data.round2
import com.shanji.app.ui.common.SkeletonBlock
import com.shanji.app.ui.theme.Amber
import com.shanji.app.ui.theme.Green
import com.shanji.app.ui.theme.Primary
import com.shanji.app.ui.theme.Red
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.YearMonth

/**
 * 本月预算卡：总预算进度 + 已设置的分类预算（接近提醒线橙色、真超支红色）。
 *
 * A20 两处硬编码已去掉：
 * 1. 预算金额不再一律读「当前值」——历史月份走 [BudgetStore.amountAt] 的按月快照，
 *    否则用户 11 月改过预算后，回看 10 月会显示成新预算，对比永远失真；
 * 2. 超支/提醒判定不再写死 100%，改读 [BudgetStore.threshold]（可调 50%~200%），
 *    卡片底部文案也跟着阈值走。
 *
 * @param ym 要展示的月份（默认本月）；历史月份只读（预算写入永远落在当前月）
 */
@Composable
fun BudgetCard(ym: YearMonth, onSandbox: () -> Unit) {
    val budgets = AppStore.budgets.list
    val txs = AppStore.store.txs
    val ctx = LocalContext.current
    var showSet by remember { mutableStateOf(false) }

    val now = YearMonth.now()
    val isCurrent = ym == now
    val dataVersion = AppStore.version.value

    // A20「阈值写死」：提醒线由用户在「我的」里调（0.5~2.0），这里每次重组都读一次。
    // getSharedPreferences().getFloat 是内存读（首次后不再碰磁盘），不做 remember 缓存——
    // 缓存了的话设置页改完返回本页还是旧值，得杀进程才生效。
    val threshold = AppStore.budgets.threshold(ctx)

    // A20：非当前月的预算金额从按月快照读（当前月直接读实时列表：值相同、零查询，
    // 而且能立刻反映「刚在弹窗里改完的预算」）。null = 快照还在读，先给骨架。
    var snapshotAmounts by remember(ym, dataVersion) { mutableStateOf<Map<String, Double>?>(null) }
    LaunchedEffect(ym, dataVersion) {
        if (!isCurrent) {
            snapshotAmounts = withContext(Dispatchers.IO) {
                AppStore.budgets.list.associate { b ->
                    budgetKey(b.scope, b.category) to AppStore.budgets.amountAt(ym, b.scope, b.category)
                }
            }
        }
    }

    // A20 结转：上月预算 - 上月实际支出。
    // 上月预算同样必须取「上月当时的值」（amountAt(ym-1)），否则结转额会随本月改预算而漂移；
    // carryOver(ym) 内部就是 amountAt(ym-1) - Ledger.monthSummaryDb(上月)，
    // 返回 null = 上月根本没设预算 → 显示「无结转」，而不是误导性的 ¥0.00。
    var prevInfo by remember(ym, dataVersion) { mutableStateOf<Pair<Double, Double?>?>(null) }
    LaunchedEffect(ym, dataVersion) {
        val prevBudget = withContext(Dispatchers.IO) {
            AppStore.budgets.amountAt(ym.minusMonths(1), "total", "")
        }
        prevInfo = prevBudget to AppStore.budgets.carryOver(ym)
    }

    val totalBudget = if (isCurrent) AppStore.budgets.total() else snapshotAmounts?.get(budgetKey("total", "")) ?: 0.0
    val totalSpent = BudgetCalc.spentTotal(txs, ym)

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("预算与预测", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                androidx.compose.material3.TextButton(onClick = { showSet = true }) {
                    Text(if (budgets.isEmpty()) "设置预算" else "调整预算", fontSize = 13.sp)
                }
            }
            // 历史月份的预算快照还没读回来：先占位，避免先显示当前月的预算再跳变
            if (!isCurrent && snapshotAmounts == null) {
                SkeletonBlock(8.dp, Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                SkeletonBlock(13.dp, Modifier.fillMaxWidth(0.7f))
            } else {
                val r = com.shanji.app.data.SpendForecast.of(ym, totalSpent, totalBudget, rules = AppStore.recurring.list.toList())
                if (totalBudget > 0) {
                    val progress = BudgetCalc.progress(totalBudget, totalSpent)
                    val tint = if (progress.over) Red else if (totalSpent >= totalBudget * threshold) Amber else Primary
                    Row {
                        Text("已用 ¥${fmtAmount(totalSpent)} / ¥${fmtAmount(totalBudget)}", fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text("${progress.pct}%", fontSize = 13.sp, color = tint)
                    }
                    Spacer(Modifier.height(8.dp))
                    IosProgressBar(progress = progress.pct.coerceIn(0, 100) / 100f, color = tint,
                        trackColor = MaterialTheme.colorScheme.outline, height = 7.dp)
                    Spacer(Modifier.height(14.dp))
                    Row {
                        Column(Modifier.weight(1f)) {
                            Text(if (r.remain < 0) "已超预算" else "剩余预算", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("¥${fmtAmount(kotlin.math.abs(r.remain))}", fontSize = 20.sp, fontWeight = FontWeight.Bold,
                                color = if (r.remain < 0) Red else MaterialTheme.colorScheme.onSurface)
                        }
                        Column(Modifier.weight(1f)) {
                            Text("日均可用 · 含今天 ${r.daysLeft} 天", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("¥${fmtAmount(r.dailyAllow)}", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (r.reserved > 0) Text("日均可用已扣除固定支出 ¥${fmtAmount(r.reserved)}", fontSize = 12.sp)
                    PrevMonthLine(prevInfo)
                } else {
                    Text("设置总预算后可查看日均可用金额", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (totalSpent > 0) {
                    Spacer(Modifier.height(10.dp))
                    Text("预计月底支出 ¥${fmtAmount(r.projected)}" +
                        if (r.overBudget) "，超出预算 ¥${fmtAmount(r.overAmount)}" else "",
                        fontSize = 13.sp, color = if (r.shouldWarn) Red else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val catBudgets = budgets.filter { it.scope == "category" }
                if (catBudgets.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    catBudgets.forEach { b ->
                        // 分类预算同样按月取：当前月读实时值，历史月读快照
                        val amount = if (isCurrent) b.amount
                        else snapshotAmounts?.get(budgetKey(b.scope, b.category)) ?: b.amount
                        val spent = BudgetCalc.spentOf(txs, ym, b.category)
                        BudgetRow(Categories.of(b.category).label, amount, spent, threshold)
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onSandbox).defaultMinSize(minHeight = 48.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("收支沙盘", fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text("模拟收入或支出变化  ›", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (showSet) BudgetDialog(onDismiss = { showSet = false })
}

/** 上月预算 vs 上月实际 + 结转（A20）：只有上月真设过预算才显示这一行 */
@Composable
private fun PrevMonthLine(prevInfo: Pair<Double, Double?>?) {
    val info = prevInfo ?: return
    val prevBudget = info.first
    val carry = info.second
    if (prevBudget <= 0) return
    // carry = 上月预算 - 上月实际；反过来就是上月实际支出，不必再查一次聚合
    val prevSpent = round2(prevBudget - (carry ?: 0.0))
    val carryText = when {
        carry == null -> "无结转"
        carry > 0 -> "结转 +¥${fmtAmount(carry)}"
        carry < 0 -> "上月超支 ¥${fmtAmount(-carry)}"
        else -> "结转 ¥0.00"
    }
    val carryColor = when {
        carry == null -> MaterialTheme.colorScheme.onSurfaceVariant
        carry > 0 -> Green
        carry < 0 -> Red
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "上月预算 ¥${fmtAmount(prevBudget)} / 实际 ¥${fmtAmount(prevSpent)}",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(carryText, fontSize = 11.sp, color = carryColor)
    }
}

/** 预算设置（我的页 / 统计页空态共用一份实现） */
@Composable
fun BudgetDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val budgets = AppStore.budgets
    var totalText by remember {
        mutableStateOf(budgets.total().takeIf { it > 0 }?.let { fmtInput(it) } ?: "")
    }
    val catTexts = remember {
        mutableStateMapOf<String, String>().apply {
            Categories.all.forEach { c ->
                val v = budgets.ofCategory(c.key)
                if (v > 0) put(c.key, fmtInput(v))
            }
        }
    }
    IosFormSheetOverlay(
        title = "预算",
        trailingEnabled = (catTexts.values + totalText).all { it.isBlank() || (validAmountInput(it) && parseInputMoney(it) != null) },
        onDismiss = onDismiss,
        trailingText = "保存",
        onTrailing = {
            // 用 parseInputMoney 而不是 toDoubleOrNull：旧版回填带千分位逗号，
            // 直解会把 ¥1,000 的预算静默写成 0（等于把预算清空）
            val total = parseInputMoney(totalText) ?: 0.0
            if (total != budgets.total()) budgets.set("total", "", total)
            Categories.all.forEach { c ->
                val next = parseInputMoney(catTexts[c.key].orEmpty()) ?: 0.0
                if (next != budgets.ofCategory(c.key)) budgets.set("category", c.key, next)
            }
            android.widget.Toast.makeText(context, "预算已保存", android.widget.Toast.LENGTH_SHORT).show()
            onDismiss()
        }
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            IosSectionHeader("本月 · 最多两位小数，留空或填 0 可取消预算")
            IosGroup {
                IosNumberRow("总预算", totalText, { totalText = it })
            }
            IosSectionHeader("分类")
            IosGroup {
                Categories.all.forEachIndexed { i, c ->
                    IosNumberRow(c.label, catTexts[c.key] ?: "", { catTexts[c.key] = it })
                    if (i < Categories.all.lastIndex) IosDivider()
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 预算行的唯一标识：与按月快照的 (scope, category) 口径一致 */
private fun budgetKey(scope: String, category: String): String =
    "$scope/${if (scope == "total") "" else category}"

/**
 * 单条预算进度。
 * @param threshold 提醒线（1.0 = 花完预算就提醒）：真超支一律红色，
 *   只是碰到提醒线（threshold < 1 时）用橙色预警，其余走主题色。
 */
@Composable
private fun BudgetRow(
    label: String,
    budget: Double,
    spent: Double,
    threshold: Double
) {
    val p = BudgetCalc.progress(budget, spent)
    val alertLine = budget * threshold
    val color = when {
        p.over -> Red                                   // 真超支
        budget > 0 && spent >= alertLine -> Amber       // 到了提醒线但还没超（阈值 <100% 时会出现）
        else -> MaterialTheme.colorScheme.primary
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        Text(
            if (p.over) "超支 ¥" + fmtAmount(-p.remain)
            else "剩余 ¥" + fmtAmount(p.remain),
            fontSize = 13.sp,
            color = if (p.over) Red else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    Spacer(Modifier.height(8.dp))
    IosProgressBar(
        progress = (p.pct.coerceAtMost(100)) / 100f,
        color = color,
        trackColor = MaterialTheme.colorScheme.outline,
        height = 8.dp
    )
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth()) {
        Text(
            "已花 ¥" + fmtAmount(p.spent) + " / ¥" + fmtAmount(p.budget),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            "${p.pct}%", fontSize = 12.sp,
            color = if (p.over) Red else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
