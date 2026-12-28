package com.shanji.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.BuildConfig
import com.shanji.app.data.AiUsage
import com.shanji.app.data.AppStore
import com.shanji.app.data.BackupManager
import com.shanji.app.data.BookRestore
import com.shanji.app.data.Ledgers
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.BudgetStore
import com.shanji.app.data.Ledger
import com.shanji.app.data.PrivacyChoice
import com.shanji.app.data.ProactiveAi
import com.shanji.app.data.Tx
import com.shanji.app.data.UndoEntry
import com.shanji.app.data.UndoStore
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
import com.shanji.app.ui.common.IosTextButton
import com.shanji.app.ui.common.IosTextFieldRow
import com.shanji.app.ui.theme.Amber
import com.shanji.app.ui.theme.Red
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private enum class ExportType { JSON, CSV }

@Composable
fun ProfileScreen(
    onRecurring: () -> Unit,
    onLogin: () -> Unit,
    onPrivacy: () -> Unit,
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
    val ledger = remember { Ledgers.id(context) }
    val db = remember { AppDatabase.getInstance(context) }
    val store = remember { AppStore.store }
    val txs = store.txs
    fun active() = ledger == Ledgers.id(context) && store === AppStore.store && db === AppDatabase.getInstance(context)
    var plainTarget by rememberSaveable { mutableStateOf<String?>(null) }
    fun takePlainTarget(): Boolean {
        val valid = active() && plainTarget == ledger
        plainTarget = null
        if (!valid) AppSnack.show(context, "账本已切换，请重新选择文件")
        return valid
    }
    val summary = remember(AppStore.version.value) { Ledger.summary(txs) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDemo by remember { mutableStateOf(false) }
    var showAiSettings by remember { mutableStateOf(false) }
    var showNotify by rememberSaveable { mutableStateOf(false) }
    val optional = PrivacyChoice.optional(context)
    var notifyOn by remember(optional) { mutableStateOf(optional && ProactiveAi.enabled(context)) }
    fun setReminders(on: Boolean) {
        ProactiveAi.setEnabled(context, on)
        notifyOn = on
    }
    val reminderTitle = if (com.shanji.app.data.Ledgers.offline) "账本提醒" else "AI 主动提醒"
    val backupPrefs = remember { context.getSharedPreferences(Ledgers.key(context, "shanji_export"), android.content.Context.MODE_PRIVATE) }
    var lastExport by remember { mutableStateOf(backupPrefs.getLong("json_last_export", 0L)) }
    var exportType by remember { mutableStateOf<ExportType?>(null) }
    var showTheme by remember { mutableStateOf(false) }
    var showBudget by remember { mutableStateOf(false) }
    var showData by remember { mutableStateOf(false) }   // H7：导出/导入/清空收进「数据」二级页
    var rollback by remember { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<BackupManager.BackupData?>(null) }
    // CSV 导入：解析结果 to 新账单（含失败行计数与样例）
    var pendingCsv by remember { mutableStateOf<Pair<BackupManager.CsvParseResult, List<Tx>>?>(null) }
    // D5：读文件+解析是重活，解析期间给 loading 态，主线程不冻结
    var importing by remember { mutableStateOf(false) }
    fun noteExport() {
        lastExport = System.currentTimeMillis()
        backupPrefs.edit().putLong("json_last_export", lastExport).apply()
    }
    val files = backupFiles(ledger, db, onExported = ::noteExport) { data ->
        rollback = false
        pendingImport = data
    }
    // A7：清空前的账单快照，供 Snackbar「撤销」写回——只存内存（撤销窗口仅几秒，进程被杀就放弃）
    var clearSnapshot by remember { mutableStateOf<List<Tx>?>(null) }

    // v1.21：落盘撤销快照（UndoStore，5 分钟窗口）。进页面读一次，顶部卡片给它一个入口：
    // Snackbar 只有十秒、进程被杀就没了；快照落了盘，回来还能在窗口内撤销。
    var undoEntry by remember { mutableStateOf<UndoEntry?>(null) }
    var showThreshold by remember { mutableStateOf(false) }   // A20 配套：超支提醒阈值

    LaunchedEffect(Unit) {
        if (!com.shanji.app.data.Ledgers.offline) com.shanji.app.data.SyncManager.autoSync(context, "profile")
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
        if (!active()) return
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
                    list.forEach { store.remove(it.id) }
                }
                "txEdit" -> {
                    val list = UndoStore.decodeTxs(entry.payload)
                    if (list.isEmpty()) error("payload 解析不出账单")
                    list.forEach { store.update(it) }
                }
                "txDelete" -> {
                    val list = UndoStore.decodeTxs(entry.payload)
                    if (list.isEmpty()) error("payload 解析不出账单")
                    // add 而不是 restore：墓碑被清过/库被重建时 restore 会静默失败，add 两种都能写回
                    list.forEach { store.add(it) }
                }
                "import" -> {
                    // 写入方可能存 id 数组（encodeIds），也可能存整段 Tx（encodeTxs）→ 两种都认
                    val ids = UndoStore.decodeIds(entry.payload).ifEmpty {
                        UndoStore.decodeTxs(entry.payload).map { it.id }
                    }
                    if (ids.isEmpty()) error("payload 解析不出 id")
                    store.removeMany(ids)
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
                        grouped.forEach { (cat, ids) -> store.setCategory(ids, cat) }
                    } else {
                        grouped.forEach { (acc, ids) -> store.setAccount(ids, acc) }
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
                        db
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
        if (uri != null && takePlainTarget()) {
            scope.launch {
                runCatching {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val (count, bytes) = BookRestore.export(context, db, ledger)
                        try {
                            check(active())
                            checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                        } finally {
                            bytes.fill(0)
                        }
                        count
                    }
                }.onSuccess {
                    if (!active()) return@onSuccess
                    noteExport()
                    AppSnack.show(context, "已导出 $it 笔账单及账户、预算、固定支出、卡片和手记")
                }
                    .onFailure { AppSnack.show(context, when (it) {
                        is BackupManager.SizeLimit -> "账本超过 16 MB，未导出。请保留本机数据"
                        is IllegalArgumentException -> "账本含异常记录，未生成备份。请保留本机数据"
                        else -> "导出失败，请检查存储空间"
                    }) }
            }
        }
    }

    val csvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null && takePlainTarget()) {
            val snapshot = txs.toList()
            scope.launch {
                runCatching {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        check(active())
                        checkNotNull(context.contentResolver.openOutputStream(uri, "wt"))
                            .bufferedWriter(Charsets.UTF_8).use { writer ->
                                writer.write("\uFEFF")
                                writer.write(BackupManager.toCsv(snapshot))
                            }
                    }
                }.onSuccess { AppSnack.show(context, "已导出 ${snapshot.size} 笔账单") }
                    .onFailure { AppSnack.show(context, "导出失败，请检查存储空间") }
            }
        }
    }

    // CSV 导入（补齐 导出→导入 闭环）：按 ID 去重，只新增不覆盖
    val csvImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && takePlainTarget()) {
            // v1.21 账户校验：本机账户 id 集合在主线程先抓好——accounts.list 是 Compose 状态，
            // 留到 IO 线程再读属于跨线程读快照状态，没必要冒这个险
            val knownAccountIds = AppStore.accounts.list.mapTo(HashSet()) { it.id }
            importing = true
            scope.launch {
                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val text = context.contentResolver.openInputStream(uri)
                            ?.use { BackupManager.readDocument(it, csv = true) }
                            ?: error("读取失败")
                        // 传账户表：account_id 指向本机不存在的账户时归到「未指定」并计数
                        // （跨设备导入几乎必然碰上，闷声兜底成「现金」等于账目悄悄错位）
                        BackupManager.parseCsv(text, knownAccountIds = knownAccountIds)
                    }
                }
                importing = false
                r.onSuccess { res ->
                    if (!active()) return@onSuccess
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
                    android.widget.Toast.makeText(
                        context, (it as? BackupManager.SizeLimit)?.message ?: (it as? BackupManager.CsvFormatException)?.message ?: "表格读取失败，请检查文件格式",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    val profileScroll = rememberScrollState()
    var advanced by rememberSaveable { mutableStateOf(false) }
    val days = remember(AppStore.version.value, java.time.ZoneId.systemDefault()) {
        txs.mapTo(mutableSetOf()) { com.shanji.app.data.toLocalDateTime(it.ts).toLocalDate() }.size
    }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(profileScroll)
    ) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            IosPageTitle("我的") {
                if (com.shanji.app.data.Ledgers.offline) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Outlined.PhoneAndroid, null, Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("本机账本", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    TextButton(onClick = { showData = true }) {
                        Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp))
                        Text("  数据管理", fontSize = 14.sp)
                    }
                }
            }
            BalancePanel("累计结余  ·  记账 ${days} 天  ·  ${txs.size} 笔", summary.balance,
                "累计收入", summary.income, "累计支出", summary.expense)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface)) {
                val fourth = if (com.shanji.app.data.Ledgers.offline) "数据管理" else "自动记账"
                listOf("预算", "目标", "固定支出", fourth).forEachIndexed { i, label ->
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .clickable {
                            when (i) {
                                0 -> showBudget = true
                                1 -> onGoals()
                                2 -> onRecurring()
                                else -> if (com.shanji.app.data.Ledgers.offline) showData = true else onCapture()
                            }
                        }.padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(38.dp).background(MaterialTheme.colorScheme.background, RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center) {
                            val icon = if (i == 3 && com.shanji.app.data.Ledgers.offline) Icons.Outlined.Folder else profileActionIcon(i)
                            Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(label, fontSize = 13.sp)
                        if (!com.shanji.app.data.Ledgers.offline && i == 3 && com.shanji.app.capture.CapturePrefs.canListen(context))
                            Text("已开启", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        IosGroup {
            if (com.shanji.app.data.Ledgers.offline) {
                val exported = if (lastExport == 0L) "尚未导出备份" else {
                    val date = java.time.Instant.ofEpochMilli(lastExport)
                        .atZone(java.time.ZoneId.systemDefault())
                        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日 HH:mm"))
                    "上次导出 · $date"
                }
                IosRow("加密备份", subtitle = exported, leading = { SettingIcon(Icons.Outlined.Lock) },
                    chevron = true, onClick = files.create)
                IosDivider()
            }
            if (BuildConfig.PUBLIC_PREVIEW && com.shanji.app.data.PrivacyChoice.optional(context)) {
                PublicAiEntry()
                IosDivider()
            }
            BookManagerRow()
            IosDivider()
            IosRow("隐私与服务", leading = { SettingIcon(Icons.Outlined.PrivacyTip) },
                chevron = true, onClick = onPrivacy)
        }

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

        if (!com.shanji.app.data.Ledgers.offline) SyncPreferences(txs, onLogin)

        PersonalEntry(txs)
        DailyPreferences(txs)
        IosSectionHeader("偏好设置")
        IosGroup {
            val themeLabel = when (com.shanji.app.ui.theme.ThemeMode.get(context)) {
                com.shanji.app.ui.theme.ThemeMode.LIGHT -> "浅色"
                com.shanji.app.ui.theme.ThemeMode.DARK -> "深色"
                else -> "跟随系统"
            }
            IosRow("外观", leading = { SettingIcon(Icons.Outlined.Contrast) }, value = themeLabel, chevron = true, onClick = { showTheme = true })
            IosDivider()
            IosRow(
                "预算提醒线", leading = { SettingIcon(Icons.Outlined.Tune) },
                value = "${(com.shanji.app.data.AppStore.budgets.threshold(context) * 100).roundToInt()}%",
                chevron = true,
                onClick = { showThreshold = true }
            )
            IosDivider()
            IosRow(
                reminderTitle, leading = { SettingIcon(Icons.Outlined.Notifications) },
                value = if (notifyOn) "开" else "关",
                chevron = true, onClick = { showNotify = true }
            )
        }

        if (!com.shanji.app.data.Ledgers.offline) {
            IosSectionHeader("账本助手")
            IosGroup {
                IosRow("AI 偏好与记忆", leading = { SettingIcon(Icons.Outlined.Tune) }, chevron = true, onClick = { showAiSettings = true })
                IosDivider()
                IosRow("高级设置", leading = { SettingIcon(Icons.Outlined.Settings) },
                    value = if (advanced) null else "MCP · 技能",
                    trailing = { Icon(if (advanced) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                        if (advanced) "收起" else "展开", Modifier.size(19.dp)) },
                    onClick = {
                        advanced = !advanced
                        if (advanced) scope.launch {
                            kotlinx.coroutines.delay(220)
                            if (advanced) profileScroll.animateScrollTo(profileScroll.maxValue)
                        }
                    })
                androidx.compose.animation.AnimatedVisibility(advanced) {
                    Column {
                        IosDivider()
                        IosRow("MCP 接入", leading = { SettingIcon(Icons.Outlined.Extension) }, chevron = true, onClick = onMcp)
                        IosDivider()
                        IosRow("Agent 技能", leading = { SettingIcon(Icons.Outlined.Bolt) }, chevron = true, onClick = onSkills)
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    exportType?.let { type ->
        IosAlert(
            title = if (type == ExportType.JSON) "导出明文备份？" else "导出明文表格？",
            message = (if (type == ExportType.JSON) "包含账单、账户、预算、固定支出和手记。不含储蓄目标、月结锁定与应用设置。"
                else "包含账单金额、商户、时间、备注和账户编号。") +
                "任何能访问文件的人都能查看内容。请选择可信位置，留意网盘自动上传。",
            confirmText = "选择位置",
            onConfirm = {
                exportType = null
                plainTarget = ledger
                val name = "闪记账单_${java.time.LocalDate.now()}"
                runCatching {
                    when (type) {
                        ExportType.JSON -> exportLauncher.launch("$name.json")
                        ExportType.CSV -> csvLauncher.launch("$name.csv")
                    }
                }.onFailure { AppSnack.show(context, "无法打开系统文件选择器") }
            },
            onDismiss = { exportType = null }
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
                    IosRow("加密备份", subtitle = "使用密码保护当前账本", chevron = true) {
                        showData = false
                        files.create()
                    }
                    IosDivider()
                    IosRow("恢复备份", subtitle = "支持加密备份与旧版 JSON", chevron = true) {
                        showData = false
                        files.restore()
                    }
                    IosDivider()
                    IosRow("导出明文 JSON", chevron = true) {
                        showData = false
                        exportType = ExportType.JSON
                    }
                    IosDivider()
                    IosRow("导出明文 CSV", chevron = true) {
                        showData = false
                        exportType = ExportType.CSV
                    }
                    IosDivider()
                    IosRow("导入表格", chevron = true) {
                        showData = false
                        runCatching {
                            plainTarget = ledger
                            csvImportLauncher.launch(
                                arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*")
                            )
                        }.onFailure { AppSnack.show(context, "无法打开系统文件选择器") }
                    }
                    IosDivider()
                    IosRow("回到上次恢复前", chevron = true) {
                        showData = false
                        importing = true
                        scope.launch {
                            runCatching {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    BookRestore.previous(context, ledger)
                                }
                            }.onSuccess { if (active()) { rollback = true; pendingImport = it } }
                                .onFailure { AppSnack.show(context, "暂无可用的恢复前快照") }
                            importing = false
                        }
                    }
                }
                if (!com.shanji.app.data.Ledgers.offline) LegacyScreenshotCleanup()
                IosSectionHeader("危险操作")
                IosGroup {
                    if (!com.shanji.app.data.Ledgers.offline) {
                        IosRow("载入演示数据", titleColor = Red) {
                            showData = false
                            confirmDemo = true
                        }
                        IosDivider()
                    }
                    IosRow("清空账单", subtitle = "保留已结账月份、账户和其他设置", titleColor = Red) {
                        showData = false
                        confirmClear = true
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showNotify) {
        IosFormSheetOverlay(
            title = reminderTitle,
            onDismiss = { showNotify = false },
            leadingText = "关闭"
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                val reminders = rememberNotificationRequest(
                    purpose = "用于发送周报、预算、未记账、订阅到期和待归类提醒。通知可能显示消费金额和商户名。"
                ) { setReminders(true) }
                IosSectionHeader("通知")
                IosGroup {
                    IosSwitchRow("允许提醒", notifyOn) {
                        if (it) reminders.request() else setReminders(false)
                    }
                    if (notifyOn) {
                        IosDivider()
                        IosRow("系统通知", value = if (reminders.allowed) "已允许" else "已关闭",
                            chevron = true) { openNotificationSettings(context) }
                    }
                }
                Text(
                    "每周一发送周报，每天检查预算、待归类账单和到期订阅。当天未记账时，晚上 9 点提醒你。" +
                        if (com.shanji.app.data.Ledgers.offline) "所有提醒均在本机生成。"
                        else "周报和预算建议可能将消费统计发送给 AI 服务。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 9.dp)
                )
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
            title = "预算提醒线",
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
                        range = BudgetStore.THRESHOLD_MIN.toFloat()..
                            BudgetStore.THRESHOLD_MAX.toFloat(),
                        steps = 14
                    ) { v ->
                        val nv = (Math.round(v * 10) / 10.0)
                            .coerceIn(
                                BudgetStore.THRESHOLD_MIN,
                                BudgetStore.THRESHOLD_MAX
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

    if (!com.shanji.app.data.Ledgers.offline && showAiSettings) {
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

    if (!com.shanji.app.data.Ledgers.offline && confirmDemo) {
        IosAlert(
            title = "载入演示账单？",
            message = "演示数据将覆盖未结账的账单。建议先备份当前账本。",
            confirmText = "载入",
            destructive = true,
            onConfirm = {
                if (active()) store.seedDemo()
                confirmDemo = false
            },
            onDismiss = { confirmDemo = false }
        )
    }

    if (confirmClear) {
        IosAlert(
            title = "清空未结账的账单？",
            message = "已结账月份、账户、预算和备份文件会保留。关联的消费评价和物品可能不再显示。",
            confirmText = "清空",
            destructive = true,
            onConfirm = {
                // A7：清空前留内存快照 → Snackbar 撤销时 replaceAll 写回（只清账单）
                if (!active()) return@IosAlert
                clearSnapshot = txs.toList()
                confirmClear = false
                // v1.31 #14：按实际结果报。部分成功（锁定月保留）不能说成"清空失败"
                store.clear { r ->
                    if (!active()) return@clear
                    if (r.affected > 0) {
                        AppSnack.show(
                            context,
                            if (r.blocked > 0) "已清空 ${r.affected} 笔 · 保留 ${r.blocked} 笔"
                            else "已清空 ${r.affected} 笔",
                            "撤销"
                        ) {
                            if (active()) clearSnapshot?.let { snap -> store.replaceAll(snap) }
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
        val empty = backup.txs.isEmpty() && txs.isNotEmpty() && !rollback
        IosAlert(
            title = when {
                empty -> "空备份不能覆盖现有账单"
                rollback -> "回到上次恢复前？"
                else -> "恢复 ${backup.txs.size} 笔账单？"
            },
            message = if (empty) "请选择包含账单的备份文件。" else
                "本机 ${txs.size} 笔，备份 ${backup.txs.size} 笔。替换未结账月份，保留已结账月份。" +
                (if (rollback) "账户、预算和固定支出一并回退。" else
                    "合并 ${backup.accounts.size} 个账户、${backup.budgets.size} 项预算和 ${backup.fixeds.size} 条固定支出。") +
                (backup.personal?.let { "卡片和手记将替换为备份中的 ${it.watches.size} 张卡片、${it.ratings.size} 条评价、${it.wishes.size} 项心愿和 ${it.possessions.size} 件物品。" +
                    if (backup.version >= 4) "同时替换购物留言、节点、实验和时薪设置。" else "本机新增的生活设置不变。" }
                    ?: "旧版备份不改变当前卡片和手记。") + "本机会保留操作前快照。",
            confirmText = if (empty) "知道了" else "确认恢复",
            destructive = !empty,
            onConfirm = {
                pendingImport = null
                if (!empty && active()) {
                    importing = true
                    scope.launch {
                        runCatching { BookRestore.restore(context, backup, rollback, db, ledger) }
                            .onSuccess { result ->
                                if (!active()) return@onSuccess
                                AppStore.notifyChanged()
                                if (!com.shanji.app.data.Ledgers.offline) com.shanji.app.data.SyncManager.autoSync(context, "restore")
                                AppSnack.show(context, "已恢复 ${result.affected} 笔，跳过已结账 ${result.blocked} 笔")
                            }.onFailure { AppSnack.show(context, "未恢复，请检查文件、月结状态和存储空间") }
                        importing = false
                    }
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
                if (!active()) return@IosAlert
                store.addAll(fresh) { r ->
                    if (!active()) return@addAll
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
                            if (!active()) return@show
                            store.removeMany(importedIds)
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

@Composable
private fun SyncPreferences(txs: List<Tx>, onLogin: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 登录态变化时触发重组（logout/login 后立即刷新卡片）
    var authVersion by remember { mutableStateOf(0) }

    val loggedIn = remember(authVersion, com.shanji.app.data.SyncManager.revision.value) {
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

    IosSectionHeader("账号与同步")
    if (!loggedIn) {
        IosGroup {
            IosRow("登录 / 注册", subtitle = "登录后可在多台设备同步账本",
                leading = { SettingIcon(Icons.Outlined.CloudSync) }, chevron = true, onClick = onLogin)
        }
    } else {
        val last = com.shanji.app.data.SyncManager.lastSyncAt(context)
        IosGroup {
            IosRow(
                "账号", leading = { SettingIcon(Icons.Outlined.Person) },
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

@Composable
private fun SettingIcon(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Icon(icon, null, Modifier.size(21.dp), tint = MaterialTheme.colorScheme.onSurface)
}


/** The only disk copies of shared images were made by releases through 1.48. */
@Composable
private fun LegacyScreenshotCleanup() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dir = ctx.applicationContext.filesDir
    var copies by remember { mutableStateOf(emptyList<java.io.File>()) }
    var confirming by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(dir) {
        copies = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.shanji.app.SharePrivacy.legacyCopies(dir)
        }
    }
    if (copies.isEmpty()) return
    IosSectionHeader("图片隐私")
    IosGroup {
        IosRow("清理旧版截图副本", value = "${copies.size} 张",
            subtitle = "仅限闪记保存在本机的图片", chevron = true) {
            if (!busy) confirming = true
        }
    }
    if (confirming) IosAlert(
        title = "删除 ${copies.size} 张副本？",
        message = "包括这台设备上各账号的旧版分享副本，删除后无法找回。相册原图和账单会保留。",
        confirmText = "删除", destructive = true,
        onDismiss = { confirming = false },
        onConfirm = {
            confirming = false
            busy = true
            val approved = copies.toSet()
            scope.launch {
                val (deleted, remaining) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val removed = com.shanji.app.SharePrivacy.legacyCopies(dir)
                        .count { it in approved && it.delete() }
                    removed to com.shanji.app.SharePrivacy.legacyCopies(dir)
                }
                copies = remaining
                busy = false
                android.widget.Toast.makeText(ctx, "已清理 $deleted 张，剩余 ${remaining.size} 张",
                    android.widget.Toast.LENGTH_SHORT).show()
            }
        })
}
