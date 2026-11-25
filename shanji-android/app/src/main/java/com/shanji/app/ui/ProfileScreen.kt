package com.shanji.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AppStore
import com.shanji.app.data.BackupManager
import com.shanji.app.data.Ledger
import com.shanji.app.data.Tx
import kotlinx.coroutines.launch
import com.shanji.app.data.fmtAmount
import com.shanji.app.ui.theme.Bg
import com.shanji.app.ui.theme.BorderSubtle
import com.shanji.app.ui.theme.Red
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight

@Composable
fun ProfileScreen(onRecurring: () -> Unit = {}, onLogin: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val txs = AppStore.store.txs
    val summary = remember(AppStore.version.value) { Ledger.summary(txs) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDemo by remember { mutableStateOf(false) }
    var showAiSettings by remember { mutableStateOf(false) }
    var showNotify by remember { mutableStateOf(false) }
    var showTheme by remember { mutableStateOf(false) }
    var showBudget by remember { mutableStateOf(false) }
    var showData by remember { mutableStateOf(false) }   // H7：导出/导入/清空收进「数据」二级页
    // 登录态变化时触发重组（logout/login 后立即刷新卡片）
    var authVersion by remember { mutableStateOf(0) }

    var pendingImport by remember { mutableStateOf<BackupManager.BackupData?>(null) }
    // CSV 导入：解析结果 to 新账单（含失败行计数与样例）
    var pendingCsv by remember { mutableStateOf<Pair<BackupManager.CsvParseResult, List<Tx>>?>(null) }
    // D5：读文件+解析是重活，解析期间给 loading 态，主线程不冻结
    var importing by remember { mutableStateOf(false) }
    // A7：清空前的账单快照，供 Snackbar「撤销」写回——只存内存（撤销窗口仅几秒，进程被杀就放弃）
    var clearSnapshot by remember { mutableStateOf<List<Tx>?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(AppStore.store.exportJson().toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                android.widget.Toast.makeText(
                    context,
                    "已导出 ${txs.size} 笔账单及账户/预算/固定支出",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
                .onFailure { android.widget.Toast.makeText(context, "导出失败", android.widget.Toast.LENGTH_SHORT).show() }
        }
    }

    val csvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use {
                    // utf-8-sig：写入 BOM，Excel 打开中文不乱码
                    it.write("\uFEFF".toByteArray(Charsets.UTF_8) + BackupManager.toCsv(txs).toByteArray(Charsets.UTF_8))
                }
            }.onSuccess { android.widget.Toast.makeText(context, "已导出 CSV（${txs.size} 笔）", android.widget.Toast.LENGTH_SHORT).show() }
                .onFailure { android.widget.Toast.makeText(context, "导出失败", android.widget.Toast.LENGTH_SHORT).show() }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            // D5：回调只发起，读取/解析丢 IO——几 MB 备份不再冻结主线程数秒
            importing = true
            scope.launch {
                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val text = context.contentResolver.openInputStream(uri)
                            ?.use { it.readBytes().toString(Charsets.UTF_8) }
                            ?: error("读取失败")
                        BackupManager.parseJson(text)
                    }
                }
                importing = false
                r.onSuccess { pendingImport = it }
                    .onFailure {
                        android.widget.Toast.makeText(context, "备份文件解析失败", android.widget.Toast.LENGTH_SHORT).show()
                    }
            }
        }
    }

    // CSV 导入（补齐 导出→导入 闭环）：按 ID 去重，只新增不覆盖
    val csvImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            importing = true
            scope.launch {
                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val text = context.contentResolver.openInputStream(uri)
                            ?.use { it.readBytes().toString(Charsets.UTF_8) }
                            ?: error("读取失败")
                        BackupManager.parseCsv(text)
                    }
                }
                importing = false
                r.onSuccess { res ->
                    if (res.total == 0) {
                        android.widget.Toast.makeText(context, "表格里没有数据行", android.widget.Toast.LENGTH_SHORT).show()
                    } else if (res.txs.isEmpty()) {
                        // 全部行都解析失败：给出失败原因样例
                        android.widget.Toast.makeText(
                            context, "没读到账单：" + (res.failed.firstOrNull() ?: "格式无法识别"),
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    } else {
                        val existing = txs.mapTo(HashSet()) { it.id }
                        pendingCsv = res to res.txs.filter { it.id !in existing }
                    }
                }.onFailure {
                    // 表头不认识等：message 已是给用户看的完整提示
                    android.widget.Toast.makeText(
                        context, it.message ?: "CSV 解析失败，检查文件格式",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            // U-P0：补滚动容器——小屏/大字体下「AI 主动提醒」「数据管理」曾永久掉出屏幕
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 16.dp)) {
            Text("我的", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }

        // 云同步状态卡
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                val loggedIn = remember(authVersion) { com.shanji.app.data.SyncManager.isLoggedIn(context) }
                if (!loggedIn) {
                    Text("云同步", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = onLogin,
                        shape = RoundedCornerShape(20.dp),
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = com.shanji.app.ui.theme.Primary
                        )
                    ) { Text("登录 / 注册", fontSize = 14.sp) }
                } else {
                    var syncing by remember { mutableStateOf(false) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            com.shanji.app.data.SyncManager.username(context),
                            fontSize = 15.sp, fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            if (!syncing) {
                                syncing = true
                                scope.launch {
                                    val r = com.shanji.app.data.SyncManager.syncNow(context)
                                    syncing = false
                                    val msg = r.fold(
                                        { "同步完成：推送 ${it.pushed} / 拉取 ${it.pulled}" },
                                        { "同步失败：" + (it.message ?: "网络错误") }
                                    )
                                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                                }
                            }
                        }) {
                            Text(if (syncing) "同步中…" else "立即同步", color = com.shanji.app.ui.theme.Primary)
                        }
                        TextButton(onClick = {
                            com.shanji.app.data.SyncManager.logout(context)
                            authVersion++
                            android.widget.Toast.makeText(context, "已退出登录（本地数据保留）", android.widget.Toast.LENGTH_SHORT).show()
                        }) { Text("退出", color = Red) }
                    }
                    val last = com.shanji.app.data.SyncManager.lastSyncAt(context)
                    Text(
                        if (last > 0) "上次同步：" + java.time.Instant.ofEpochMilli(last)
                            .atZone(java.time.ZoneId.systemDefault())
                            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                        else "尚未同步过",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    StatItem("${txs.size}", "累计笔数", Modifier.weight(1f))
                    StatItem("¥${fmtAmount(summary.expense)}", "累计支出", Modifier.weight(1f))
                    StatItem("¥${fmtAmount(summary.income)}", "累计收入", Modifier.weight(1f))
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column {
                MenuItem("外观") { showTheme = true }
                HorizontalDivider(color = MaterialTheme.colorScheme.background)
                MenuItem("预算设置") { showBudget = true }
                HorizontalDivider(color = MaterialTheme.colorScheme.background)
                MenuItem("固定支出（周期/订阅）") { onRecurring() }
                HorizontalDivider(color = MaterialTheme.colorScheme.background)
                MenuItem("AI 助手") { showAiSettings = true }
                HorizontalDivider(color = MaterialTheme.colorScheme.background)
                MenuItem("AI 主动提醒") { showNotify = true }
                HorizontalDivider(color = MaterialTheme.colorScheme.background)
                // H7：10 个菜单一屏放不下，导出/导入/恢复/清空收进「数据」二级页
                MenuItem("数据管理") { showData = true }
            }
        }
    }

    // 「数据」二级页：导出/导入/恢复/演示/清空都在这里
    if (showData) {
        AlertDialog(
            onDismissRequest = { showData = false },
            title = { Text("数据") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    MenuItem("导出数据 (JSON)") {
                        showData = false
                        exportLauncher.launch("闪记账单_" + java.time.LocalDate.now() + ".json")
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.background)
                    MenuItem("导出表格 (CSV)") {
                        showData = false
                        csvLauncher.launch("闪记账单_" + java.time.LocalDate.now() + ".csv")
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.background)
                    MenuItem("导入表格 (CSV)") {
                        showData = false
                        csvImportLauncher.launch(
                            arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*")
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.background)
                    MenuItem("恢复备份") {
                        showData = false
                        importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.background)
                    // U10：载入演示会覆盖全部账单，破坏等级与清空同级 → 标 danger
                    MenuItem("载入演示数据（覆盖全部账单）", danger = true) { showData = false; confirmDemo = true }
                    HorizontalDivider(color = MaterialTheme.colorScheme.background)
                    MenuItem("清空全部数据", danger = true) { showData = false; confirmClear = true }
                }
            },
            confirmButton = { TextButton(onClick = { showData = false }) { Text("关闭") } }
        )
    }

    if (showNotify) {
        var notifyOn by remember { mutableStateOf(com.shanji.app.data.ProactiveAi.enabled(context)) }
        AlertDialog(
            onDismissRequest = { showNotify = false },
            title = { Text("AI 主动提醒") },
            text = {
                Column {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("开启主动提醒", fontSize = 15.sp)
                        Switch(
                            checked = notifyOn,
                            onCheckedChange = {
                                notifyOn = it
                                com.shanji.app.data.ProactiveAi.setEnabled(context, it)
                            }
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "每周一早上推一条周报；每天检查预算超支、没分类的账单、订阅到期扣款，" +
                            "到点用通知栏提醒你。关掉后不再推送。",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showNotify = false }) { Text("完成") } }
        )
    }

    if (showBudget) {
        // 与统计页预算卡空态共用同一份实现（BudgetCard.kt）
        BudgetDialog(onDismiss = { showBudget = false })
    }
    if (showAiSettings) {
        AiSettingsDialog(onDismiss = { showAiSettings = false })
    }
    if (showTheme) {
        val current = com.shanji.app.ui.theme.ThemeMode.get(context)
        AlertDialog(
            onDismissRequest = { showTheme = false },
            title = { Text("外观") },
            text = {
                Column {
                    listOf(
                        com.shanji.app.ui.theme.ThemeMode.SYSTEM to "跟随系统",
                        com.shanji.app.ui.theme.ThemeMode.LIGHT to "浅色",
                        com.shanji.app.ui.theme.ThemeMode.DARK to "深色"
                    ).forEach { (mode, label) ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                com.shanji.app.ui.theme.ThemeMode.set(context, mode)
                                showTheme = false
                            }.padding(vertical = 12.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            Text(label, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            if (current == mode) Text("✓", color = com.shanji.app.ui.theme.Primary, fontSize = 16.sp)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showTheme = false }) { Text("关闭") } }
        )
    }
    if (confirmDemo) {
        AlertDialog(
            onDismissRequest = { confirmDemo = false },
            title = { Text("载入演示数据") },
            text = { Text("会覆盖当前全部账单，继续？") },
            confirmButton = {
                TextButton(onClick = {
                    AppStore.store.seedDemo(); confirmDemo = false
                }) { Text("继续") }
            },
            dismissButton = { TextButton(onClick = { confirmDemo = false }) { Text("取消") } }
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空全部数据") },
            // U10：说清实际范围——只清账单，预算/账户/固定支出保留
            text = { Text("将清空全部 ${txs.size} 笔账单（预算/账户/固定支出保留），清空后几秒内可点撤销，建议先导出备份。") },
            confirmButton = {
                TextButton(onClick = {
                    // A7：清空前留内存快照 → Snackbar 撤销时 replaceAll 写回（只清账单，故快照只含账单）
                    clearSnapshot = txs.toList()
                    AppStore.store.clear()
                    confirmClear = false
                    AppSnack.show(context, "已清空 ${clearSnapshot?.size ?: 0} 笔账单", "撤销") {
                        clearSnapshot?.let { snap -> AppStore.store.replaceAll(snap) }
                        clearSnapshot = null
                    }
                }) {
                    Text("清空", color = Red)
                }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } }
        )
    }
    // D5：解析中给进度提示（读取+解析在 IO，用户不面对无响应的界面）
    if (importing) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("正在导入…") },
            text = { Text("读取并解析文件中，账单多的话稍等一下。") },
            confirmButton = {}
        )
    }
    pendingImport?.let { backup ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("恢复备份") },
            text = {
                // v1 旧备份没有这三类 → 只恢复账单、其余保持现状；v2 才按 id 写入
                val extra = if (backup.accounts.isEmpty() && backup.budgets.isEmpty() && backup.fixeds.isEmpty())
                    "。这是旧版备份（不含账户/预算/固定支出），这三类保持现状。"
                else
                    "，并按 id 覆盖/写入 ${backup.accounts.size} 个账户、" +
                        "${backup.budgets.size} 条预算、${backup.fixeds.size} 条固定支出。继续？"
                Text("备份含 ${backup.txs.size} 笔账单，恢复会覆盖当前全部账单（${txs.size} 笔）$extra")
            },
            confirmButton = {
                TextButton(onClick = {
                    // A7 撤销用快照只存内存：Snackbar 只有几秒，进程被杀就放弃（可再导一次备份）
                    val snap = BackupManager.BackupV2(
                        txs = AppStore.store.txs.toList(),
                        accounts = AppStore.accounts.list.toList(),
                        budgets = AppStore.budgets.list.toList(),
                        fixeds = AppStore.recurring.list.toList()
                    )
                    // 账单整体替换；账户/预算/固定支出按 id upsert（A2），各自观察流回刷 UI
                    AppStore.store.replaceAll(backup.txs)
                    AppStore.accounts.restoreAll(backup.accounts)
                    AppStore.budgets.restoreAll(backup.budgets)
                    AppStore.recurring.addAll(backup.fixeds)
                    pendingImport = null
                    AppSnack.show(context, "已恢复 ${backup.txs.size} 笔账单", "撤销") {
                        // 撤销 = 把恢复前快照 replaceAll 写回去（含把恢复新增的行软删掉）
                        AppStore.store.replaceAll(snap.txs)
                        AppStore.accounts.replaceAll(snap.accounts)
                        AppStore.budgets.replaceAll(snap.budgets)
                        AppStore.recurring.replaceAll(snap.fixeds)
                    }
                }) { Text("恢复") }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("取消") } }
        )
    }
    pendingCsv?.let { (res, fresh) ->
        AlertDialog(
            onDismissRequest = { pendingCsv = null },
            title = { Text("导入 CSV") },
            text = {
                val dup = res.txs.size - fresh.size
                Column {
                    Text(
                        "读到 ${res.total} 行 · 成功 ${res.txs.size} 行" +
                            if (res.failedCount > 0) " · ${res.failedCount} 行无法识别" else ""
                    )
                    if (res.failedCount > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            res.failed.take(2).joinToString("\n"),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        when {
                            fresh.isEmpty() -> "${res.txs.size} 笔账单都已存在（按 ID 去重），没有新账单可导入。"
                            dup > 0 -> "其中 ${fresh.size} 笔是新的。按 ID 去重，已有的 $dup 笔不会重复导入，也不会覆盖现有账单。"
                            else -> "其中 ${fresh.size} 笔是新的，可导入。"
                        }
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = fresh.isNotEmpty(), onClick = {
                    AppStore.store.addAll(fresh)
                    pendingCsv = null
                    // A7：记下本次导入的 id，撤销 = 批量软删这批（墓碑保留，可同步传播）
                    val importedIds = fresh.map { it.id }
                    AppSnack.show(context, "已导入 ${importedIds.size} 笔账单", "撤销") {
                        AppStore.store.removeMany(importedIds)
                    }
                }) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { pendingCsv = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun StatItem(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MenuItem(label: String, danger: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label, fontSize = 15.sp, fontWeight = FontWeight.Medium,
            color = if (danger) Red else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Icon(
            androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline
        )
    }
}

/**
 * AI 助手：只保留「说话风格」（作用于对话/洞察/月报，走服务器中转零配置）。
 * 原「接口地址/API Key/模型名」三件套是废弃的端侧识别配置——文本 AI 从不读它，
 * 图片识别也已确定走服务器，留着只会让用户白填一次 401（见优化建议 2.1/3.8）。
 */
@androidx.compose.runtime.Composable
private fun AiSettingsDialog(onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // AI 人设（作用于对话/洞察/月报）
    var persona by remember {
        mutableStateOf(
            context.getSharedPreferences("shanji_prefs", android.content.Context.MODE_PRIVATE)
                .getString("ai_persona", null) ?: ""
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("AI 助手") },
        text = {
            Column {
                Text("说话风格", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("" to "默认", "gentle" to "温和", "savage" to "毒舌").forEach { (key, label) ->
                        val selected = persona == key
                        Text(
                            label, fontSize = 13.sp,
                            color = if (selected) androidx.compose.ui.graphics.Color.White
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .background(
                                    if (selected) com.shanji.app.ui.theme.Primary
                                    else MaterialTheme.colorScheme.surfaceVariant,
                                    RoundedCornerShape(999.dp)
                                )
                                .clickable {
                                    persona = key
                                    context.getSharedPreferences("shanji_prefs", android.content.Context.MODE_PRIVATE)
                                        .edit().putString("ai_persona", key.ifBlank { null }).apply()
                                }
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                // AI 使用统计（本月调用/失败次数，AiClient 全入口计数）
                val (aiTotal, aiFail) = com.shanji.app.data.AiUsage.current(context)
                Text("本月 AI 调用 $aiTotal 次" + (if (aiFail > 0) " · 失败 $aiFail 次" else ""),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Text(
                    "对话、统计洞察、月报均由服务器 AI 生成，无需任何配置。",
                    fontSize = 12.sp, lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成") }
        }
    )
}
