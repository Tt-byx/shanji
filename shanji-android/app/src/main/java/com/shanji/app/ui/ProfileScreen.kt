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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.shanji.app.data.AiUsage
import com.shanji.app.data.AppStore
import com.shanji.app.data.BackupManager
import com.shanji.app.data.BudgetStore
import com.shanji.app.data.Ledger
import com.shanji.app.data.Tx
import com.shanji.app.data.UndoEntry
import com.shanji.app.data.UndoStore
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import com.shanji.app.data.fmtAmount
import com.shanji.app.ui.common.IosAlert
import com.shanji.app.ui.common.IosDivider
import com.shanji.app.ui.common.IosFormSheetOverlay
import com.shanji.app.ui.common.IosGroup
import com.shanji.app.ui.common.IosPageTitle
import com.shanji.app.ui.common.IosProgressDialog
import com.shanji.app.ui.common.IosRow
import com.shanji.app.ui.common.IosSectionHeader
import com.shanji.app.ui.common.IosSegmented
import com.shanji.app.ui.common.IosSliderRow
import com.shanji.app.ui.common.IosSwitchRow
import com.shanji.app.ui.common.IosTextFieldRow
import com.shanji.app.ui.common.IosTextButton
import com.shanji.app.ui.theme.Amber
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
fun ProfileScreen(
    onRecurring: () -> Unit,
    onLogin: () -> Unit,
    onAiMemory: () -> Unit = {},
    // v1.26 目标实体
    onGoals: () -> Unit = {},
    // v1.27 MCP 接入（外部 Agent）
    onMcp: () -> Unit = {},
    /** v1.29 Agent 技能库 */
    onSkills: () -> Unit = {},
    /** v1.40 自动记账（监听支付通知 + 悬浮确认） */
    onCapture: () -> Unit = {}
) {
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

    // v1.21：落盘撤销快照（UndoStore，5 分钟窗口）。进页面读一次，顶部卡片给它一个入口：
    // Snackbar 只有十秒、进程被杀就没了；快照落了盘，回来还能在窗口内撤销。
    var undoEntry by remember { mutableStateOf<UndoEntry?>(null) }
    // v1.21 A17：自动同步落点。卡片要显示"上次自动同步"，进入页面静默同步后立刻回读
    var autoSyncAt by remember { mutableStateOf(com.shanji.app.data.SyncManager.lastAutoSyncAt(context)) }
    var showThreshold by remember { mutableStateOf(false) }   // A20 配套：超支提醒阈值

    // 页面进入：静默自动同步一次 + 读一次落盘撤销快照。
    // 两件事都按"进入才做一次"处理，不挂在每次重组上（SharedPreferences 读取/网络副作用不该每帧跑）。
    LaunchedEffect(Unit) {
        // 手动「立即同步」按钮保留不动：自动的不打扰、只在登录态且距上次 >5 分钟时真发请求
        // （两道闸都在 SyncManager.autoSync 内部），手动的是"现在就要"，两条路并存。
        com.shanji.app.data.SyncManager.autoSync(context, "profile")
        // autoSync 在发请求前就把 lastAutoSyncAt 写盘了，这里同步回读即是最新值
        autoSyncAt = com.shanji.app.data.SyncManager.lastAutoSyncAt(context)
        undoEntry = UndoStore.peek(context)
    }

    /**
     * 落盘撤销分派：payload 的解释权属于写入方，这里只认"语义能确定"的 kind，绝不含糊执行。
     *
     * | kind         | payload              | 撤销动作                        |
     * | txAdd        | 新增的 Tx JSON        | 逐笔 remove(id)，把刚记的删掉    |
     * | txEdit       | 修改前的 Tx JSON      | 逐笔 update(旧值)                |
     * | txDelete     | 被删的 Tx JSON        | 逐笔 add(写回)                  |
     * | import       | id 数组 / Tx 数组     | removeMany(ids)，把这批导入软删   |
     * | bulkCategory | 每行 `id|旧分类`      | 按旧分类分组 setCategory         |
     * | bulkAccount  | 每行 `id|旧账户`      | 按旧账户分组 setAccount          |
     * restore / clear：payload 是整份备份/全库快照，重放要连账户、预算、固定支出一起回滚，
     * 跨进程只剩一份 payload 做不到 → 诚实提示不支持，不猜着撤销（撤错=把账改错一次）。
     */
    fun performUndo(entry: UndoEntry) {
        // 幂等闸门：同一条快照只能执行一次（连点撤销、进程恢复后重放都要挡住）
        if (!UndoStore.markRestored(context, entry)) {
            android.widget.Toast.makeText(context, "已经撤销过了", android.widget.Toast.LENGTH_SHORT).show()
            undoEntry = null
            return
        }
        val done = runCatching {
            when (entry.kind) {
                "txAdd" -> {
                    val list = UndoStore.decodeTxs(entry.payload)
                    if (list.isEmpty()) error("payload 解析不出账单")
                    list.forEach { AppStore.store.remove(it.id) }
                }
                "txEdit" -> {
                    val list = UndoStore.decodeTxs(entry.payload)
                    if (list.isEmpty()) error("payload 解析不出账单")
                    list.forEach { AppStore.store.update(it) }
                }
                "txDelete" -> {
                    val list = UndoStore.decodeTxs(entry.payload)
                    if (list.isEmpty()) error("payload 解析不出账单")
                    // add 而不是 restore：墓碑被清过/库被重建时 restore 会静默失败，add 两种都能写回
                    list.forEach { AppStore.store.add(it) }
                }
                "import" -> {
                    // 写入方可能存 id 数组（encodeIds），也可能存整段 Tx（encodeTxs）→ 两种都认
                    val ids = UndoStore.decodeIds(entry.payload).ifEmpty {
                        UndoStore.decodeTxs(entry.payload).map { it.id }
                    }
                    if (ids.isEmpty()) error("payload 解析不出 id")
                    AppStore.store.removeMany(ids)
                }
                "bulkCategory", "bulkAccount" -> {
                    // BulkClassifyScreen 约定：每行 `id|旧值`（换行分隔）。解析不了就报不支持，
                    // 千万别退回"按 id 批量删"——那会把用户的账单删掉，是最坏的一种"撤销"。
                    val pairs = entry.payload.lineSequence().mapNotNull { line ->
                        val i = line.lastIndexOf('|')
                        if (i <= 0 || i >= line.lastIndex) null
                        else line.substring(0, i).trim() to line.substring(i + 1).trim()
                    }.filter { (id, v) -> id.isNotEmpty() && v.isNotEmpty() }.toList()
                    if (pairs.isEmpty()) error("payload 不是 id|旧值 格式")
                    // 同一个旧值合成一批：setCategory/setAccount 都是一条 UPDATE，别按行循环打库
                    val grouped = pairs.groupBy({ it.second }, { it.first })
                    if (entry.kind == "bulkCategory") {
                        grouped.forEach { (cat, ids) -> AppStore.store.setCategory(ids, cat) }
                    } else {
                        grouped.forEach { (acc, ids) -> AppStore.store.setAccount(ids, acc) }
                    }
                }
                else -> error("不支持的 kind：${entry.kind}")
            }
        }
        // 快照已被 markRestored 消费，卡片无论成败都要刷掉：留着只会让人再点一次落空
        UndoStore.clear(context)
        undoEntry = null
        if (done.isSuccess) {
            // v1.31 D2 收尾：撤销回写审计。这里原来完全没管 toolCallId——
            // 实测从「我的」顶部卡片点撤销，账撤销了但审计仍停在 accepted。
            if (entry.toolCallId.isNotBlank()) {
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    runCatching {
                        com.shanji.app.data.db.AppDatabase.getInstance(context)
                            .toolCallDao().decideByCallId(entry.toolCallId, "undone")
                        com.shanji.app.data.TodoBadge.bump()
                    }
                }
            }
            AppSnack.show(context, "已撤销刚才这一步")
        } else {
            android.widget.Toast.makeText(
                context,
                if (entry.kind == "restore" || entry.kind == "clear") "这类操作暂不支持跨进程撤销"
                else "这项撤销暂不支持",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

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
            // v1.21 账户校验：本机账户 id 集合在主线程先抓好——accounts.list 是 Compose 状态，
            // 留到 IO 线程再读属于跨线程读快照状态，没必要冒这个险
            val knownAccountIds = AppStore.accounts.list.mapTo(HashSet()) { it.id }
            importing = true
            scope.launch {
                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val text = context.contentResolver.openInputStream(uri)
                            ?.use { it.readBytes().toString(Charsets.UTF_8) }
                            ?: error("读取失败")
                        // 传账户表：account_id 指向本机不存在的账户时归到「未指定」并计数
                        // （跨设备导入几乎必然碰上，闷声兜底成「现金」等于账目悄悄错位）
                        BackupManager.parseCsv(text, knownAccountIds = knownAccountIds)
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
                        val fresh = res.txs.filter { it.id !in existing }
                        if (fresh.isEmpty()) {
                            android.widget.Toast.makeText(
                                context, "没有新账单", android.widget.Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            pendingCsv = res to fresh
                        }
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

val loggedIn = remember(authVersion) {
        com.shanji.app.data.SyncManager.isLoggedIn(context)
    }
    var syncing by remember { mutableStateOf(false) }
    var showResync by remember { mutableStateOf(false) }
    val cloudEmpty = remember(
        authVersion,
        com.shanji.app.data.SyncManager.revision.value
    ) {
        com.shanji.app.data.SyncManager.cloudEmptyHint(context)
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
    ) {
        Box(Modifier.padding(horizontal = 16.dp)) { IosPageTitle("我的") }

        // 落盘撤销：只留一行「发生了什么」+ 两个动作，不自动回滚
        undoEntry?.let { entry ->
            IosSectionHeader("刚刚")
            IosGroup {
                IosRow(
                    title = entry.label,
                    trailing = {
                        IosTextButton("撤销") { performUndo(entry) }
                        IosTextButton(
                            "忽略",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        ) {
                            UndoStore.clear(context)
                            undoEntry = null
                        }
                    }
                )
            }
        }

        IosSectionHeader("云同步")
        if (!loggedIn) {
            IosGroup {
                IosRow("登录 / 注册", chevron = true, onClick = onLogin)
            }
        } else {
            val last = com.shanji.app.data.SyncManager.lastSyncAt(context)
            IosGroup {
                IosRow(
                    "账号",
                    value = com.shanji.app.data.SyncManager.username(context)
                )
                IosDivider()
                IosRow(
                    "立即同步",
                    value = if (syncing) "同步中…" else null,
                    chevron = true,
                    onClick = {
                        if (!syncing) {
                            syncing = true
                            scope.launch {
                                val r = com.shanji.app.data.SyncManager.syncNow(context)
                                syncing = false
                                val msg = r.fold(
                                    { "已同步：推送 ${it.pushed} / 拉取 ${it.pulled}" },
                                    { "同步失败：" + (it.message ?: "网络错误") }
                                )
                                android.widget.Toast.makeText(
                                    context, msg, android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                )
                IosDivider()
                IosRow(
                    "上次同步",
                    value = if (last > 0) fmtSyncTime(last) else "尚未同步"
                )
                IosDivider()
                IosRow(
                    "重传本机数据",
                    value = if (cloudEmpty) "本机 ${txs.size} 笔" else null,
                    chevron = true,
                    trailing = {
                        if (cloudEmpty) {
                            Box(
                                Modifier.size(7.dp)
                                    .background(Amber, RoundedCornerShape(999.dp))
                            )
                        }
                    },
                    onClick = { showResync = true }
                )
                IosDivider()
                IosRow(
                    "退出登录",
                    titleColor = Red,
                    onClick = {
                        com.shanji.app.data.SyncManager.logout(context)
                        authVersion++
                        android.widget.Toast.makeText(
                            context, "已退出登录", android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            }
        }

        IosSectionHeader("总览")
        IosGroup {
            Row(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
                StatItem("${txs.size}", "笔数", Modifier.weight(1f))
                StatItem("¥${fmtAmount(summary.expense)}", "支出", Modifier.weight(1f))
                StatItem("¥${fmtAmount(summary.income)}", "收入", Modifier.weight(1f))
            }
        }

        IosSectionHeader("设置")
        IosGroup {
            val themeLabel = when (com.shanji.app.ui.theme.ThemeMode.get(context)) {
                com.shanji.app.ui.theme.ThemeMode.LIGHT -> "浅色"
                com.shanji.app.ui.theme.ThemeMode.DARK -> "深色"
                else -> "跟随系统"
            }
            IosRow("外观", value = themeLabel, chevron = true, onClick = { showTheme = true })
            IosDivider()
            IosRow("预算", chevron = true, onClick = { showBudget = true })
            IosDivider()
            IosRow("目标", chevron = true, onClick = onGoals)
            IosDivider()
            IosRow(
                "超支提醒",
                value = "${(com.shanji.app.data.AppStore.budgets.threshold(context) * 100).roundToInt()}%",
                chevron = true,
                onClick = { showThreshold = true }
            )
        }

        IosSectionHeader("智能")
        IosGroup {
            IosRow(
                "自动记账",
                value = if (com.shanji.app.capture.CapturePrefs.canListen(context)) "开" else "关",
                chevron = true,
                onClick = onCapture
            )
            IosDivider()
            IosRow("固定支出", chevron = true, onClick = onRecurring)
            IosDivider()
            IosRow("AI 助手", chevron = true, onClick = { showAiSettings = true })
            IosDivider()
            IosRow(
                "AI 主动提醒",
                value = if (com.shanji.app.data.ProactiveAi.enabled(context)) "开" else "关",
                chevron = true,
                onClick = { showNotify = true }
            )
            IosDivider()
            IosRow("MCP 接入", chevron = true, onClick = onMcp)
            IosDivider()
            IosRow("Agent 技能", chevron = true, onClick = onSkills)
        }

        IosSectionHeader("数据")
        IosGroup {
            IosRow("数据管理", chevron = true, onClick = { showData = true })
        }

        Spacer(Modifier.height(96.dp))
    }
if (showResync) {
        IosAlert(
            title = "重新上传本机 ${txs.size} 笔？",
            confirmText = "上传",
            onConfirm = {
                showResync = false
                if (!syncing) {
                    syncing = true
                    scope.launch {
                        val r = com.shanji.app.data.SyncManager
                            .syncNow(context, fullResync = true)
                        syncing = false
                        val msg = r.fold(
                            { "已上传：推送 ${it.pushed} / 拉取 ${it.pulled}" },
                            { "上传失败：" + (it.message ?: "网络错误") }
                        )
                        android.widget.Toast.makeText(
                            context, msg, android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            },
            onDismiss = { showResync = false }
        )
    }

    if (showData) {
        IosFormSheetOverlay(
            title = "数据",
            onDismiss = { showData = false },
            leadingText = "关闭"
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                IosGroup {
                    IosRow("导出数据", chevron = true) {
                        showData = false
                        exportLauncher.launch("闪记账单_" + java.time.LocalDate.now() + ".json")
                    }
                    IosDivider()
                    IosRow("导出表格", chevron = true) {
                        showData = false
                        csvLauncher.launch("闪记账单_" + java.time.LocalDate.now() + ".csv")
                    }
                    IosDivider()
                    IosRow("导入表格", chevron = true) {
                        showData = false
                        csvImportLauncher.launch(
                            arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*")
                        )
                    }
                    IosDivider()
                    IosRow("恢复备份", chevron = true) {
                        showData = false
                        importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    }
                }
                IosSectionHeader("危险操作")
                IosGroup {
                    IosRow("载入演示数据", titleColor = Red) {
                        showData = false
                        confirmDemo = true
                    }
                    IosDivider()
                    IosRow("清空全部数据", titleColor = Red) {
                        showData = false
                        confirmClear = true
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showNotify) {
        var notifyOn by remember {
            mutableStateOf(com.shanji.app.data.ProactiveAi.enabled(context))
        }
        IosFormSheetOverlay(
            title = "AI 主动提醒",
            onDismiss = { showNotify = false },
            leadingText = "关闭"
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                IosSectionHeader("提醒")
                IosGroup {
                    IosSwitchRow("允许主动提醒", notifyOn) {
                        notifyOn = it
                        com.shanji.app.data.ProactiveAi.setEnabled(context, it)
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showBudget) {
        // 与统计页预算卡空态共用同一份实现（BudgetCard.kt）
        BudgetDialog(onDismiss = { showBudget = false })
    }

    if (showThreshold) {
        // 阈值是连续可调项：拖动就地落盘（SharedPreferences.apply 很轻），不设「保存」按钮
        var th by remember {
            mutableStateOf(com.shanji.app.data.AppStore.budgets.threshold(context))
        }
        val pct = (th * 100).roundToInt()
        IosFormSheetOverlay(
            title = "超支提醒",
            onDismiss = { showThreshold = false },
            leadingText = "关闭"
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                IosSectionHeader("提醒线")
                IosGroup {
                    // 滑杆行自带「标签 + 当前值」，原来单独一行 IosRow("预算用到", "$pct%") 就重复了，去掉。
                    // 拖动是连续的，落盘前先按 0.1 取整并夹紧，避免写出 0.8732 这种脏值（原逻辑不变）。
                    IosSliderRow(
                        label = "预算用到",
                        valueLabel = "$pct%",
                        value = th.toFloat(),
                        range = com.shanji.app.data.BudgetStore.THRESHOLD_MIN.toFloat()..
                            com.shanji.app.data.BudgetStore.THRESHOLD_MAX.toFloat(),
                        steps = 14
                    ) { v ->
                        val nv = (Math.round(v * 10) / 10.0)
                            .coerceIn(
                                com.shanji.app.data.BudgetStore.THRESHOLD_MIN,
                                com.shanji.app.data.BudgetStore.THRESHOLD_MAX
                            )
                        if (nv != th) {
                            th = nv
                            com.shanji.app.data.AppStore.budgets
                                .setThreshold(context, nv)
                        }
                    }
                    // 滑杆不画刻度，两端各标一下范围
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                        Text(
                            "50%", fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "200%", fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showAiSettings) {
        AiSettingsDialog(
            onDismiss = { showAiSettings = false },
            // 先关弹窗再跳「AI 记忆」页，返回时不会又看到一层弹窗
            onOpenMemory = { showAiSettings = false; onAiMemory() }
        )
    }

    if (showTheme) {
        val current = com.shanji.app.ui.theme.ThemeMode.get(context)
        IosFormSheetOverlay(
            title = "外观",
            onDismiss = { showTheme = false },
            leadingText = "关闭"
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                IosSectionHeader("主题")
                IosGroup {
                    listOf(
                        com.shanji.app.ui.theme.ThemeMode.SYSTEM to "跟随系统",
                        com.shanji.app.ui.theme.ThemeMode.LIGHT to "浅色",
                        com.shanji.app.ui.theme.ThemeMode.DARK to "深色"
                    ).forEachIndexed { i, (mode, label) ->
                        IosRow(
                            label,
                            trailing = {
                                if (current == mode) {
                                    Text(
                                        "✓",
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = com.shanji.app.ui.theme.Primary
                                    )
                                }
                            },
                            onClick = {
                                com.shanji.app.ui.theme.ThemeMode.set(context, mode)
                                showTheme = false
                            }
                        )
                        if (i < 2) IosDivider()
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (confirmDemo) {
        IosAlert(
            title = "覆盖全部账单并载入演示？",
            confirmText = "载入",
            destructive = true,
            onConfirm = {
                AppStore.store.seedDemo()
                confirmDemo = false
            },
            onDismiss = { confirmDemo = false }
        )
    }

    if (confirmClear) {
        IosAlert(
            title = "清空全部 ${txs.size} 笔账单？",
            confirmText = "清空",
            destructive = true,
            onConfirm = {
                // A7：清空前留内存快照 → Snackbar 撤销时 replaceAll 写回（只清账单）
                clearSnapshot = txs.toList()
                confirmClear = false
                // v1.31 #14：按实际结果报。部分成功（锁定月保留）不能说成"清空失败"
                AppStore.store.clear { r ->
                    if (r.affected > 0) {
                        AppSnack.show(
                            context,
                            if (r.blocked > 0) "已清空 ${r.affected} 笔 · 保留 ${r.blocked} 笔"
                            else "已清空 ${r.affected} 笔",
                            "撤销"
                        ) {
                            clearSnapshot?.let { snap -> AppStore.store.replaceAll(snap) }
                            clearSnapshot = null
                        }
                    } else {
                        AppSnack.show(context, "已结账月份的 ${r.blocked} 笔没有清空")
                    }
                }
            },
            onDismiss = { confirmClear = false }
        )
    }

    if (importing) {
        IosProgressDialog("正在导入")
    }
pendingImport?.let { backup ->
        IosAlert(
            title = "恢复 ${backup.txs.size} 笔账单？",
            confirmText = "恢复",
            destructive = true,
            onConfirm = {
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
            },
            onDismiss = { pendingImport = null }
        )
    }

    pendingCsv?.let { (res, fresh) ->
        val detail = buildString {
            append("${res.total} 行")
            if (res.failedCount > 0) append(" · 无法识别 ${res.failedCount}")
            if (res.unknownAccountRows > 0) append(" · 未指定账户 ${res.unknownAccountRows}")
        }
        IosAlert(
            title = "导入 ${fresh.size} 笔？",
            message = detail,
            confirmText = "导入",
            onConfirm = {
                pendingCsv = null
                // v1.31 N2：导入提示按**实际写进库**的条数报
                AppStore.store.addAll(fresh) { r ->
                    if (r.affected > 0) {
                        val importedIds = r.affectedIds
                        // A7：记下本次导入的 id，撤销 = 批量软删这批（墓碑保留，可同步传播）
                        val importUndo = UndoEntry(
                            kind = "import",
                            label = "已导入 ${r.affected} 笔账单",
                            payload = UndoStore.encodeIds(importedIds),
                            at = System.currentTimeMillis()
                        )
                        UndoStore.put(context, importUndo)
                        undoEntry = importUndo
                        AppSnack.show(context, "已导入 ${r.affected} 笔账单", "撤销") {
                            AppStore.store.removeMany(importedIds)
                            // Snackbar 撤销 = 同一件事，落盘快照同步作废
                            UndoStore.clear(context)
                            undoEntry = null
                        }
                    } else {
                        AppSnack.show(context, "没有导入任何账单")
                    }
                    if (r.blocked > 0) android.widget.Toast.makeText(
                        context, "已结账月份的 ${r.blocked} 行没有导入",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            },
            onDismiss = { pendingCsv = null }
        )
    }
}

/** 毫秒时间戳 → 统一日期时刻口径（v1.39：原来与其它页面各写各的格式） */
private fun fmtSyncTime(ms: Long): String = com.shanji.app.ui.common.dateTimeLabel(
    java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
)

/** 毫秒 → 秒（保留 1 位小数）；AI 调用明细的「均 X.Xs」「X.Xs」共用。 */
private fun fmtAiSeconds(ms: Long): String =
    String.format(java.util.Locale.US, "%.1f", ms / 1000.0)

/** 毫秒时间戳 → 统一的「月日 时刻」口径（v1.39 与全 App 一起收口） */
private fun fmtAiCallTime(ms: Long): String = com.shanji.app.ui.common.dateTimeLabel(
    java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
)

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
 * AI 助手：说话风格 + 我的目标 +「我教过它什么」入口 + 本月调用。
 * 原「接口地址/API Key/模型名」三件套是废弃的端侧识别配置——文本 AI 从不读它，
 * 图片识别也已确定走服务器，留着只会让用户白填一次 401。
 */
@Composable
private fun AiSettingsDialog(onDismiss: () -> Unit, onOpenMemory: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("shanji_prefs", android.content.Context.MODE_PRIVATE)
    }
    // AI 人设（作用于对话/洞察/月报）
    var persona by remember { mutableStateOf(prefs.getString("ai_persona", null) ?: "") }
    // 我的目标（T-4 配套）：一句话约束 AI 的回答方向；只存本机，随请求带给 AI
    var goal by remember { mutableStateOf(prefs.getString("ai_user_goal", null) ?: "") }

    IosFormSheetOverlay(
        title = "AI 助手",
        onDismiss = onDismiss,
        leadingText = "关闭"
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            IosSectionHeader("说话风格")
            IosGroup {
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    val idx = when (persona) {
                        "gentle" -> 1
                        "savage" -> 2
                        else -> 0
                    }
                    IosSegmented(listOf("默认", "温和", "毒舌"), idx) { i ->
                        persona = listOf("", "gentle", "savage")[i]
                        prefs.edit().putString("ai_persona", persona.ifBlank { null }).apply()
                    }
                }
            }

            IosSectionHeader("我的目标")
            IosGroup {
                IosTextFieldRow("目标", goal, "如 这个月存 500") {
                    // 60 字上限 + 立即写盘：没有「保存」按钮，关掉也不丢
                    val text = it.take(60)
                    goal = text
                    prefs.edit().putString("ai_user_goal", text).apply()
                }
            }

            IosSectionHeader("记忆")
            IosGroup {
                IosRow("我教过它什么", chevron = true) {
                    onDismiss()
                    onOpenMemory()
                }
            }

            IosSectionHeader("本月调用")
            IosGroup {
                val (aiTotal, aiFail) = AiUsage.current(context)
                IosRow("调用", value = "$aiTotal 次")
                IosDivider()
                IosRow("失败", value = "$aiFail 次")
                // v1.25：token / 成本维度（服务端 usage 回传，客户端按月累计）
                val (pt, ct) = AiUsage.monthlyTokens(context)
                if (pt + ct > 0) {
                    IosDivider()
                    IosRow("Token", value = "$pt 入 / $ct 出")
                }
            }

            val eps = AiUsage.endpoints(context)
            if (eps.isNotEmpty()) {
                IosSectionHeader("端点")
                IosGroup {
                    eps.forEachIndexed { i, s ->
                        IosRow(
                            s.label,
                            value = "${s.total} 次" +
                                if (s.tokens > 0) " · ${s.tokens} tokens" else ""
                        )
                        if (i < eps.lastIndex) IosDivider()
                    }
                }
            }

            val recentCalls = AiUsage.recent(context, 8)
            if (recentCalls.isNotEmpty()) {
                IosSectionHeader("最近")
                IosGroup {
                    recentCalls.forEachIndexed { i, e ->
                        IosRow(
                            AiUsage.label(e.ep),
                            value = (if (e.ok) "成功" else "失败") + " · " +
                                fmtAiSeconds(e.ms) + "s",
                            valueColor = if (e.ok) MaterialTheme.colorScheme.onSurfaceVariant else Red
                        )
                        if (i < recentCalls.lastIndex) IosDivider()
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}
