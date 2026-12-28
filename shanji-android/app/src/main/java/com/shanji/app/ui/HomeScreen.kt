package com.shanji.app.ui

import com.shanji.app.data.Ledgers

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.shanji.app.data.Account
import com.shanji.app.data.dailyPlan
import com.shanji.app.data.AppStore
import com.shanji.app.data.Categories
import com.shanji.app.data.DuplicateDetector
import com.shanji.app.data.Ledger
import com.shanji.app.data.Tx
import com.shanji.app.data.UndoEntry
import com.shanji.app.data.UndoStore
import com.shanji.app.data.fmtAmount
import com.shanji.app.data.typeLabel
import com.shanji.app.ui.common.IosDivider
import com.shanji.app.ui.common.IosFormSheetOverlay
import com.shanji.app.ui.common.IosGroup
import com.shanji.app.ui.common.IosRow
import com.shanji.app.ui.common.IosSectionHeader
import com.shanji.app.ui.common.IosTextButton
import com.shanji.app.ui.common.ChipFlow
import com.shanji.app.ui.common.EmptyState
import com.shanji.app.ui.common.IosCheckmark
import com.shanji.app.ui.common.PillChip
import com.shanji.app.ui.theme.Amber
import com.shanji.app.ui.theme.Red
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun HomeScreen(
    viewYm: YearMonth,                       // H6：浏览月份上提到 MainApp，切 Tab 移出组合也不丢
    onViewYmChange: (YearMonth) -> Unit,
    onEdit: (String) -> Unit,
    onSearch: () -> Unit = {},
    onAdd: (YearMonth, String) -> Unit = { _, _ -> },
    onDuplicates: () -> Unit = {},           // v1.21：进「疑似重复账单」页（DuplicateRoute）
    onBulkClassify: () -> Unit = {}          // v1.21：进「批量归类建议」页（BulkClassifyRoute）
) {
    val txs = AppStore.store.txs
    val isCurrent = viewYm == YearMonth.now()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current

    // 统计只在 数据版本/月份 变化时重算：其它重组（滚动、状态切换）不再跑 O(n) 分组
    val dataVersion = AppStore.version.value
    val summary = remember(viewYm, dataVersion) { Ledger.monthSummary(txs, viewYm) }
    var filter by rememberSaveable(viewYm.toString()) { mutableIntStateOf(0) }
    var picker by remember { mutableStateOf(false) }
    var showToday by remember { mutableStateOf(false) }
    if (showToday) TodaySheet(txs, { showToday = false })
    val groups = remember(viewYm, dataVersion, filter) {
        val kind = listOf("", "expense", "income", "transfer")[filter]
        Ledger.dailyGroups(if (kind.isEmpty()) txs else txs.filter { it.type == kind }, viewYm)
    }
    val totalBudget = AppStore.budgets.total()
    val today = LocalDate.now()
    val rules = AppStore.recurring.list.toList()
    val allowance = remember(dataVersion, today, totalBudget, rules, viewYm) {
        if (isCurrent && totalBudget > 0) dailyPlan(today, totalBudget, summary.expense, rules) else null
    }
    if (picker) MonthSheet(viewYm, { picker = false }) {
        onViewYmChange(it)
        picker = false
    }

    // 页头「疑似重复」角标：算全表候选，**不按当前月过滤**——跨月的重复对
    // （月底记一笔、次月又记一遍）正好被月份切开，按当月算会漏。
    // 同样 remember(dataVersion)：勾选/滚动等重组不该重跑一遍全表分桶。
    // v1.22.1：用户在重复页标过「不是重复」的组不再计入——否则处理完回来角标还在。
    val ignoreVersion = com.shanji.app.data.DuplicateIgnoreStore.version.intValue
    val ignoredDupKeys = remember(dataVersion, ignoreVersion) {
        com.shanji.app.data.DuplicateIgnoreStore.load(context)
    }
    // v1.38：全表两两比对不能再放组合期（原来 remember(dataVersion) 里同步跑）——
    // 每次保存/同步 dataVersion++ 都要在主线程重跑一遍，账本上千笔后切回首页明显掉帧。
    // 改成 IO 里算、结果回填状态；角标只用算好的数。
    var dupGroupCount by remember { mutableStateOf(0) }
    LaunchedEffect(dataVersion, ignoredDupKeys) {
        dupGroupCount = withContext(Dispatchers.Default) {
            DuplicateDetector.findDuplicates(txs)
                .count { com.shanji.app.data.DuplicateIgnoreStore.groupKey(it.ids) !in ignoredDupKeys }
        }
    }

    /* ---------------- 列表多选模式（调研文档 UI 优化 #17）----------------
     * 为什么用"长按进入 + 单击切换选中"而不是先点一个「选择」按钮：
     * 记账用户 95% 的时间是"点一笔去编辑"，多选是低频操作。
     * 先把唯一的单击语义留给编辑，多选靠长按进入，误触成本最低；
     * 进入后单击语义整体切换成"切换选中"，这一层由 [selecting] 一处控制，不会有中间态。 */
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showCategoryPicker by remember { mutableStateOf(false) }
    var showAccountPicker by remember { mutableStateOf(false) }
    var confirmBulkDelete by remember { mutableStateOf(false) }

    // 选中 id 统一过一遍当前账本：撤销删除/云同步可能让某个 id 已不在列表里，
    // 直接拿 selected.size 当笔数会出现「已选 3 笔」但只改了 2 笔的错位
    val selectedTxs = remember(selected, dataVersion) { txs.filter { it.id in selected } }

    // 批量改分类要按 type 拆两批（原因见 BulkCategoryDialog 注释）：
    // 收入行只能挂 in_* 分类，其余行走支出分类集
    val incomeIds = remember(selectedTxs) { selectedTxs.filter { it.type == "income" }.map { it.id } }
    val otherIds = remember(selectedTxs) { selectedTxs.filter { it.type != "income" }.map { it.id } }

    fun exitSelection() {
        selecting = false
        selected = emptySet()
    }

    fun toggle(id: String) {
        selected = if (id in selected) selected - id else selected + id
    }

    fun enterSelection(id: String) {
        if (selecting) return
        selecting = true
        selected = setOf(id)
        // #14：进入多选是模式切换，给一次触觉确认——否则长按后界面只多了几个勾选框，用户不确定进没进
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    // 多选模式下返回键先退多选，而不是直接离开首页（多选状态留在原地最迷）
    BackHandler(enabled = selecting) { exitSelection() }

    // LazyColumn 的扁平块列表：用 items(count, key) 拿稳定 key（调研文档 #15）。
    // 原来外层 groups.forEach + item(key=...) 看着有 key，但组合期生成的列表本身不在 key 保护内，
    // 插入/删除一天时整段重建，滚动位置与行复用都会抖。抽成块列表后由 LazyColumn 按 key 自己复用。
    val blocks = remember(groups) {
        buildList<HomeBlock> {
            groups.forEach { g ->
                add(HomeBlock.Label(g.label, g.date, g.dayExpense, g.items.size))
                add(HomeBlock.Day(g.items, g.date))
            }
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selecting) {
                Text("已选 ${selected.size} 笔", style = MaterialTheme.typography.displaySmall)
                Spacer(Modifier.weight(1f))
                IosTextButton("取消") { exitSelection() }
            } else {
                IconButton(onClick = { onViewYmChange(viewYm.minusMonths(1)) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "上个月")
                }
                Row(Modifier.clickable { picker = true }.defaultMinSize(minHeight = 48.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("${viewYm.year}年${viewYm.monthValue}月", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(" ▾", color = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = { onViewYmChange(viewYm.plusMonths(1)) }, enabled = !isCurrent) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "下个月")
                }
                Spacer(Modifier.weight(1f))
                if (dupGroupCount > 0) {
                    DuplicateEntryChip(count = dupGroupCount, onClick = onDuplicates)
                }
                IconButton(onClick = onSearch) {
                    Icon(
                        Icons.Filled.Search, "搜索",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }
        }

        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        LaunchedEffect(viewYm, filter) { listState.scrollToItem(0) }
        LazyColumn(
            modifier = Modifier.weight(1f),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 10.dp)
        ) {
            if (!selecting) {
                item(key = "overview") {
                    val note = allowance?.let {
                        if (summary.expense > totalBudget) "预算已超出 ¥" + fmtAmount(summary.expense - totalBudget)
                        else "含今天日均可用 ¥" + fmtAmount(it.perDay) +
                            if (it.reserved > 0) "   ·   预留固定支出 ¥" + fmtAmount(it.reserved)
                            else "   ·   剩余 ${today.lengthOfMonth() - today.dayOfMonth + 1} 天"
                    }
                    Column {
                        val title = if (isCurrent) "本月支出" else "月度支出"
                        val books = com.shanji.app.data.Ledgers
                        val suffix = if (books.all().size == 1 && books.active.name == "日常账本") ""
                            else "  ·  " + books.active.name.take(12)
                        BalancePanel(title + suffix, summary.expense,
                            "收入", summary.income, "结余", summary.balance, note)
                        if (isCurrent && filter == 0) TodayBrief(txs, allowance) { showToday = true }
                    }
                }
            }
            if (groups.isEmpty()) {
                item {
                    EmptyState(
                        title = if (filter == 0) "本月还没有账单" else "没有符合筛选的记录",
                        hint = if (filter == 0) "从第一笔收支开始记录" else "可以切换到全部流水",
                        action = {
                            if (filter == 0) IosTextButton("记一笔") { onAdd(viewYm, "expense") }
                            else IosTextButton("查看全部") { filter = 0 }
                        }
                    )
                }
            } else {
                items(count = blocks.size, key = { i -> blocks[i].key }) { i ->
                    when (val b = blocks[i]) {
                        is HomeBlock.Label -> {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(b.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text("   ${b.count} 笔", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.weight(1f))
                                if (b.spent > 0) Text("支出 ¥" + fmtAmount(b.spent), fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        is HomeBlock.Day -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface
                            ) {
                                Column {
                                    b.items.forEach { tx ->
                                        val checked = tx.id in selected
                                        TxRow(
                                            tx = tx,
                                            enabled = true,
                                            highlighted = selecting && checked,
                                            // 多选模式下单击 = 切换选中（不再进编辑），行首浮出 Checkbox 插槽
                                            onClick = { if (selecting) toggle(tx.id) else onEdit(tx.id) },
                                            // 长按始终可触发，但只有非多选态才真的进入多选：
                                            // 多选态里再长按另一笔会把已选集合重置成那一笔，是坑
                                            onLongClick = { if (!selecting) enterSelection(tx.id) },
                                            leading = {
                                                if (selecting) {
                                                    Box(
                                                        Modifier.size(48.dp),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        // 换成 iOS 圆形勾（Material Checkbox 是圆角方框，与全页语言不一致）；onClick 仍是 Role.Checkbox 语义
                                                        IosCheckmark(
                                                            checked = checked,
                                                            onClick = { toggle(tx.id) }
                                                        )
                                                    }
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (isCurrent && !selecting && filter == 0 && txs.isNotEmpty()) item(key = "today") {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TextButton(onClick = { showToday = true }) {
                        Text("今天吃什么   ·   消费时光机", fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        androidx.compose.material3.SnackbarHost(AppSnack.host)
        if (!selecting) {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                com.shanji.app.ui.common.IosSegmented(
                    options = listOf("全部", "支出", "收入", "转账"),
                    selectedIndex = filter, modifier = Modifier.weight(1f).height(44.dp)
                ) { filter = it }
                androidx.compose.material3.Button(
                    onClick = { onAdd(viewYm, listOf("expense", "expense", "income", "transfer")[filter]) },
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    modifier = Modifier.height(48.dp)
                ) {
                    Icon(Icons.Filled.Add, null, modifier = Modifier.size(20.dp))
                    Text(" 记一笔", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (selecting && selected.isNotEmpty()) {
            SelectionActionBar(
                onCategory = { showCategoryPicker = true },
                onAccount = { showAccountPicker = true },
                onDelete = { confirmBulkDelete = true },
                onAiClassify = {
                    // 批量归类建议页需要"哪几笔"由它自己从账本里挑，这里只负责导航；
                    // 先退多选：回来时首页应当是正常列表，而不是一堆勾选框
                    exitSelection()
                    onBulkClassify()
                },
                modifier = Modifier
            )
        }
    }

    // ---------------- 多选后的三个动作弹窗 ----------------
    if (showCategoryPicker) {
        BulkCategoryDialog(
            incomeCount = incomeIds.size,
            otherCount = otherIds.size,
            onApply = { incomeCat, expenseCat ->
                showCategoryPicker = false
                // 关键：**分两次调用**，不是一次 setCategory(全部选中 id, 某个分类)。
                // 批量 UPDATE 按 id 走、不区分单笔 type（见 TxStore.setCategory 的契约注释），
                // 混着一次写就会出现「收入账单挂着餐饮分类」的脏数据，收入统计/分类占比全歪。
                // v1.31 N2：按实际生效条数报，不按"选中了几条"报（锁定月会被拦）
                var pendingWrites = 0
                var affected = 0
                var blocked = 0
                val changed = mutableListOf<String>()
                fun oneDone() {
                    pendingWrites--
                    if (pendingWrites > 0) return
                    val msg = if (changed.isEmpty()) "没有可改的账单"
                    else "已改分类：" + changed.joinToString("，")
                    AppSnack.show(context, msg)
                    if (blocked > 0) android.widget.Toast.makeText(
                        context, "已结账月份的 $blocked 笔没有改动", android.widget.Toast.LENGTH_LONG
                    ).show()
                    exitSelection()
                }
                if (incomeCat != null && incomeIds.isNotEmpty()) {
                    pendingWrites++
                    AppStore.store.setCategory(incomeIds, incomeCat) { r ->
                        affected += r.affected; blocked += r.blocked
                        if (r.affected > 0) changed += "收入 ${r.affected} 笔→${Categories.of(incomeCat).label}"
                        oneDone()
                    }
                }
                if (expenseCat != null && otherIds.isNotEmpty()) {
                    pendingWrites++
                    AppStore.store.setCategory(otherIds, expenseCat) { r ->
                        affected += r.affected; blocked += r.blocked
                        if (r.affected > 0) changed += "其他 ${r.affected} 笔→${Categories.of(expenseCat).label}"
                        oneDone()
                    }
                }
                if (pendingWrites == 0) exitSelection()
            },
            onDismiss = { showCategoryPicker = false }
        )
    }

    if (showAccountPicker) {
        BulkAccountDialog(
            accounts = AppStore.accounts.list,
            onPick = { accountId ->
                showAccountPicker = false
                val ids = selectedTxs.map { it.id }
                // setAccount 只动 accountId，不动 toAccountId（转账的转入账户是另一个字段）
                AppStore.store.setAccount(ids, accountId) { r ->
                    if (r.affected > 0) AppSnack.show(
                        context, "已把 ${r.affected} 笔账单改到「${AppStore.accounts.nameOf(accountId)}」"
                    )
                    if (r.blocked > 0) android.widget.Toast.makeText(
                        context, "已结账月份的 ${r.blocked} 笔没有改动", android.widget.Toast.LENGTH_LONG
                    ).show()
                    exitSelection()
                }
            },
            onDismiss = { showAccountPicker = false }
        )
    }

    if (confirmBulkDelete) {
        ConfirmDeleteDialog(
            title = "删除选中的 ${selectedTxs.size} 笔账单？",
            message = "删除后可在提示条一键撤销。如果只是分类/账户记错了，请点「取消」去改，不要删。",
            onConfirm = {
                confirmBulkDelete = false
                val ids = selectedTxs.map { it.id }
                exitSelection()
                // #14：删除是不可逆操作，成功给一次触觉
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                // 删除 + 撤销落盘走共用件（和疑似重复页同一份逻辑）
                deleteTxsWithUndo(context, ids)
            },
            onDismiss = { confirmBulkDelete = false }
        )
    }
}

/**
 * 页头「疑似重复」入口（v1.21 新功能②的唯一入口）。
 *
 * 为什么只放图标 + 组数、不写全称：页头这一行还要塞月份切换，窄屏上写全称会把「下个月」
 * 挤出屏幕。组数角标是这里唯一需要透出的信息（"有没有可疑"），点进去再看明细。
 */
@Composable
private fun DuplicateEntryChip(count: Int, onClick: () -> Unit) {
    Row(
        Modifier
            // #12：点击区 ≥48dp，不靠图标本身的 14dp
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f), RoundedCornerShape(999.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .semantics { contentDescription = "疑似重复账单 $count 组，点开查看" },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.ContentCopy, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text("$count 组", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
    }
}

/** 多选底部操作栏：改分类 / 改账户 / 删除 + 智能建议归类入口（「已选 N 笔」在页头，这里不重复） */
@Composable
private fun SelectionActionBar(
    onCategory: () -> Unit,
    onAccount: () -> Unit,
    onDelete: () -> Unit,
    onAiClassify: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.fillMaxWidth().padding(vertical = 6.dp)
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth()) {
                BarAction("改分类", MaterialTheme.colorScheme.onSurface, onCategory)
                BarAction("改账户", MaterialTheme.colorScheme.onSurface, onAccount)
                BarAction("删除", Red, onDelete)
            }
            // 「智能建议归类」入口只放在这里：批量归类是 AI 逐笔建议、需要单独一页确认，
            // 和上面三个"立即生效"的动作不是一类，单独一行避免误点
            Row(
                Modifier.fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable(role = Role.Button, onClick = onAiClassify)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(if (Ledgers.offline) "按本机习惯归类 · 确认后生效" else "AI 建议归类 · 确认后生效",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/**
 * 操作栏里的单个动作。
 * 高度取 48dp：这一排是高频批量操作，误触代价是"整批改错分类"，宁可占点地方。
 */
@Composable
private fun RowScope.BarAction(label: String, color: Color, onClick: () -> Unit) {
    Box(
        Modifier.weight(1f)
            .defaultMinSize(minHeight = 48.dp)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 14.sp, color = color, fontWeight = FontWeight.Medium)
    }
}

/**
 * 批量改分类弹窗（多选模式）。
 *
 * 为什么分两段选、两次写：`TxStore.setCategory` 的批量 UPDATE 按 id 走、**不区分单笔 type**
 * （契约见 data/Model.kt 里 setCategory 的注释）。把「餐饮」这类支出分类一次套到混选中的收入行上，
 * 就会落进「收入账单挂着餐饮分类」的脏数据，收入统计/分类占比/预算口径全歪。
 * 所以这里按 type 拆成两批，收入批只给 [Categories.income]、其余批只给 [Categories.all]，
 * 确认时调用方分两次 setCategory 写回，各写各的分类集。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BulkCategoryDialog(
    incomeCount: Int,
    otherCount: Int,
    onApply: (incomeCat: String?, expenseCat: String?) -> Unit,
    onDismiss: () -> Unit
) {
    val mixed = incomeCount > 0 && otherCount > 0
    // 两批都要选：混选时只选一侧就应用，另一批会停在旧分类上，用户以为"都改了"
    var incomePick by remember { mutableStateOf<String?>(null) }
    var expensePick by remember { mutableStateOf<String?>(null) }
    val canApply = (incomeCount == 0 || incomePick != null) && (otherCount == 0 || expensePick != null)

    IosFormSheetOverlay(
        title = "批量改分类",
        onDismiss = onDismiss,
        trailingText = "应用",
        trailingEnabled = canApply,
        onTrailing = { onApply(incomePick, expensePick) }
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            if (incomeCount > 0) {
                IosSectionHeader("收入 $incomeCount 笔")
                IosGroup {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        ChipFlow {
                            Categories.forType("income").forEach { c ->
                                PillChip(c.label, incomePick == c.key) { incomePick = c.key }
                            }
                        }
                    }
                }
            }
            if (otherCount > 0) {
                IosSectionHeader("支出/转账 $otherCount 笔")
                IosGroup {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        ChipFlow {
                            Categories.forType("expense").forEach { c ->
                                PillChip(c.label, expensePick == c.key) { expensePick = c.key }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 批量改账户弹窗：只改付款/进账一侧（转账的转入账户不动，见 TxStore.setAccount） */
@Composable
private fun BulkAccountDialog(
    accounts: List<Account>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    IosFormSheetOverlay(
        title = "批量改账户",
        onDismiss = onDismiss
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            if (accounts.isEmpty()) {
                IosGroup { IosRow("还没有账户") }
            } else {
                IosGroup {
                    accounts.forEachIndexed { i, a ->
                        IosRow(
                            a.name,
                            value = typeLabel(a.type),
                            chevron = true,
                            onClick = { onPick(a.id) }
                        )
                        if (i < accounts.lastIndex) IosDivider()
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * 批量删除 + 可撤销（首页多选 / 疑似重复页共用）。
 *
 * 三件事必须绑在一起，缺一件就是坑：
 * ① `removeMany` 走的是软删墓碑（数据层一直是软删），所以 `restore` 能逐笔恢复；
 * ② 撤销快照用 [UndoStore] **落盘**（5 分钟窗口）而不是页面里留个 `var snapshot`：
 *    v1.20 的撤销只存内存，进程被系统杀掉/用户划掉后台后 Snackbar 和快照一起没了，撤销彻底失效；
 * ③ 撤销回调先 `markRestored` 做幂等：Snackbar 可能被连点，Activity 重建后同一份快照也可能被重放，
 *    重复 restore 会把用户已经确认删掉的账又"复活"一遍。
 */
internal fun deleteTxsWithUndo(
    context: android.content.Context,
    ids: List<String>,
    /** AI 触发的删除才有：撤销时要回写 undone */
    toolCallId: String = ""
) {
    if (ids.isEmpty()) return
    // v1.31 N2：等数据层给出**真实删除结果**再提示。原来先报"已删除 N 笔"再写库，
    // 锁定月被拦下时界面在撒谎（实测：提示已删除 1 笔，库里 deleted 仍为 0）。
    AppStore.store.removeMany(ids) { r ->
        if (r.affected > 0) {
            val label = if (r.affected == 1) "已删除账单" else "已删除 ${r.affected} 笔账单"
            val entry = UndoEntry(
                kind = "txDelete",
                label = label,
                payload = UndoStore.encodeIds(r.affectedIds),
                at = System.currentTimeMillis(),
                toolCallId = toolCallId
            )
            UndoStore.put(context, entry)
            AppSnack.show(context, label, "撤销") {
                if (UndoStore.markRestored(context, entry)) {
                    r.affectedIds.forEach { AppStore.store.restore(it) }
                }
            }
        }
        if (r.blocked > 0) android.widget.Toast.makeText(
            context, "已结账月份的 ${r.blocked} 笔没有删除", android.widget.Toast.LENGTH_LONG
        ).show()
    }
}

/**
 * 首页列表块（v1.21 / 调研文档 UI 优化 #15：列表稳定 key）。
 * 拆成扁平块是为了让 LazyColumn 用 `items(count, key)` 显式接管复用——
 * 块 key 由日期决定（同一天永远同一个 key），跨月切换/新增删除都不会让整段列表重建。
 */
private sealed interface HomeBlock {
    val key: String

    data class Label(val text: String, val date: LocalDate, val spent: Double, val count: Int) : HomeBlock {
        override val key: String get() = "label_$date"
    }

    data class Day(val items: List<Tx>, val date: LocalDate) : HomeBlock {
        override val key: String get() = "card_$date"
    }
}

/**
 * 账单行（首页 / 搜索 / 日历 / 溯源共用）。
 *
 * v1.21 为列表多选加了三个可选参数，都做在 TxRow 内部而不是让调用方在外面包一层 Row：
 * - [leading]：行首插槽（多选模式的 Checkbox）。做在行内，图标/文案/金额的对齐基准与普通行完全一致；
 *   在外面包 Row 的话 Checkbox 会顶掉左侧 40dp 圆角块的位置，勾选前后整行文字横向跳一下。
 * - [highlighted]：选中态底色用主题色 8%——比整块深色高亮克制，和 M3 的 selected container 口径接近。
 * - [onLongClick]：长按回调。只有传了才注册长按（combinedClickable），
 *   日历/溯源这类只读场景仍走普通 clickable，U4 的"假按钮"修法保持不变。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TxRow(
    tx: Tx,
    enabled: Boolean = true,
    onClick: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    highlighted: Boolean = false,
    leading: @Composable () -> Unit = {}
) {
    val cat = Categories.of(tx.category)
    val isTransfer = tx.type == "transfer"
    val accounts = com.shanji.app.data.AppStore.accounts
    val avatarBg = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.055f)
    val avatarFg = when (tx.type) {
        "income" -> MaterialTheme.colorScheme.secondary
        "transfer" -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        Modifier.fillMaxWidth()
            .then(
                if (highlighted) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
                else Modifier
            )
            // enabled=false 的只读场景（日历/溯源/疑似重复页）不再注册点击：原来有波纹却毫无反应
            .then(
                when {
                    !enabled -> Modifier
                    onLongClick != null -> Modifier.combinedClickable(
                        onClick = onClick,
                        onLongClick = onLongClick,
                        // 触觉交给调用方（进入多选时才震），这里不重复震
                        role = Role.Button
                    )
                    else -> Modifier.clickable(onClick = onClick)
                }
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        leading()
        Box(
            Modifier.size(42.dp).background(avatarBg, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(transactionIcon(tx.type, tx.category), null, tint = avatarFg, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    tx.merchant, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (tx.source == "share") {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "分享", fontSize = 10.sp, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
            val base = if (isTransfer)
                accounts.nameOf(tx.accountId) + " → " + accounts.nameOf(tx.toAccountId)
            else
                tx.note.removePrefix("备注：").ifEmpty { cat.label } + " · " + accounts.nameOf(tx.accountId)
            Text(
                base,
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
        val amountText = when {
            isTransfer -> "→¥" + fmtAmount(tx.amount)
            tx.type == "income" -> "+¥" + fmtAmount(tx.amount)
            // A6 配套：对账差额（adjust）不是支出，别用「-¥」骗人——
            // 正数是"账面比实际少"要补上，负数是"账面比实际多"要扣掉，直接带符号显示
            tx.type == "adjust" ->
                (if (tx.amount >= 0) "+¥" else "-¥") + fmtAmount(kotlin.math.abs(tx.amount))
            else -> "-¥" + fmtAmount(tx.amount)
        }
        val pay = LocalPersonal.current?.book?.pay
        if (pay != null && tx.type == "expense" && enabled && !highlighted) {
            WorkAmount(tx, amountText, pay)
        } else Text(
            amountText,
            fontSize = 15.sp, fontFamily = FontFamily.Monospace,
            color = when {
                isTransfer -> MaterialTheme.colorScheme.onSurfaceVariant
                tx.type == "income" -> MaterialTheme.colorScheme.secondary
                tx.type == "adjust" -> com.shanji.app.ui.theme.Amber
                else -> MaterialTheme.colorScheme.onSurface
            },
            // U14：收支只靠颜色区分对色盲用户不可辨 → 补「收入/支出」朗读语义
            modifier = Modifier.semantics {
                contentDescription = when {
                    isTransfer -> "转账 ${fmtAmount(tx.amount)} 元"
                    tx.type == "income" -> "收入 ${fmtAmount(tx.amount)} 元"
                    else -> "支出 ${fmtAmount(tx.amount)} 元"
                }
            }
        )
    }
}

@Composable
private fun MonthSheet(current: YearMonth, close: () -> Unit, choose: (YearMonth) -> Unit) {
    val now = YearMonth.now()
    var year by remember { mutableIntStateOf(current.year) }
    AlertDialog(onDismissRequest = close, containerColor = MaterialTheme.colorScheme.surface, title = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { year-- }, enabled = year > 1) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "上一年")
            }
            Spacer(Modifier.weight(1f))
            Text("${year}年")
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { year++ }, enabled = year < now.year) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "下一年")
            }
        }
    }, text = {
        Column {
            repeat(4) { row ->
                Row {
                    repeat(3) { col ->
                        val ym = YearMonth.of(year, row * 3 + col + 1)
                        TextButton(onClick = { choose(ym) }, enabled = ym <= now,
                            modifier = Modifier.weight(1f).background(
                                if (current == ym) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                RoundedCornerShape(16.dp))) { Text("${ym.monthValue}月") }
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { choose(now) }) { Text("回到本月") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } })
}
