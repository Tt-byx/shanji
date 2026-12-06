package com.shanji.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import com.shanji.app.data.Account
import com.shanji.app.data.AppStore
import com.shanji.app.data.Categories
import com.shanji.app.data.DuplicateDetector
import com.shanji.app.data.Ledger
import com.shanji.app.data.Tx
import com.shanji.app.data.UndoEntry
import com.shanji.app.data.UndoStore
import com.shanji.app.data.fmtAmount
import com.shanji.app.data.typeLabel
import com.shanji.app.ui.common.IosTextButton
import com.shanji.app.ui.common.ChipFlow
import com.shanji.app.ui.common.PillChip
import com.shanji.app.ui.theme.Amber
import com.shanji.app.ui.theme.BorderSubtle
import com.shanji.app.ui.theme.Bg
import com.shanji.app.ui.theme.Primary
import com.shanji.app.ui.theme.Red
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun HomeScreen(
    viewYm: YearMonth,                       // H6：浏览月份上提到 MainApp，切 Tab 移出组合也不丢
    onViewYmChange: (YearMonth) -> Unit,
    onEdit: (String) -> Unit,
    onSearch: () -> Unit = {},
    onAdd: (YearMonth) -> Unit = {},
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
    val groups = remember(viewYm, dataVersion) { Ledger.dailyGroups(txs, viewYm) }

    // 页头「疑似重复」角标：算全表候选，**不按当前月过滤**——跨月的重复对
    // （月底记一笔、次月又记一遍）正好被月份切开，按当月算会漏。
    // 同样 remember(dataVersion)：勾选/滚动等重组不该重跑一遍全表分桶。
    // v1.22.1：用户在重复页标过「不是重复」的组不再计入——否则处理完回来角标还在。
    val ignoreVersion = com.shanji.app.data.DuplicateIgnoreStore.version.intValue
    val ignoredDupKeys = remember(dataVersion, ignoreVersion) {
        com.shanji.app.data.DuplicateIgnoreStore.load(context)
    }
    val dupGroupCount = remember(dataVersion, ignoredDupKeys) {
        DuplicateDetector.findDuplicates(txs)
            .count { com.shanji.app.data.DuplicateIgnoreStore.groupKey(it.ids) !in ignoredDupKeys }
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
                add(HomeBlock.Label(g.label, g.date))
                add(HomeBlock.Day(g.items, g.date))
            }
        }
    }

    // 悬浮球要靠边吸附，必须知道可用画布尺寸（不含底部导航与状态栏：HomeScreen 已在 Scaffold 内）
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    Box(
        Modifier.fillMaxSize()
            .onSizeChanged { boxSize = it }
            .background(MaterialTheme.colorScheme.background)
    ) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        // 页头：iOS Large Title + 月份切换
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.Top
        ) {
            if (selecting) {
                Text("已选 ${selected.size} 笔", style = MaterialTheme.typography.displaySmall)
                Spacer(Modifier.weight(1f))
                IosTextButton("取消") { exitSelection() }
            } else {
                Column(Modifier.weight(1f)) {
                    Text("明细", style = MaterialTheme.typography.displayLarge)
                    Row(
                        Modifier.padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(44.dp).clickable { onViewYmChange(viewYm.minusMonths(1)) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowLeft, "上个月",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Text(
                            if (viewYm.year == YearMonth.now().year) "${viewYm.monthValue}月"
                            else "${viewYm.year}年${viewYm.monthValue}月",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier.size(44.dp).clickable(enabled = !isCurrent) {
                                if (!isCurrent) onViewYmChange(viewYm.plusMonths(1))
                            },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight, "下个月",
                                tint = if (isCurrent) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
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

        // 月度概览：金额是页面的视觉锚点；无边框，靠 systemGroupedBackground 分层
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 18.dp)) {
                Text(
                    if (isCurrent) "本月支出"
                    else if (viewYm.year == YearMonth.now().year) "${viewYm.monthValue}月支出"
                    else "${viewYm.year}年${viewYm.monthValue}月支出",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "¥${fmtAmount(summary.expense)}",
                    fontSize = 40.sp,
                    lineHeight = 44.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.8).sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
                Row(
                    Modifier.padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(7.dp).background(com.shanji.app.ui.theme.Green, RoundedCornerShape(999.dp)))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "收入 ¥${fmtAmount(summary.income)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(18.dp))
                    Box(Modifier.size(7.dp).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f), RoundedCornerShape(999.dp)))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "结余 ¥${fmtAmount(summary.balance)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // 预算超支横幅：文案跟随浏览月份（原来写死「本月」，翻历史月时说的不是屏幕上这笔账）
        val totalBudget = com.shanji.app.data.AppStore.budgets.total()
        if (totalBudget > 0 && summary.expense > totalBudget) {
            val monthLabel = if (isCurrent) "本月"
            else if (viewYm.year == YearMonth.now().year) "${viewYm.monthValue}月"
            else "${viewYm.year}年${viewYm.monthValue}月"
            Text(
                "已超支 ¥" + fmtAmount(summary.expense - totalBudget),
                fontSize = 13.sp, color = com.shanji.app.ui.theme.Red,
                lineHeight = 19.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .background(
                        com.shanji.app.ui.theme.Red.copy(alpha = 0.1f),
                        RoundedCornerShape(12.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            )
        }

        // 账单列表
        if (groups.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(top = 64.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "还没有账单",
                    fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { onAdd(viewYm) },
                    shape = RoundedCornerShape(24.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = com.shanji.app.ui.theme.Primary
                    )
                ) {
                    Text("记一笔", fontSize = 14.sp, color = Color.White)
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                // 底部留白给悬浮 FAB / 多选操作栏：原来塞一个 item { Spacer(96.dp) } 占位，
                // 改成 contentPadding 后不再多占一个列表项（也是"FAB 遮住最后一行"的正式修法）
                // v1.22：96dp 不够——滚到最底时最后一行金额仍会被 FAB 压住（FAB 56dp 高 + 边距 +
                // 需要把内容抬到 FAB 顶边之上）。抬到 132dp，多选时 192dp 让开底部操作栏。
                contentPadding = PaddingValues(bottom = if (selecting) 192.dp else 132.dp)
            ) {
                items(count = blocks.size, key = { i -> blocks[i].key }) { i ->
                    when (val b = blocks[i]) {
                        is HomeBlock.Label -> {
                            Text(b.text, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                                                        Checkbox(
                                                            checked = checked,
                                                            onCheckedChange = { toggle(tx.id) }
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
        }
    }

    // 悬浮球「记一笔」：可拖拽、松手吸附到左右两侧，纵向位置保留。
    // 多选模式下整只隐藏——底部操作栏已经在那个位置，球骑在它上面既挡操作也容易误触。
    if (!selecting) {
        DraggableAddBall(containerSize = boxSize, onClick = { onAdd(viewYm) })
    }

    // 多选操作栏：有勾选才浮出（一个都没选时三个动作都是空操作，就不摆出来占屏）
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
            modifier = Modifier.align(Alignment.BottomCenter)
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
            .background(Primary.copy(alpha = 0.10f), RoundedCornerShape(999.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .semantics { contentDescription = "疑似重复账单 $count 组，点开查看" },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.ContentCopy, null, tint = Primary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text("$count 组", fontSize = 11.sp, color = Primary, fontWeight = FontWeight.Medium)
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
        modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)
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
                Text("✨ 智能建议归类（AI 逐笔给建议，不自动改）", fontSize = 13.sp, color = Primary)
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("批量改分类") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (mixed) {
                    Text(
                        "混选了收入和支出（收入 $incomeCount 笔 / 其余 $otherCount 笔），" +
                            "将分别套用各自的分类集、分两次写回——否则会出现「收入账单挂着餐饮分类」的脏数据。",
                        fontSize = 12.sp, color = Amber, lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(10.dp))
                }
                if (incomeCount > 0) {
                    Text(
                        "收入 $incomeCount 笔 →",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    // v1.22：走共用 ChipFlow（裸 FlowRow 换行后行间距 0）
                    ChipFlow {
                        Categories.forType("income").forEach { c ->
                            PillChip(c.label, incomePick == c.key) { incomePick = c.key }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                if (otherCount > 0) {
                    Text(
                        "支出/转账 $otherCount 笔 →",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    ChipFlow {
                        Categories.forType("expense").forEach { c ->
                            PillChip(c.label, expensePick == c.key) { expensePick = c.key }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = canApply, onClick = { onApply(incomePick, expensePick) }) {
                Text("应用")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** 批量改账户弹窗：只改付款/进账一侧（转账的转入账户不动，见 TxStore.setAccount） */
@Composable
private fun BulkAccountDialog(
    accounts: List<Account>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("批量改账户") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "选中的账单都改挂到这个账户下（转账只改付款一侧）：",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                if (accounts.isEmpty()) {
                    Text("还没有账户，先去「账户」页加一个。", fontSize = 13.sp)
                }
                accounts.forEach { a ->
                    Row(
                        Modifier.fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)   // #12
                            .clickable(role = Role.Button) { onPick(a.id) }
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(a.name, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Text(
                            typeLabel(a.type),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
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

    data class Label(val text: String, val date: LocalDate) : HomeBlock {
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
    // U9：cat.bg 全是浅色底，深色主题下会变成一屏亮白圆块 → 按主题取色
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    Row(
        Modifier.fillMaxWidth()
            .then(
                if (highlighted) Modifier.background(Primary.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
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
            Modifier.size(40.dp).background(
                if (dark) Color(if (isTransfer) 0xFFFFFFFF else cat.color).copy(alpha = 0.18f)
                else Color(if (isTransfer) 0xFFF3F3F6 else cat.bg),
                CircleShape
            ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                // 对账行用「账」而不是分类首字：它的分类只是个占位（other），真相在 merchant「账户对账」
                if (isTransfer) "转" else if (tx.type == "adjust") "账" else cat.label.take(1),
                fontSize = 16.sp,
                color = Color(if (isTransfer) 0xFF6B7280 else cat.color),
                fontWeight = FontWeight.Medium
            )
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
                        "分享", fontSize = 10.sp, color = com.shanji.app.ui.theme.Primary,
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
        Text(
            amountText,
            fontSize = 15.sp, fontFamily = FontFamily.Monospace,
            color = when {
                isTransfer -> MaterialTheme.colorScheme.onSurfaceVariant
                tx.type == "income" -> com.shanji.app.ui.theme.Green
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

/**
 * 可拖拽的「记一笔」悬浮球（v1.22.2 重做）。
 *
 * 这版按 GitHub 上成熟实现（MeFab_Compose 等）的标准组合重写，不再自己手写 awaitEachGesture：
 * - 拖动用官方 `detectDragGestures`：只有移动超过 touchSlop 才进入拖拽，拖动中逐帧 consume，
 *   跟手更新 offset（不再经过 animateOffsetAsState，避免真机上"拖不动/追手"）；
 * - 点击用普通 `clickable`：没有发生拖动时它才会触发；拖动一旦 consume，clickable 自动取消，
 *   从根上解决「想拖却误开记一笔」；
 * - 松手后 220ms 动画吸附到最近的左/右边缘，纵向比例用 rememberSaveable 保存；
 * - 尺寸 64dp（原 56dp）：真机上更好按住，也更容易和列表行区分。
 */
@Composable
private fun DraggableAddBall(containerSize: IntSize, onClick: () -> Unit) {
    if (containerSize.width <= 0 || containerSize.height <= 0) return
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val ballPx = with(density) { 64.dp.toPx() }
    val marginPx = with(density) { 16.dp.toPx() }
    val minX = marginPx
    val maxX = (containerSize.width - ballPx - marginPx).coerceAtLeast(minX)
    val minY = marginPx
    val maxY = (containerSize.height - ballPx - marginPx).coerceAtLeast(minY)

    var side by rememberSaveable { mutableIntStateOf(1) }   // 0 左 / 1 右
    var yRatio by rememberSaveable { mutableFloatStateOf(0.82f) }
    var offset by remember { mutableStateOf(Offset(if (side == 1) maxX else minX, minY + yRatio * (maxY - minY))) }
    var dragging by remember { mutableStateOf(false) }
    var snapJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    // 画布尺寸变化（首次布局/转屏）：把球校正在合法范围内，不改变用户选定的边与纵向比例
    LaunchedEffect(containerSize) {
        if (!dragging) {
            offset = Offset(
                if (side == 1) maxX else minX,
                minY + yRatio * (maxY - minY)
            )
        }
    }

    fun snapToEdge() {
        val current = offset
        val targetSide = if (current.x + ballPx / 2f < containerSize.width / 2f) 0 else 1
        side = targetSide
        yRatio = ((current.y - minY) / (maxY - minY)).coerceIn(0f, 1f)
        val target = Offset(
            if (targetSide == 1) maxX else minX,
            minY + yRatio * (maxY - minY)
        )
        snapJob?.cancel()
        snapJob = scope.launch {
            androidx.compose.animation.core.animate(
                initialValue = current,
                targetValue = target,
                typeConverter = Offset.VectorConverter,
                animationSpec = tween(220)
            ) { value, _ -> offset = value }
        }
    }

    Box(
        modifier = Modifier
            .offset { IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) }
            .size(64.dp)
            .shadow(12.dp, CircleShape)
            .background(Primary, CircleShape)
            .pointerInput(containerSize) {
                detectDragGestures(
                    onDragStart = {
                        snapJob?.cancel()
                        dragging = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        offset = Offset(
                            (offset.x + dragAmount.x).coerceIn(minX, maxX),
                            (offset.y + dragAmount.y).coerceIn(minY, maxY)
                        )
                    },
                    onDragEnd = {
                        dragging = false
                        snapToEdge()
                    },
                    onDragCancel = {
                        dragging = false
                        snapToEdge()
                    }
                )
            }
            // clickable 必须在 pointerInput 之后：拖动消费了事件，它就不会再触发点击
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "记一笔" },
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Filled.Add, "记一笔", tint = Color.White, modifier = Modifier.size(30.dp))
    }
}
