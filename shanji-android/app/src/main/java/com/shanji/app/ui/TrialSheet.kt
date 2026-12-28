package com.shanji.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.*
import com.shanji.app.ui.common.*
import java.time.LocalDate

@Composable
internal fun TrialSheet(txs: List<Tx>, onClose: () -> Unit) {
    val state = personalState()
    val today = LocalDate.now()
    val trials = state.book.trials.sortedBy { it.end < today || it.until.isNotEmpty() }
    var adding by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var removal by remember { mutableStateOf<Trial?>(null) }
    val active = trials.firstOrNull { it.id == selected }
    IosFormSheetOverlay("生活实验室", onClose, "关闭", "新建", onTrailing = { adding = true }) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (trials.isEmpty()) item {
                SummaryBlock("从一个小习惯开始", "午饭每笔 15 元", "试两周，看看午饭和零食一共花了多少钱。")
                Spacer(Modifier.height(16.dp))
                Choice("发起第一个实验", true, Modifier.fillMaxWidth()) { adding = true }
            }
            items(trials, key = { it.id }) { trial ->
                val report = remember(trial, AppStore.version.value, today) { trial.report(txs, today) }
                val done = trial.end < today || trial.until.isNotEmpty()
                Surface(onClick = { selected = trial.id }, shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.fillMaxWidth().padding(17.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(trial.title(), Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Icon(Icons.Outlined.ChevronRight, "查看实验", Modifier.size(19.dp))
                        }
                        Text("${trial.start} 至 ${trial.end}" + if (trial.weekdays) " · 周一至五" else "", fontSize = 13.sp)
                        if (report != null) {
                            LinearProgressIndicator(progress = { report.days.toFloat() / trial.days },
                                modifier = Modifier.fillMaxWidth().height(5.dp),
                                color = MaterialTheme.colorScheme.onSurface, trackColor = MaterialTheme.colorScheme.surfaceVariant)
                            Text((if (done) "已结束" else "第 ${report.days} / ${trial.days} 天") + "    " +
                                report.status(trial), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else Text("尚未开始")
                        if (trial.verdict.isNotBlank()) Text(trial.verdict, fontWeight = FontWeight.Medium)
                    }
                }
            }
            item { Text("按已有账单自动跟踪。不会新增账单，也不会改变预算。", fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    if (adding) TrialEditor(state, today) { adding = false }
    if (active != null) {
        val result = remember(active, today, AppStore.version.value) { active.report(txs, today) }
        fun update(transform: (Trial) -> Trial) = state.update { b ->
            b.copy(trials = b.trials.map { if (it.id == active.id) transform(it) else it })
        }
        IosFormSheetOverlay("实验记录", { selected = null }, "返回", "删除", onTrailing = { removal = active }) {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp),
                contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (result == null) item { Text("实验将于 ${active.start} 开始") }
                else {
                    val cur = result.current
                    val pre = result.previous
                    val done = active.end < today || active.until.isNotEmpty()
                    item {
                        SummaryBlock(active.title(), "¥" + fmtAmount(cur.spent), result.status(active))
                    }
                    item {
                        IosGroup {
                            IosRow("实验期间", subtitle = cur.dates(), value = cur.stats())
                            IosDivider()
                            IosRow("此前同期", subtitle = pre.dates(), value = pre.stats())
                            if (active.related.isNotBlank()) {
                                IosDivider()
                                IosRow(active.related, subtitle = "同期 → 本次，重合的账单只计入主项",
                                    value = "¥${fmtAmount(pre.extras)} → ¥${fmtAmount(cur.extras)}")
                            }
                        }
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            result.averageDifference?.let { diff ->
                                Text("按本期 ${cur.main.size} 笔换算，均价变化带来的支出" + changeLabel(diff), fontSize = 15.sp)
                            }
                            Text(result.netChange?.let {
                                (if (active.related.isBlank()) "本项支出" else "两项合计") + "较同期" + changeLabel(it)
                            } ?: "同期或本期缺少支出记录，暂不比较", fontWeight = FontWeight.SemiBold)
                            Text("按相同星期几对比" + (if (done) "" else "，含今天") + (if (active.weekdays) "，仅周一至五" else "") +
                                "。两段时间分别有 ${pre.recordedDays} 天和 ${cur.recordedDays} 天记录过支出，漏记会影响结果。",
                                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    item {
                        if (done) {
                            Text("这段时间感觉如何？", fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(9.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("愿意继续","可以接受","不太适合").forEach { v ->
                                    Choice(v, active.verdict == v, Modifier.weight(1f)) { update { it.copy(verdict = v) } }
                                }
                            }
                        } else {
                            var confirm by remember { mutableStateOf(false) }
                            Choice("今天结束实验", false, Modifier.fillMaxWidth()) { confirm = true }
                            if (confirm) IosAlert(title = "今天结束实验？", message = "保留截至今天的对比结果。", confirmText = "结束",
                                onDismiss = { confirm = false }, onConfirm = { confirm = false; update { it.copy(until = today.toString()) } })
                        }
                    }
                    listOf("本期" to cur, "此前同期" to pre).forEach { (label, period) ->
                        val rows = (period.main + period.related).sortedByDescending { it.ts }
                        if (rows.isNotEmpty()) item { IosSectionHeader("$label · ${rows.size} 笔") }
                        items(rows) { t ->
                            IosGroup {
                                IosRow(t.merchant, subtitle = toLocalDateTime(t.ts).toLocalDate().toString() +
                                    if (t in period.related) " · ${active.related}" else "", value = "¥" + fmtAmount(t.amount))
                            }
                        }
                    }
                }
            }
        }
    }
    removal?.let { item ->
        ConfirmDeleteDialog(title = "删除实验？", message = "不会删除任何账单。", onDismiss = { removal = null },
            onConfirm = { state.update { b -> b.copy(trials = b.trials.filterNot { it.id == item.id }) }
                removal = null; selected = null })
    }
}

private fun Trial.title() = keyword + (if (perEntry) " · 每笔 " else " · 总计 ") + "¥" + fmtAmount(limit)
private fun TrialPeriod.stats() = if (main.isEmpty()) "暂无记录" else "${main.size} 笔 · 均 ¥${fmtAmount(average!!)}"
private fun TrialPeriod.dates() = "$from 至 $to"
private fun TrialReport.status(t: Trial) = when {
    current.main.isEmpty() -> "暂无匹配账单"
    t.perEntry -> "$hits / ${current.main.size} 笔在目标内"
    current.spent > t.limit -> "超出 ¥" + fmtAmount(current.spent - t.limit)
    else -> "剩余 ¥" + fmtAmount(t.limit - current.spent)
}
private fun changeLabel(delta: Double) = when {
    delta > 0 -> "多 ¥" + fmtAmount(delta)
    delta < 0 -> "少 ¥" + fmtAmount(-delta)
    else -> "持平"
}

@Composable
private fun TrialEditor(state: PersonalState, today: LocalDate, close: () -> Unit) {
    var key by remember { mutableStateOf("午饭") }
    var linked by remember { mutableStateOf("") }
    var limit by remember { mutableStateOf("15") }
    var days by remember { mutableIntStateOf(14) }
    var weekdays by remember { mutableStateOf(false) }
    var per by remember { mutableStateOf(true) }
    val value = limit.toDoubleOrNull()
    val valid = value != null && value in 0.0..99999999.0 && key.isNotBlank() && !linked.trim().equals(key.trim(), true)
    IosFormSheetOverlay("新实验", close, "取消", "开始", trailingEnabled = valid, onTrailing = {
        val trial = Trial(java.util.UUID.randomUUID().toString(), key.trim(), today.toString(), days,
            requireNotNull(value), weekdays, per, linked.trim())
        state.update { it.copy(trials = listOf(trial) + it.trials) }
        close()
    }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("从今天起，到 ${today.plusDays(days - 1L)}", fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(7,14,30).forEach { n -> Choice("$n 天", days == n, Modifier.weight(1f)) { days = n } }
            }
            IosSegmented(listOf("每天","周一至五"), if (weekdays) 1 else 0) { weekdays = it == 1 }
            OutlinedTextField(key, { key = it.take(20) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("事项、餐次或分类") })
            IosSegmented(listOf("单笔上限","整个实验总额"), if (per) 0 else 1) { per = it == 0 }
            OutlinedTextField(limit, { if (validAmountInput(it)) limit = it }, Modifier.fillMaxWidth(), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), label = { Text("目标金额（元）") })
            OutlinedTextField(linked, { linked = it.take(20) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("顺便观察另一项（选填）") }, isError = linked.isNotBlank() && linked.trim().equals(key.trim(), true))
            Text("例如减少外卖时，顺便观察买菜。只统计账本里匹配的支出。", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
