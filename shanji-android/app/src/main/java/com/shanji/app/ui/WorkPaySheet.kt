package com.shanji.app.ui

import com.shanji.app.data.Ledgers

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

internal val LocalPersonal = staticCompositionLocalOf<PersonalState?> { null }

@Composable
internal fun DailyPreferences(txs: List<Tx>) {
    val state = personalState()
    var page by remember { mutableIntStateOf(-1) }
    val running = state.book.trials.count { it.until.isEmpty() && it.end >= LocalDate.now() }
    IosSectionHeader("生活")
    IosGroup {
        IosRow("今天吃什么", leading = { Icon(Icons.Outlined.Restaurant, null, Modifier.size(21.dp)) },
            chevron = true) { page = 0 }
        IosDivider()
        IosRow("消费时光机", leading = { Icon(Icons.Outlined.History, null, Modifier.size(21.dp)) },
            chevron = true) { page = 1 }
        IosDivider()
        IosRow("生活实验室", leading = { Icon(Icons.Outlined.Science, null, Modifier.size(21.dp)) },
            value = if (running > 0) "$running 项进行中" else null, chevron = true) { page = 2 }
        IosDivider()
        IosRow("真实时薪", leading = { Icon(Icons.Outlined.Schedule, null, Modifier.size(21.dp)) },
            value = if (state.book.pay == null) "未开启" else "已开启", chevron = true) { page = 3 }
    }
    when (page) {
        0, 1 -> TodaySheet(txs, { page = -1 }, memories = page == 1)
        2 -> TrialSheet(txs) { page = -1 }
        3 -> WorkPaySheet(state) { page = -1 }
    }
}

@Composable
private fun WorkPaySheet(state: PersonalState, close: () -> Unit) {
    val pay = state.book.pay
    val fields = remember(pay) {
        mutableStateListOf(*listOf(pay?.salary, pay?.costs, pay?.hours, pay?.commute)
            .map { it?.let(::fmtInput).orEmpty() }.toTypedArray())
    }
    val salary = fields[0].toDoubleOrNull() ?: 0.0
    val costs = fields[1].ifEmpty { "0" }.toDoubleOrNull() ?: -1.0
    val hours = fields[2].toDoubleOrNull() ?: 0.0
    val commute = fields[3].ifEmpty { "0" }.toDoubleOrNull() ?: -1.0
    val valid = salary in 0.01..99999999.0 && costs >= 0 && costs < salary && hours >= .01 &&
        commute >= 0 && commute + hours <= 744
    val work = WorkPay(salary, costs, hours, commute)
    var clearing by remember { mutableStateOf(false) }
    IosFormSheetOverlay("真实时薪", close, trailingText = "保存", trailingEnabled = valid, onTrailing = {
        state.update { it.copy(pay = work) }
        close()
    }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(17.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp)) {
            SummaryBlock("扣除工作开销后的时薪", if (valid) "¥" + fmtAmount(work.hourly) else "—",
                if (valid) "花 100 元，相当于工作 " + work.duration(100.0) else "（到手收入 − 额外开销）÷（工时 + 通勤时间）")
            listOf("月到手收入（元）", "每月工作额外开销（元，选填）", "每月工时", "每月通勤小时数（选填）")
                .forEachIndexed { i, label ->
                    OutlinedTextField(fields[i], { if (validAmountInput(it)) fields[i] = it },
                        Modifier.fillMaxWidth(), singleLine = true, label = { Text(label) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        shape = RoundedCornerShape(14.dp))
                }
            if (costs > 0 && costs >= salary) Text("额外开销应小于到手收入")
            if (hours + commute > 744) Text("总时长不能超过 744 小时")
            Text("保存后，轻点明细中的支出金额可切换为工作时间。按当前设置换算，不修改账单。",
                fontSize = 14.sp)
            Text(if (Ledgers.offline) "收入、开销和工时保存在本机，也会写入你导出的 JSON 备份。"
                else "收入、开销和工时会写入 JSON 备份，登录后随手记同步至自托管服务器。",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            if (pay != null) TextButton({ clearing = true }) { Text("关闭并清除时薪设置", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (clearing) ConfirmDeleteDialog(title = "关闭真实时薪？", message = "清除时薪设置，账单保持不变。",
        onDismiss = { clearing = false }, onConfirm = { state.update { it.copy(pay = null) }; close() })
}

@Composable
internal fun WorkAmount(tx: Tx, amountText: String, pay: WorkPay) {
    var time by remember(tx.id, pay) { mutableStateOf(false) }
    androidx.compose.animation.AnimatedContent(
        time, modifier = Modifier.clickable(onClickLabel = if (time) "查看金额" else "换算为工作时间") {
            time = !time
        }.padding(vertical = 9.dp), label = "金额与工时"
    ) { showTime ->
        Text(if (showTime) pay.duration(tx.amount) else amountText,
            fontSize = if (showTime) 13.sp else 15.sp,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface)
    }
}
