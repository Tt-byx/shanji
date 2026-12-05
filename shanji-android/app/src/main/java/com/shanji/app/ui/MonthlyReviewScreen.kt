package com.shanji.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AppStore
import com.shanji.app.data.Categories
import com.shanji.app.data.MonthlyReview
import com.shanji.app.data.MonthlyReviewData
import com.shanji.app.data.fmtAmount
import com.shanji.app.ui.theme.Green
import com.shanji.app.ui.theme.Red
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * v1.26 月度复盘页（调研 §三 机会 4 内置技能第一项）。
 *
 * 一次点击出整份复盘：收支 / 环比 / 分类变化 / 大额支出 / 预算 / 订阅体检 / 建议。
 * 纯本地，不调 AI。
 */
@Composable
fun MonthlyReviewScreen(onBack: () -> Unit) {
    val txs = AppStore.store.txs
    val recurring = AppStore.recurring.list
    val budgetTotal = AppStore.budgets.total()
    var ym by remember { mutableStateOf(YearMonth.now().minusMonths(1)) }
    val data = remember(ym, AppStore.version.value) {
        MonthlyReview.build(ym, txs, budgetTotal, recurring)
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = MaterialTheme.colorScheme.onSurface)
            }
            Text("月度复盘", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        }

        // 月份切换：一次点击换月，不需要选日期
        Row(
            Modifier.fillMaxWidth().padding(bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            TextButton(onClick = { ym = ym.minusMonths(1) }) { Text("‹ 上月") }
            Text(
                ym.format(DateTimeFormatter.ofPattern("yyyy 年 M 月")),
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            TextButton(onClick = { ym = ym.plusMonths(1) }) { Text("下月 ›") }
        }

        SummaryCard(data)
        Spacer(Modifier.height(10.dp))
        if (data.highlights.isNotEmpty()) {
            InfoCard("关键数字", data.highlights.map { "· $it" })
            Spacer(Modifier.height(10.dp))
        }
        if (data.cats.isNotEmpty()) CatCard(data)
        Spacer(Modifier.height(10.dp))
        if (data.top.isNotEmpty()) TopCard(data)
        Spacer(Modifier.height(10.dp))
        BudgetCard2(data)
        Spacer(Modifier.height(10.dp))
        if (data.subs.isNotEmpty()) SubCard(data)
        Spacer(Modifier.height(10.dp))
        InfoCard("建议", data.suggestions.ifEmpty { listOf("本月没什么异常，保持就好。") })
        Spacer(Modifier.height(80.dp))
    }
}

@Composable
private fun SummaryCard(d: MonthlyReviewData) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("收支概览", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth()) {
                Stat("支出", "¥${fmtAmount(d.expense)}", Red, Modifier.weight(1f))
                Stat("收入", "¥${fmtAmount(d.income)}", Green, Modifier.weight(1f))
                Stat("结余", "¥${fmtAmount(d.balance)}", MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
            }
            if (d.prevExpense > 0.005) {
                Spacer(Modifier.height(8.dp))
                val delta = d.expense - d.prevExpense
                Text(
                    "上月支出 ¥${fmtAmount(d.prevExpense)}，本月" +
                        (if (delta >= 0) "多花 ¥${fmtAmount(delta)}" else "少花 ¥${fmtAmount(-delta)}"),
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = color)
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun InfoCard(title: String, lines: List<String>) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            lines.forEach {
                Text(it, fontSize = 12.sp, lineHeight = 19.sp)
                Spacer(Modifier.height(2.dp))
            }
        }
    }
}

@Composable
private fun CatCard(d: MonthlyReviewData) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("分类变化", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            d.cats.take(6).forEachIndexed { i, c ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.background)
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(c.label, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text("¥${fmtAmount(c.amount)}", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    val delta = c.delta
                    if (kotlin.math.abs(delta) > 0.005) {
                        Text(
                            (if (delta > 0) " ↑" else " ↓") + "¥${fmtAmount(kotlin.math.abs(delta))}",
                            fontSize = 11.sp,
                            color = if (delta > 0) Red else Green
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TopCard(d: MonthlyReviewData) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("大额支出", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            d.top.forEachIndexed { i, t ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.background)
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.merchant.ifBlank { "未命名" }, fontSize = 13.sp)
                        Text(
                            Categories.of(t.category).label + " · " +
                                java.time.Instant.ofEpochMilli(t.ts)
                                    .atZone(java.time.ZoneId.systemDefault()).toLocalDate(),
                            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text("¥${fmtAmount(t.amount)}", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun BudgetCard2(d: MonthlyReviewData) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("预算", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            if (d.budgetTotal <= 0.005) {
                Text("本月没设总预算", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val ratio = d.budgetUsedRatio ?: 0.0
                Text(
                    "已用 ¥${fmtAmount(d.expense)} / ¥${fmtAmount(d.budgetTotal)}（${(ratio * 100).toInt()}%）",
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { ratio.coerceIn(0.0, 1.0).toFloat() },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = if (ratio > 1) Red else MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun SubCard(d: MonthlyReviewData) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("订阅体检", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            d.subs.forEachIndexed { i, s ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.background)
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.rule.merchant.ifBlank { "未命名" }, fontSize = 13.sp)
                        Text(
                            "¥${fmtAmount(s.rule.amount)}/月 · 年费 ¥${fmtAmount(s.yearly)}" +
                                when {
                                    s.suspectedUnused -> " · 近 90 天没消费"
                                    s.priceHike -> " · 疑似涨价"
                                    else -> ""
                                },
                            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
