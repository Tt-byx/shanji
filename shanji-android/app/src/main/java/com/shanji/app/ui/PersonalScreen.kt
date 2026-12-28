package com.shanji.app.ui

import com.shanji.app.data.Ledgers

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.*
import com.shanji.app.ui.common.*
import java.time.LocalDate
import java.time.YearMonth

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items

@Composable
internal fun Choice(label: String, active: Boolean, modifier: Modifier = Modifier, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = click, modifier = modifier.heightIn(min = 42.dp), shape = RoundedCornerShape(13.dp),
        color = if (active) colors.onSurface else colors.surfaceVariant,
        contentColor = if (active) colors.surface else colors.onSurface) {
        Box(Modifier.padding(6.dp), contentAlignment = Alignment.Center) { Text(label, fontSize = 14.sp) }
    }
}

@Composable
internal fun SummaryBlock(label: String, figure: String, caption: String) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), color = colors.onSurface, contentColor = colors.surface,
        shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, fontSize = 14.sp)
            Text(figure, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Text(caption, fontSize = 13.sp, color = colors.surface.copy(alpha = .76f))
        }
    }
}

@Composable
internal fun PersonalEntry(txs: List<Tx>) {
    val state = personalState()
    var page by remember { mutableIntStateOf(-1) }
    val today = LocalDate.now()
    val spending = remember(AppStore.version.value, today) {
        txs.filter { it.type == "expense" && toLocalDateTime(it.ts).toLocalDate() <= today }.sortedByDescending { it.ts }
    }
    val due = spending.count { Shopping.due(it, state.book, today) }
    val tabs = listOf("消费回顾", "冷静期", "我的物品")
    IosSectionHeader("消费手记")
    IosGroup {
        IosRow("消费回顾", subtitle = "记录值不值得，看看后悔指数", value = if (due > 0) "$due 笔待评" else null,
            leading = { Icon(Icons.Outlined.ThumbUp, null, Modifier.size(21.dp)) }, chevron = true) { page = 0 }
        IosDivider()
        IosRow("购物冷静期", value = "${state.book.wishes.count { !it.dropped }} 件想买",
            leading = { Icon(Icons.Outlined.HourglassEmpty, null, Modifier.size(21.dp)) }, chevron = true) { page = 1 }
        IosDivider()
        IosRow("我的物品", value = "${spending.count { it.id in state.book.possessions }} 件",
            leading = { Icon(Icons.Outlined.Inventory2, null, Modifier.size(21.dp)) }, chevron = true) { page = 2 }
        IosDivider()
        IosRow("购买分析", subtitle = "翻看旧留言，模拟一笔支出",
            leading = { Icon(Icons.Outlined.ShoppingBag, null, Modifier.size(21.dp)) }, chevron = true) { page = 3 }
        IosDivider()
        IosRow("如果当初没买", leading = { Icon(Icons.Outlined.History, null, Modifier.size(21.dp)) },
            chevron = true) { page = 4 }
    }
    if (!Ledgers.offline && state.loggedIn) GuestImport(state)
    if (!Ledgers.offline && state.pending > 0) Text("卡片与手记有 ${state.pending} 项待同步", fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp))
    if (page == 3) ShoppingSheet(txs, { page = -1 })
    if (page == 4) AlternativesSheet(txs, state.book) { page = -1 }
    if (page !in tabs.indices) return
    IosFormSheetOverlay(tabs[page], { page = -1 }, leadingText = "关闭") {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            IosSegmented(tabs, page, Modifier.padding(vertical = 12.dp)) { page = it }
            key(page) {
                if (page == 1) WishList(state, today, txs) else PurchaseList(state, spending, today, page == 2)
            }
        }
    }
}

