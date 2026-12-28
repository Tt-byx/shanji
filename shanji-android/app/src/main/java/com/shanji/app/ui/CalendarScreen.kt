package com.shanji.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.shanji.app.ui.common.IosBackTitle
import com.shanji.app.ui.common.IosDivider
import com.shanji.app.ui.common.IosFormSheetOverlay
import com.shanji.app.ui.common.IosGroup
import com.shanji.app.ui.common.IosRow
import com.shanji.app.ui.common.IosSectionHeader
import com.shanji.app.ui.common.dateLabel
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AppStore
import com.shanji.app.data.Ledger
import com.shanji.app.data.fmtAmount
import com.shanji.app.data.toLocalDateTime
import com.shanji.app.ui.theme.Primary
import java.time.LocalDate
import java.time.YearMonth

private const val LIST_CAP = 80

/**
 * 日历格子里的紧凑金额。
 * 格子只有约 45dp 宽，完整金额放不下，但原来 `fmtAmount(...).take(5)` 是把字符串砍断——
 * ¥1,234.50 显示成 "1,234"、¥12,345.00 显示成 "12,34"，等于展示错误数字。
 */
private fun compactAmount(n: Double): String = when {
    n >= 10_000 -> String.format(java.util.Locale.US, "%.0fk", n / 1000)
    n >= 1_000 -> String.format(java.util.Locale.US, "%.1fk", n / 1000)
    else -> String.format(java.util.Locale.US, "%.0f", n)
}

/* 日历视图：每日支出底色深浅、今日描边，点某天弹当日明细 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(onBack: () -> Unit) {
    val txs = AppStore.store.txs
    var ym by remember { mutableStateOf(YearMonth.now()) }
    var selectedDay by remember { mutableStateOf<LocalDate?>(null) }
    val today = LocalDate.now()

    // 当月每日支出
    // A11：缓存 key 原来用 txs.size——把一笔 ¥38 改成 ¥380 条数不变，热力图停在旧颜色。
    // 改用 Ledger.dataFingerprint（条数 + 各笔时间/金额/分类的稳定哈希）
    val dataFingerprint = Ledger.dataFingerprint(txs)
    val dayExpense = remember(ym, dataFingerprint) {
        Ledger.monthTx(txs, ym)
            .filter { it.type == "expense" }
            .groupBy { toLocalDateTime(it.ts).toLocalDate() }
            .mapValues { (_, list) -> list.sumOf { it.amount } }
    }
    val maxExpense = dayExpense.values.maxOrNull() ?: 0.0
    val monthTxs = remember(ym, dataFingerprint) {
        Ledger.monthTx(txs, ym).sortedByDescending { it.ts }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        IosBackTitle("日历", onBack) {
            IconButton(onClick = { ym = ym.minusMonths(1) }) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    "上个月", tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                "${ym.year}年${ym.monthValue}月", fontSize = 15.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            IconButton(onClick = { ym = ym.plusMonths(1) }) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    "下个月", tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 星期表头
        Row(Modifier.fillMaxWidth()) {
            listOf("一", "二", "三", "四", "五", "六", "日").forEach { d ->
                Text(
                    d, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center, modifier = Modifier.weight(1f).padding(vertical = 6.dp)
                )
            }
        }

        // 日期网格
        val firstDay = ym.atDay(1)
        val lead = (firstDay.dayOfWeek.value + 6) % 7   // 周一开头
        val days = ym.lengthOfMonth()
        val cells = lead + days
        val rows = (cells + 6) / 7

        repeat(rows) { r ->
            Row(Modifier.fillMaxWidth()) {
                for (c in 0 until 7) {
                    val idx = r * 7 + c
                    val dayNum = idx - lead + 1
                    Box(
                        Modifier.weight(1f).aspectRatio(1f).padding(2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (dayNum in 1..days) {
                            val date = ym.atDay(dayNum)
                            val spent = dayExpense[date] ?: 0.0
                            val alpha = if (spent > 0 && maxExpense > 0)
                                (0.12 + 0.5 * (spent / maxExpense)).toFloat().coerceAtMost(0.65f)
                            else 0f
                            Column(
                                Modifier.fillMaxSize()
                                    .background(
                                        if (alpha > 0) Primary.copy(alpha = alpha)
                                        else Color.Transparent,
                                        CircleShape
                                    )
                                    .then(
                                        if (date == today) Modifier.border(1.5.dp, Primary, CircleShape)
                                        else Modifier
                                    )
                                    .clickable { selectedDay = date },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    "$dayNum", fontSize = 14.sp,
                                    fontWeight = if (date == today) FontWeight.Bold else FontWeight.Normal,
                                    color = if (alpha > 0.5f) MaterialTheme.colorScheme.onPrimary else if (date == today) Primary
                                    else MaterialTheme.colorScheme.onSurface
                                )
                                if (spent > 0) {
                                    Text(
                                        // v1.38：原来是 fmtAmount(...).take(5) —— 直接砍字符串，
                                        // ¥1,234.50 显示成 "1,234"、¥12,345.00 显示成 "12,34"（错数字）
                                        compactAmount(spent),
                                        fontSize = 10.sp,
                                        color = if (alpha > 0.5f) MaterialTheme.colorScheme.onPrimary
                                        else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        if (monthTxs.isNotEmpty()) {
            Text(
                "本月 ${monthTxs.size} 笔" +
                    // 列表为了性能截断到 80 行，标题却报全量——必须明示，否则用户以为后 40 笔丢了
                    if (monthTxs.size > LIST_CAP) "（列表仅显示前 $LIST_CAP 笔）" else "",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.padding(4.dp)) {
                    monthTxs.take(LIST_CAP).forEach { tx -> TxRow(tx, enabled = false) }
                }
            }
        }
        Spacer(Modifier.height(96.dp))
    }

    // 当日明细弹层
    selectedDay?.let { date ->
        val items = txs.filter { toLocalDateTime(it.ts).toLocalDate() == date }
            .sortedByDescending { it.ts }
        IosFormSheetOverlay(
            // 日期口径统一走 dateLabel（今年 8月17日 / 跨年 2025年8月17日），不再手拼月日
            title = dateLabel(date),
            onDismiss = { selectedDay = null }
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                if (items.isEmpty()) {
                    IosGroup { IosRow("当天没有账单") }
                } else {
                    IosSectionHeader("${items.size} 笔")
                    IosGroup {
                        items.forEachIndexed { i, tx ->
                            IosRow(
                                tx.merchant,
                                value = "¥${fmtAmount(tx.amount)}"
                            )
                            if (i < items.lastIndex) IosDivider()
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
