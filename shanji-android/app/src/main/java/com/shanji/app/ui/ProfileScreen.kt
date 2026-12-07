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
import androidx.compose.material3.Slider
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
import com.shanji.app.ui.common.IosPageTitle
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
    onSkills: () -> Unit = {}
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
        IosPageTitle("我的")

        // v1.21 落盘撤销入口：5 分钟窗口内有快照才出现，位置固定在云同步卡之上（最容易看见）。
        // 只提示"刚才发生了什么"+ 两个动作，不打断、不自动回滚——回滚必须用户自己点。
        undoEntry?.let { entry ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Amber.copy(alpha = 0.12f)),
                border = androidx.compose.foundation.BorderStroke(1.dp, Amber.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 6.dp)) {
                    Text(
                        entry.label,
                        fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(top = 4.dp, end = 6.dp)
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { performUndo(entry) }) { Text("撤销") }
                        TextButton(onClick = {
                            // 忽略 = 用户主动放弃这次回滚：清掉快照，卡片不再挂着
                            UndoStore.clear(context)
                            undoEntry = null
                        }) {
                            Text("忽略", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        // 云同步状态卡
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                val loggedIn = remember(authVersion) { com.shanji.app.data.SyncManager.isLoggedIn(context) }
                if (!loggedIn) {
                    Text("云同步", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = onLogin,
                        shape = RoundedCornerShape(16.dp),
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = com.shanji.app.ui.theme.Primary
                        )
                    ) { Text("登录 / 注册", fontSize = 14.sp) }
                } else {
                    var syncing by remember { mutableStateOf(false) }
                    var showResync by remember { mutableStateOf(false) }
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
                        if (last > 0) "上次同步：" + fmtSyncTime(last) else "尚未同步过",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    // A17 落地点：手动按钮 + 自动触发并存——上面的按钮是"现在就要"，
                    // 自动同步在进入本页时静默跑（登录态 + 距上次 >5 分钟才真发，失败只写日志）。
                    // 这行小字只是让用户知道"后台在悄悄对齐"，不弹 Toast、不占屏幕。
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "已开启自动同步（启动/切回时静默同步） · 上次自动同步 " +
                            if (autoSyncAt > 0) fmtSyncTime(autoSyncAt) else "尚未",
                        fontSize = 11.sp, lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    // v1.34.1：首次同步发现云端为空且本机有账 → 自动提示（不自动上传）
                    val cloudEmpty = remember(
                        authVersion,
                        com.shanji.app.data.SyncManager.revision.value
                    ) { com.shanji.app.data.SyncManager.cloudEmptyHint(context) }
                    if (cloudEmpty) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "云端还没有账单：本机 ${txs.size} 笔尚未上传，点下方「重传本机数据」",
                            fontSize = 12.sp, lineHeight = 17.sp,
                            color = com.shanji.app.ui.theme.Primary
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    // v1.34.1：文件级恢复/换机后本地行仍是 dirty=0，普通同步会一直推 0。
                    // 这里给一个显式的「全量重传」入口：只标脏、不删行，随后走正常 LWW push。
                    TextButton(
                        onClick = { showResync = true },
                        enabled = !syncing
                    ) { Text("重传本机数据", fontSize = 13.sp) }
                    Text(
                        "换机、恢复备份后云端没有本机账目时，用这里把本机全部账单重新上传；不会删除本机数据。",
                        fontSize = 11.sp, lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (showResync) {
                        AlertDialog(
                            onDismissRequest = { showResync = false },
                            title = { Text("重传本机数据") },
                            text = {
                                Text(
                                    "将把本机 ${txs.size} 笔账单重新标记为待上传，然后立即同步。" +
                                        "云端已有的同 ID 账单按更新时间覆盖，本机数据不会被删除。继续？"
                                )
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    showResync = false
                                    if (!syncing) {
                                        syncing = true
                                        scope.launch {
                                            val r = com.shanji.app.data.SyncManager
                                                .syncNow(context, fullResync = true)
                                            syncing = false
                                            val msg = r.fold(
                                                { "重传完成：推送 ${it.pushed} / 拉取 ${it.pulled}" },
                                                { "重传失败：" + (it.message ?: "网络错误") }
                                            )
                                            android.widget.Toast.makeText(
                                                context, msg, android.widget.Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                }) { Text("重传并同步") }
                            },
                            dismissButton = {
                                TextButton(onClick = { showResync = false }) { Text("取消") }
                            }
                        )
                    }
                }
            }
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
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
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column {
                MenuItem("外观") { showTheme = true }
                HorizontalDivider(color = MaterialTheme.colorScheme.background)
                MenuItem("预算设置") { showBudget = true }
                HorizontalDivider(color = MaterialTheme.colorScheme.background)
                // v1.26 目标实体：目标金额 / 截止日 / 达成进度
                MenuItem("目标") { onGoals() }
                HorizontalDivider(color = MaterialTheme.colorScheme.background)
                // A20 配套：超支提醒阈值。预算金额本身仍在「预算设置」弹层里改，
                // 阈值管的是"花到几成才提醒我"——两个问题，各自一个入口更清楚
                MenuItem("超支提醒阈值") { showThreshold = true }
                HorizontalDivider(color = MaterialTheme.colorScheme.background)
                MenuItem("固定支出（周期/订阅）") { onRecurring() }
                HorizontalDivider(color = MaterialTheme.colorScheme.background)
                MenuItem("AI 助手") { showAiSettings = true }
                HorizontalDivider(color = MaterialTheme.colorScheme.background)
                MenuItem("AI 主动提醒") { showNotify = true }
                HorizontalDivider(color = MaterialTheme.colorScheme.background)
                // v1.27：把账本接进 Claude Code / Cursor（MCP Server）
                MenuItem("MCP 接入（外部 Agent）") { onMcp() }

        // v1.29 Agent 技能：内置技能一键跑 + 自己建 + 导入导出的分享技能
        MenuItem("Agent 技能（一键跑流程）") { onSkills() }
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
                }
            },
            confirmButton = { TextButton(onClick = { showNotify = false }) { Text("完成") } }
        )
    }

    if (showBudget) {
        // 与统计页预算卡空态共用同一份实现（BudgetCard.kt）
        BudgetDialog(onDismiss = { showBudget = false })
    }
    if (showThreshold) {
        // 阈值是连续可调项：拖动就地落盘（SharedPreferences.apply 很轻），
        // 不设「保存」按钮——少一层确认，退出弹层即已生效
        // threshold/setThreshold 是 BudgetStore 的实例方法（常量才是 companion 的），
        // 要走已初始化的 AppStore.budgets，不能用类名调
        var th by remember { mutableStateOf(com.shanji.app.data.AppStore.budgets.threshold(context)) }
        val pct = (th * 100).roundToInt()
        AlertDialog(
            onDismissRequest = { showThreshold = false },
            title = { Text("超支提醒阈值") },
            text = {
                Column {
                    Text(
                        "花费达到预算的 ${pct}% 时提醒" +
                            // 默认值说人话：100% 就是"刚好超支"，比解释"阈值=1.0"直观
                            if (pct == 100) "（刚好超支时提醒）" else "",
                        fontSize = 15.sp, lineHeight = 21.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Slider(
                        value = th.toFloat(),
                        onValueChange = { v ->
                            // 拖动是连续的，落盘前先按 0.1 取整并夹紧，避免写出 0.8732 这种脏值
                            val nv = (Math.round(v * 10) / 10.0)
                                .coerceIn(BudgetStore.THRESHOLD_MIN, BudgetStore.THRESHOLD_MAX)
                            if (nv != th) {
                                th = nv
                                com.shanji.app.data.AppStore.budgets.setThreshold(context, nv)
                            }
                        },
                        valueRange = BudgetStore.THRESHOLD_MIN.toFloat()..BudgetStore.THRESHOLD_MAX.toFloat(),
                        steps = 14   // 0.5~2.0 每 0.1 一档 = 16 个位置，中间 14 个刻度
                    )
                    Row(Modifier.fillMaxWidth()) {
                        Text(
                            "50%（提前预警）", fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "200%（宽松）", fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "调低 = 花到预算的七八成就开始提醒；调高 = 超额更多才提醒。默认 100%。",
                        fontSize = 12.sp, lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showThreshold = false }) { Text("完成") } }
        )
    }
    if (showAiSettings) {
        AiSettingsDialog(
            onDismiss = { showAiSettings = false },
            // T-3：先关弹窗再跳「AI 记忆」页，返回时不会又看到一层弹窗
            onOpenMemory = { showAiSettings = false; onAiMemory() }
        )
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
                    confirmClear = false
                    // v1.31 #14：按实际结果报。部分成功（锁定月保留）不能说成"清空失败"，
                    // 也不能笼统说"已清空 N 笔"——要把保留的条数一起说清楚。
                    AppStore.store.clear { r ->
                        if (r.affected > 0) {
                            AppSnack.show(
                                context,
                                if (r.blocked > 0) "已清空 ${r.affected} 笔；已结账月份 ${r.blocked} 笔保留"
                                else "已清空 ${r.affected} 笔账单",
                                "撤销"
                            ) {
                                clearSnapshot?.let { snap -> AppStore.store.replaceAll(snap) }
                                clearSnapshot = null
                            }
                        } else {
                            AppSnack.show(context, "已结账月份的 ${r.blocked} 笔账单没有清空")
                        }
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
                    // v1.21：账户对不上的行不算失败行（金额/时间都能读），但归属是错的，
                    // 必须让用户知道有几行——用 Amber（预警色）而不是红色（红色留给解析失败）
                    if (res.unknownAccountRows > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "有 ${res.unknownAccountRows} 行账单的账户在当前设备不存在，已归为「未指定」，" +
                                "导入后可在账单详情里改账户",
                            fontSize = 12.sp, lineHeight = 17.sp, color = Amber
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = fresh.isNotEmpty(), onClick = {
                    pendingCsv = null
                    // v1.31 N2：导入提示按**实际写进库**的条数报。原来按读取行数报，
                    // 锁定月被跳过的那行也计入"已导入"，用户以为进去了。
                    AppStore.store.addAll(fresh) { r ->
                        if (r.affected > 0) {
                            val importedIds = r.affectedIds
                            // A7：记下本次导入的 id，撤销 = 批量软删这批（墓碑保留，可同步传播）
                            val importUndo = UndoEntry(
                                kind = "import",
                                label = "已导入 ${r.affected} 笔账单",
                                payload = UndoStore.encodeIds(importedIds)
                            )
                            UndoStore.put(context, importUndo)
                            undoEntry = importUndo
                            AppSnack.show(context, "已导入 ${r.affected} 笔账单", "撤销") {
                                AppStore.store.removeMany(importedIds)
                                // Snackbar 撤销 = 同一件事，落盘快照同步作废，否则顶部卡片还能再撤销一次
                                UndoStore.clear(context)
                                undoEntry = null
                            }
                        } else {
                            AppSnack.show(context, "没有导入任何账单")
                        }
                        if (r.blocked > 0) android.widget.Toast.makeText(
                            context, "已结账月份的 ${r.blocked} 行没有导入", android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { pendingCsv = null }) { Text("取消") } }
        )
    }
}

/** 毫秒时间戳 → 本地「yyyy-MM-dd HH:mm」；同步卡片两行时间共用，避免两套格式 */
private fun fmtSyncTime(ms: Long): String = java.time.Instant.ofEpochMilli(ms)
    .atZone(java.time.ZoneId.systemDefault())
    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

/** 毫秒 → 秒（保留 1 位小数）；AI 调用明细的「均 X.Xs」「X.Xs」共用。 */
private fun fmtAiSeconds(ms: Long): String = String.format("%.1f", ms / 1000.0)

/** 毫秒时间戳 → 本地「MM-dd HH:mm」；最近调用只看最近几天，不需要年份。 */
private fun fmtAiCallTime(ms: Long): String = java.time.Instant.ofEpochMilli(ms)
    .atZone(java.time.ZoneId.systemDefault())
    .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"))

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
 * AI 助手：说话风格 + 我的目标 +「我教过它什么」入口 + T-4 调用明细。
 * 原「接口地址/API Key/模型名」三件套是废弃的端侧识别配置——文本 AI 从不读它，
 * 图片识别也已确定走服务器，留着只会让用户白填一次 401（见优化建议 2.1/3.8）。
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("AI 助手") },
        text = {
            // 内容比原来长很多（人设 + 目标 + 调用明细），给滚动区一个 420dp 上限：
            // 小屏/大字体下不会把「完成」按钮挤出屏幕，也不会整页顶死
            Column(
                Modifier.verticalScroll(rememberScrollState()).heightIn(max = 420.dp)
            ) {
                Text("说话风格", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("" to "默认", "gentle" to "温和", "savage" to "毒舌").forEach { (key, label) ->
                        val selected = persona == key
                        Text(
                            label, fontSize = 13.sp,
                            color = if (selected) Color.White
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .background(
                                    if (selected) com.shanji.app.ui.theme.Primary
                                    else MaterialTheme.colorScheme.surfaceVariant,
                                    RoundedCornerShape(999.dp)
                                )
                                .clickable {
                                    persona = key
                                    prefs.edit().putString("ai_persona", key.ifBlank { null }).apply()
                                }
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))

                Text("我的目标", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = goal,
                    onValueChange = {
                        // 60 字上限 + 立即写盘：没有「保存」按钮，关掉弹窗也不丢
                        val text = it.take(60)
                        goal = text
                        prefs.edit().putString("ai_user_goal", text).apply()
                    },
                    placeholder = { Text("如：这个月想存 500 块 / 少点外卖", fontSize = 13.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))

                // AI 记忆入口：先关弹窗再跳页（调用方也会再关一次，幂等）
                Row(
                    Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                        .clickable { onDismiss(); onOpenMemory() },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "我教过它什么 →",
                        fontSize = 14.sp, fontWeight = FontWeight.Medium,
                        color = com.shanji.app.ui.theme.Primary,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(10.dp))

                // T-4 调用明细：本月总数 → 分端点聚合 → 最近 8 次
                val (aiTotal, aiFail) = AiUsage.current(context)
                Text(
                    "本月 AI 调用 $aiTotal 次 · 失败 $aiFail 次",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // v1.25 补：token / 成本维度（服务端 usage 回传，客户端按月累计）
                val (pt, ct) = AiUsage.monthlyTokens(context)
                if (pt + ct > 0) {
                    Text(
                        "token $pt 输入 + $ct 输出 · 估算成本 ¥" +
                            String.format("%.4f", AiUsage.estimateCost(pt, ct)),
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val eps = AiUsage.endpoints(context)
                if (eps.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    eps.forEach { s ->
                        Text(
                            "${s.label} · ${s.total} 次 · 失败 ${s.fail} · 均 ${fmtAiSeconds(s.avgMs)}s" +
                                if (s.tokens > 0) " · ${s.tokens} tokens" else "",
                            fontSize = 11.sp, lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                val recentCalls = AiUsage.recent(context, 8)
                if (recentCalls.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("最近调用", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(2.dp))
                    recentCalls.forEach { e ->
                        // 失败原因只留 30 字：err 本身已在 AiUsage 截到 60，这里给弹窗再收一道
                        val reason = if (!e.ok && e.err.isNotBlank()) " · " + e.err.take(30) else ""
                        Text(
                            "${fmtAiCallTime(e.at)} · ${AiUsage.label(e.ep)} · " +
                                (if (e.ok) "成功" else "失败") + " · ${fmtAiSeconds(e.ms)}s" + reason,
                            fontSize = 11.sp, lineHeight = 16.sp,
                            color = if (e.ok) MaterialTheme.colorScheme.onSurfaceVariant else Red
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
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
