package com.shanji.app.ui

import com.shanji.app.data.MealHabits

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AppStore
import com.shanji.app.data.fmtAmount
import com.shanji.app.ui.common.IosDivider
import com.shanji.app.ui.common.IosFormSheetOverlay
import com.shanji.app.ui.common.IosGroup
import com.shanji.app.ui.common.IosRow
import com.shanji.app.ui.common.IosSectionHeader

/**
 * 溯源明细弹层（F22 共享件）：AI 数字的 shanji-trace 链接 / 卡片按钮点开 → 列出对应账单。
 * [query]：category/month/keyword 过滤（null = 关闭）；[onEdit] 可空（统计页没有编辑入口则只读）。
 */
// OptIn 而非 @Experimental 标注：不把实验性 API 传染给调用方（ChatScreen/StatsScreen）
@androidx.compose.runtime.Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
fun TraceSheet(
    query: Map<String, String>?,
    onDismiss: () -> Unit,
    onEdit: ((String) -> Unit)? = null
) {
    if (query == null) return
    val q = query
    BackHandler { onDismiss() }
    val month = q["month"] ?: ""
    val cat = q["category"] ?: ""
    val keyword = q["keyword"] ?: ""
    // 提示词要求 category 用 key，但 LLM 可能给中文「购物」：label/key 两态都认，认不出保留原值给空态提示用
    val catKey = remember(cat) {
        if (cat.isBlank()) ""
        else com.shanji.app.data.Categories.all.firstOrNull { it.key == cat || it.label == cat }?.key ?: cat
    }
    val day = q["day"]?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
    val week = if (q["period"] == "week") com.shanji.app.data.Ledger.weekRange() else null
    val habits = remember(AppStore.version.value) { MealHabits(AppStore.store.txs) }
    val hits = remember(q, week, AppStore.version.value) {
        AppStore.store.txs.filter { t ->
            val inMonth = month.isBlank() || java.time.YearMonth.from(
                java.time.Instant.ofEpochMilli(t.ts).atZone(java.time.ZoneId.systemDefault())
            ).toString() == month
            val inCat = catKey.isBlank() || t.category == catKey
            val inKw = habits.matches(t, keyword)
            val inWeek = week == null || com.shanji.app.data.toLocalDateTime(t.ts).let { it >= week.first && it < week.second }
            val inDay = day == null || com.shanji.app.data.toLocalDateTime(t.ts).toLocalDate() == day
            inDay && inMonth && inCat && inKw && inWeek && (q["type"] != "expense" || t.type == "expense")
        }.sortedByDescending { it.ts }
    }
    IosFormSheetOverlay(
        title = if (keyword.isNotBlank()) keyword.take(12) + " · 明细"
        else if (q["type"] == "expense" && catKey.isNotEmpty())
            (when {
                day != null -> "${day.monthValue}月${day.dayOfMonth}日"
                week != null -> "本周"
                month == java.time.YearMonth.now().toString() -> "本月"
                else -> runCatching { java.time.YearMonth.parse(month) }.getOrNull()?.let {
                    "${it.year}年${it.monthValue}月"
                } ?: month
            }) + com.shanji.app.data.Categories.of(catKey).label + "支出"
        else "账单明细",
        onDismiss = onDismiss
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp)
        ) {
            val total = hits.filter { it.type == "expense" }.sumOf { it.amount }
            IosSectionHeader(
                if (hits.isEmpty()) "没有匹配账单"
                else "支出合计 ¥${fmtAmount(total)} · ${hits.size} 笔"
            )
            if (hits.isEmpty()) {
                IosGroup {
                    IosRow(if (cat.isNotBlank()) "账本里没有「$cat」" else "没有匹配的账单")
                }
            } else {
                val timeFormat = remember { java.time.format.DateTimeFormatter.ofPattern("M月d日 HH:mm") }
                IosGroup {
                    hits.forEachIndexed { i, t ->
                        IosRow(
                            t.merchant,
                            subtitle = com.shanji.app.data.toLocalDateTime(t.ts).format(timeFormat) +
                                if (MealHabits.explicit(keyword) == null) "" else habits.label(t)?.let {
                                    "  ·  " + if (MealHabits.explicit(t.merchant + " " + t.note) == null) "推测为$it" else "已标记$it"
                                }.orEmpty(),
                            value = "¥${fmtAmount(t.amount)}",
                            chevron = onEdit != null,
                            onClick = onEdit?.let { edit -> { onDismiss(); edit(t.id) } }
                        )
                        if (i < hits.lastIndex) IosDivider()
                    }
                }
            }
        }
    }
}