@Composable
private fun PurchaseList(state: PersonalState, txs: List<Tx>, today: LocalDate, assets: Boolean) {
    val b = state.book
    val owned = txs.filter { it.id in b.possessions }
    val reviewed = b.reviewed(txs)
    val choices = if (assets) listOf("已收录", "从账单添加") else listOf("待回顾", "已评价", "全部")
    var mode by remember { mutableIntStateOf(if (assets && owned.isEmpty()) 1 else 0) }
    var renaming by remember { mutableStateOf<Tx?>(null) }
    var commenting by remember { mutableStateOf<Tx?>(null) }
    commenting?.let { t ->
        PurchaseEditor(state, t.id, b.names[t.id] ?: t.merchant, false, false) { commenting = null }
    }
    var search by remember { mutableStateOf("") }
    renaming?.let { tx ->
        var name by remember { mutableStateOf(b.names[tx.id] ?: tx.merchant) }
        AlertDialog(onDismissRequest = { renaming = null }, title = { Text("物品名称") },
            text = { OutlinedTextField(name, { name = it.take(30) }, singleLine = true,
                supportingText = { Text("原账单的商户名称保持不变") }) },
            containerColor = MaterialTheme.colorScheme.surface,
            confirmButton = { TextButton({
                state.update { it.copy(names = it.names + (tx.id to name.trim())) }
                renaming = null
            }, enabled = name.isNotBlank()) { Text("保存") } },
            dismissButton = { TextButton({ renaming = null }) { Text("取消") } })
    }
    val rows = when {
        assets && mode == 0 -> owned
        assets -> txs.filter { it.id !in b.possessions }.sortedBy { it.category != "shopping" }
        mode == 0 -> txs.filter { Shopping.due(it, b, today) }
        mode == 1 -> txs.filter { it.id in b.ratings || !b.notes[it.id]?.review.isNullOrBlank() }
        else -> txs
    }.filter { it.merchant.contains(search.trim(), true) || it.note.contains(search.trim(), true) }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 36.dp)) {
        item {
            if (assets) SummaryBlock("购入总额 · ${owned.size} 件", "¥" + fmtAmount(owned.sumOf { it.amount }),
                "合计日均 ¥" + fmtAmount(owned.sumOf { it.amount / ownedDays(it, today) }) + "  ·  购入当天算第 1 天")
            else SummaryBlock("消费后悔指数", b.regret(txs)?.let { "%.1f%%".format(it) } ?: "尚未评价",
                "后悔金额 ¥" + fmtAmount(reviewed.filter { b.ratings[it.id] == -1 }.sumOf { it.amount }) +
                    "  /  已评 ¥" + fmtAmount(reviewed.sumOf { it.amount }))
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                choices.forEachIndexed { i, label -> Choice(label, mode == i, Modifier.weight(1f)) { mode = i; search = "" } }
            }
        }
        if (assets && mode == 1 || !assets && mode == 2) item {
            OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("搜索商户或备注") }, shape = RoundedCornerShape(15.dp))
        }
        item {
            Text(when {
                assets -> "按购入价 ÷ 持有天数估算。移出物品不会删除账单。"
                mode == 0 -> "写过购买理由的支出满 30 天后回顾。其他满 100 元的购物满 7 天后回顾。"
                else -> "后悔指数 = 后悔金额 ÷ 已评价支出。再点一次可取消评价。"
            }, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
        if (rows.isEmpty()) item { Text("暂无符合条件的支出", Modifier.padding(vertical = 28.dp)) }
        items(rows, key = { it.id }) { t ->
            Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (assets) b.names[t.id] ?: t.merchant else t.merchant, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        if (assets && t.id in b.possessions) IconButton({ renaming = t }) {
                            Icon(Icons.Outlined.Edit, "修改物品名称", Modifier.size(18.dp))
                        }
                        Text("¥" + fmtAmount(t.amount), fontWeight = FontWeight.SemiBold)
                    }
                    Text(toLocalDateTime(t.ts).toLocalDate().toString() + "  " + t.note,
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                    if (!assets || t.id in b.possessions) {
                        val note = b.notes[t.id]
                        if (!note?.reason.isNullOrBlank()) Text("当时想买  ${note?.reason}", fontSize = 14.sp)
                        IosRow(note?.review?.ifBlank { null } ?: "给以后的自己留言",
                            chevron = true, modifier = Modifier.fillMaxWidth()) { commenting = t }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (assets) {
                            val days = ownedDays(t, today)
                            Text("$days 天 · ¥" + fmtAmount(t.amount / days) + " / 天", Modifier.weight(1f), fontSize = 14.sp)
                            val has = t.id in b.possessions
                            Choice(if (has) "移出" else "＋ 收录", !has) {
                                state.update { it.copy(possessions = if (has) it.possessions - t.id else it.possessions + t.id,
                                    names = if (has) it.names - t.id else it.names) }
                                if (!has) mode = 0
                            }
                        } else listOf("值得", "一般", "后悔").forEachIndexed { i, label ->
                            val score = 1 - i
                            val selected = b.ratings[t.id] == score
                            Choice(label, selected, Modifier.weight(1f)) {
                                state.update { it.copy(ratings = if (selected) it.ratings - t.id else it.ratings + (t.id to score)) }
                            }
                        }
                    }
                }
            }
        }
        item { Text(if (Ledgers.offline) "手记保存在本机，导出账本备份时会一并保存。"
            else "手记随当前账号同步，未登录时仅保存在本机。", fontSize = 12.sp) }
    }
}

@Composable
internal fun WishesSheet(txs: List<Tx>, onClose: () -> Unit) {
    val state = personalState()
    IosFormSheetOverlay("购物冷静期", onClose, leadingText = "关闭") {
        Box(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
            WishList(state, LocalDate.now(), txs)
        }
    }
}

@Composable
private fun WishList(state: PersonalState, today: LocalDate, txs: List<Tx>) {
    val wishes = state.book.wishes
    var adding by remember { mutableStateOf(false) }
    var buying by remember { mutableStateOf<Wish?>(null) }
    var removing by remember { mutableStateOf<Wish?>(null) }
    var editing by remember { mutableStateOf<Wish?>(null) }
    editing?.let { w -> PurchaseEditor(state, w.id, w.name, true, w.dropped) { editing = null } }
    val budget = AppStore.budgets.total()
    val spent = BudgetCalc.spentTotal(txs, YearMonth.from(today))
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 36.dp)) {
        item {
            SummaryBlock("考虑中 · ${wishes.count { !it.dropped }} 件", "¥" + fmtAmount(wishes.filterNot { it.dropped }.sumOf { it.price }),
                "已放弃 ¥" + fmtAmount(wishes.filter { it.dropped }.sumOf { it.price }) + "  ·  不计入收支")
        }
        item { Choice("＋  加入想买清单", true, Modifier.fillMaxWidth()) { adding = true } }
        item { Text(if (Ledgers.offline) "到期后可转为记账，保存成功才产生支出。"
            else "到期后可转为记账，保存成功才产生支出。清单随当前账号同步。",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(wishes.sortedBy { it.dropped }, key = { it.id }) { wish ->
            val days = wish.remaining(today)
            Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(wish.name, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("¥" + fmtAmount(wish.price), fontWeight = FontWeight.SemiBold)
                    }
                    Text(wish.since + "  ·  " + when {
                        wish.dropped -> "已放弃"
                        days == 0L -> "冷静期已结束"
                        else -> "还剩 $days 天"
                    }, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!wish.dropped && budget > 0) {
                        val after = budget - spent - wish.price
                        Text((if (after < 0) "购买后将超预算 ¥" else "购买后预算余 ¥") + fmtAmount(kotlin.math.abs(after)))
                    }
                    val note = state.book.notes[wish.id]
                    IosRow(note?.reason?.ifBlank { null } ?: "当时为什么想买",
                        subtitle = if (wish.dropped) note?.review?.ifBlank { null } ?: "记下放弃理由" else null,
                        chevron = true) { editing = wish }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (wish.dropped && wishes.any { !it.dropped && it.name == wish.name }) {
                            Text("同名物品考虑中", Modifier.weight(1f), fontSize = 13.sp)
                        } else Choice(if (wish.dropped) "重新考虑" else "不买了", false, Modifier.weight(1f)) {
                            state.update { b -> b.copy(wishes = b.wishes.map { if (it != wish) it else
                                if (wish.dropped) it.copy(dropped = false, since = today.toString()) else it.copy(dropped = true) }) }
                        }
                        if (!wish.dropped && days == 0L) Choice("购买并记账", true, Modifier.weight(1f)) { buying = wish }
                        IconButton({ removing = wish }) { Icon(Icons.Outlined.DeleteOutline, "删除清单项", Modifier.size(19.dp)) }
                    }
                }
            }
        }
    }
    removing?.let { w -> ConfirmDeleteDialog(title = "移除「${w.name}」？", message = "不会影响已有账单。",
        onConfirm = { state.update { it.copy(wishes = it.wishes.filterNot { item -> item.id == w.id },
            notes = it.notes - w.id) }; removing = null }, onDismiss = { removing = null }) }
    buying?.let { w ->
        FormWindow({ buying = null }) {
            RecordSheet(null, { buying = null }, presetMerchant = w.name, presetAmount = w.price,
                presetCategory = "shopping", onRecorded = { t ->
                    if (t.type == "expense") state.update { Shopping.bought(it, w, t) }
                    buying = null
                })
        }
    }
    if (adding) ShoppingSheet(txs, { adding = false })
}

@Composable
private fun GuestImport(state: PersonalState) {
    val ctx = LocalContext.current
    val guest by remember(ctx) { PersonalStore.observe(ctx, "") }.collectAsState(initial = PersonalBook())
    val merged = remember(guest, state.book) { PersonalStore.combine(state.book, guest) }
    fun PersonalBook.countItems() = watches.size + ratings.size + possessions.size + wishes.size +
        notes.size + chapters.size + trials.size + if (pay == null) 0 else 1
    val count = merged.countItems() - state.book.countItems()
    if (count <= 0) return
    var confirm by remember(state) { mutableStateOf(false) }
    TextButton({ confirm = true }) { Text("从本机访客手记导入 $count 项") }
    if (confirm) IosAlert(
        title = "导入到 ${SyncManager.username(ctx)}？",
        message = "将访客的卡片和手记复制到当前账号并同步。已有内容优先，访客原件保留。",
        confirmText = "导入", onDismiss = { confirm = false },
        onConfirm = {
            confirm = false
            state.update { PersonalStore.combine(it, guest) }
        }
    )
}
