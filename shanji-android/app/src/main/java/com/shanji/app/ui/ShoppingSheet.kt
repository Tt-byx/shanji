package com.shanji.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.*
import com.shanji.app.ui.common.*
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun ShoppingReminder(txs: List<Tx>, name: String, price: Double) {
    if (name.trim().length < 2) return
    val book = personalState().book
    val today = LocalDate.now()
    val tx = remember(name, AppStore.version.value, book, today) {
        Shopping.history(name, txs, book, today).firstOrNull { it.id in book.notes }
    } ?: return
    var show by remember { mutableStateOf(false) }
    val note = book.notes.getValue(tx.id)
    IosRow("上次买过 · ${book.names[tx.id] ?: tx.merchant}",
        subtitle = note.review.ifBlank { note.reason }, chevron = true) { show = true }
    if (show) ShoppingSheet(txs, { show = false }, name, price)
}

@Composable
internal fun ShoppingSheet(txs: List<Tx>, onClose: () -> Unit, name: String = "", price: Double = 0.0,
                           onRecord: ((String) -> Unit)? = null) {
    val state = personalState()
    val today = LocalDate.now()
    val ctx = LocalContext.current
    var title by remember(name) { mutableStateOf(name.trim().take(30)) }
    var cost by remember(price) { mutableStateOf(if (price > 0 && price.isFinite()) fmtInput(price) else "") }
    var reason by remember { mutableStateOf("") }
    var days by remember { mutableIntStateOf(3) }
    var simulate by remember { mutableStateOf(false) }
    var pending by remember(state) { mutableStateOf<String?>(null) }
    val amount = cost.toDoubleOrNull() ?: 0.0
    val validAmount = amount > 0 && amount < 100000000
    val wishName = title.trim()
    val book = state.book
    val exists = book.wishes.any { !it.dropped && it.name == wishName }
    val canAdd = wishName.isNotBlank() && validAmount && !exists && pending == null
    val version = AppStore.version.value
    val similar = remember(wishName, version, book, today) { Shopping.history(wishName, txs, book, today) }
    val dropped = book.wishes.filter { it.dropped && Shopping.similar(wishName, it.name) }
    val meals = remember(version, today) { Shopping.lunches(txs, today) }
    val budget = AppStore.budgets.total()
    val after = remember(version, amount, today, budget) { Shopping.afterBudget(amount, txs, budget, today) }
    var evidence by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pending, state) {
        val id = pending ?: return@LaunchedEffect
        val stored = withTimeoutOrNull(5000L) {
            snapshotFlow { state.book.wishes.any { it.id == id } }.first { it }
        }
        if (stored == true) {
            AppSnack.show(ctx, "已加入购物冷静期")
            onClose()
        } else pending = null
    }

    IosFormSheetOverlay("购买分析", onClose, leadingText = "关闭",
        trailingText = if (onRecord != null) "已买，记账" else null, trailingEnabled = pending == null,
        onTrailing = { onRecord?.invoke(wishName) }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 36.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                ShoppingBlock {
                    if (onRecord != null) Caption("商品截图  ·  请核对预计价格，尚未记账")
                    OutlinedTextField(title, { title = it.take(30) }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("想买什么") }, shape = RoundedCornerShape(14.dp))
                    OutlinedTextField(cost, { if (validAmountInput(it)) cost = it }, Modifier.fillMaxWidth(),
                        label = { Text("预计价格") }, prefix = { Text("¥ ") }, shape = RoundedCornerShape(14.dp),
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    if (!validAmount && cost.isNotBlank()) Caption("请输入大于 0 且小于 1 亿元的价格")
                }
            }
            if (validAmount) item {
                val equivalent = Shopping.lunchEquivalent(amount, meals)
                ShoppingBlock {
                    if (after != null) {
                        Text(if (after < 0) "买下后将超出本月预算" else "买下后本月预算还剩", fontSize = 14.sp)
                        Text("¥" + fmtAmount(abs(after)), fontWeight = FontWeight.Bold, fontSize = 28.sp)
                        DetailButton("总预算 ¥${fmtAmount(budget)}  ·  查看本月支出") { evidence = "本月支出" }
                    } else Caption("设置月总预算后可以查看购买余量")
                    if (equivalent != null) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        DetailButton("约等于 ${String.format(java.util.Locale.US, "%.1f", equivalent)} 顿午饭") { evidence = "近 90 天午饭" }
                    }
                    book.pay?.let { Caption("按你的真实时薪，约合 ${it.duration(amount)}") }
                    Choice("模拟购买", true, Modifier.fillMaxWidth()) { simulate = true }
                }
            }
            if (similar.isNotEmpty()) item { ShoppingHistory(similar, book, today) { evidence = "相似消费" } }
            items(dropped, key = { "dropped_${it.id}" }) { w ->
                ShoppingBlock {
                    Text("曾经放弃 · ${w.name}", fontWeight = FontWeight.SemiBold)
                    Caption("${w.since} 加入清单  ·  ¥${fmtAmount(w.price)}")
                    book.notes[w.id]?.let {
                        if (it.reason.isNotBlank()) Text("当时想买  ${it.reason}")
                        if (it.review.isNotBlank()) Text("后来没买  ${it.review}")
                    }
                }
            }
            item {
                ShoppingBlock {
                    Text("先想几天", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1, 3, 7, 30).forEach { n -> Choice("$n 天", days == n, Modifier.weight(1f)) { days = n } }
                    }
                    NoteInput(reason, "为什么想买（选填）") { reason = it }
                    Caption("到 ${today.plusDays(days.toLong())} 再决定，加入清单不会记账。")
                    Button(onClick = {
                        val w = Wish(wishName, amount, today.toString(), days, id = java.util.UUID.randomUUID().toString())
                        val message = PurchaseNote(reason.trim())
                        pending = w.id
                        state.update { b ->
                            if (b.wishes.any { !it.dropped && it.name == wishName }) b else
                                Shopping.annotate(b.copy(wishes = listOf(w) + b.wishes), w.id, message)
                        }
                    }, enabled = canAdd, shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface,
                            contentColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(when {
                            pending != null -> "保存中"
                            exists -> "清单中已有同名物品"
                            else -> "加入冷静期"
                        })
                    }
                }
            }
        }
    }
    if (simulate) PurchaseSimulation(txs, wishName, amount, today) { simulate = false }
    evidence?.let { label ->
        val records = when (label) {
            "相似消费" -> similar
            "本月支出" -> Ledger.monthTx(txs, YearMonth.from(today)).filter { it.type == "expense" }.sortedByDescending { it.ts }
            else -> meals
        }
        IosFormSheetOverlay(label, { evidence = null }, leadingText = "返回") {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    val extra = if (label == "近 90 天午饭") {
                        val n = meals.map { toLocalDateTime(it.ts).toLocalDate() }.distinct().size
                        " · 按 $n 天均摊，含推测餐次"
                    } else ""
                    Text("${records.size} 笔 · ¥${fmtAmount(records.sumOf { it.amount })}$extra")
                }
                items(records, key = { it.id }) { t ->
                    ShoppingBlock {
                        IosRow(book.names[t.id] ?: t.merchant, value = "¥" + fmtAmount(t.amount),
                            subtitle = "${toLocalDateTime(t.ts).toLocalDate()}  ${t.note}")
                        if (label == "相似消费") {
                            val note = book.notes[t.id]
                            if (!note?.reason.isNullOrBlank()) Text("当时想买  ${note?.reason}")
                            if (!note?.review.isNullOrBlank()) Text("用后留言  ${note?.review}")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShoppingHistory(rows: List<Tx>, book: PersonalBook, today: LocalDate, onOpen: () -> Unit) {
    val reviewed = rows.filter { it.id in book.ratings }
    val owned = rows.firstOrNull { it.id in book.possessions }
    val memory = rows.firstOrNull { !book.notes[it.id]?.review.isNullOrBlank() }
        ?: rows.firstOrNull { it.id in book.notes }
    ShoppingBlock {
        if (memory != null) {
            val note = book.notes.getValue(memory.id)
            Caption("来自 ${toLocalDateTime(memory.ts).toLocalDate()} 的消费手记")
            Text("“${note.review.ifBlank { note.reason }}”", fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 27.sp)
            Caption((book.names[memory.id] ?: memory.merchant) + "  ·  ¥${fmtAmount(memory.amount)}")
        }
        if (owned != null) Text("已持有「${book.names[owned.id] ?: owned.merchant}」${ownedDays(owned, today)} 天")
        DetailButton("相似 ${rows.size} 笔   ·   已评 ${reviewed.size} 笔   ·   后悔 ${reviewed.count { book.ratings[it.id] == -1 }} 笔", onOpen)
    }
}

@Composable
private fun PurchaseSimulation(txs: List<Tx>, name: String, amount: Double, today: LocalDate, close: () -> Unit) {
    val goals = AppStore.goals.list.toList()
    val accounts = AppStore.accounts.list.toList()
    var duration by remember { mutableIntStateOf(12) }
    val (base, result) = remember(AppStore.version.value, goals, accounts, name, amount, today, duration) {
        val actual = txs.filter { toLocalDateTime(it.ts).toLocalDate() <= today }
        SimulationEngine.run(actual, accounts, goals, Scenario(duration), today) to
            SimulationEngine.run(actual, accounts, goals, Scenario(duration, oneOffs = listOf(OneOff(1, amount, name))), today)
    }
    IosFormSheetOverlay("购买沙盘", close, leadingText = "返回") {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                SummaryBlock(name.ifBlank { "一次性支出" } + "  ·  下月购买", "¥" + fmtAmount(amount),
                    "从下月起，按近期收入和支出的月中位数推演")
            }
            item {
                val terms = listOf(3, 6, 12)
                IosSegmented(terms.map { "$it 个月" }, terms.indexOf(duration)) { duration = terms[it] }
            }
            if (result.baseline.monthsUsed == 0) item { Caption("账本还没有收支数据，可先加入冷静期。") }
            else {
                if (!result.dataSufficient) item { Caption("可用记录仅 ${result.baseline.monthsUsed} 个月，结果仅供参考。") }
                if (result.goalImpacts.isNotEmpty()) item {
                    ShoppingBlock {
                        Text("储蓄目标", fontWeight = FontWeight.Bold)
                        result.goalImpacts.forEachIndexed { i, g ->
                            fun eta(m: Int?) = when (m) {
                                0 -> "已达成"
                                null -> "期内未达成"
                                else -> "第 ${m} 个月"
                            }
                            Text(g.name)
                            Caption("原计划 ${eta(base.goalImpacts[i].simulatedDoneMonth)} → 购买后 ${eta(g.simulatedDoneMonth)}")
                        }
                    }
                }
                item {
                    ShoppingBlock {
                        Text("月末账户合计", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Caption("当前 ¥${fmtAmount(result.baseline.startingCash)}   ·   含初始余额")
                        AmountLine("月份", "不买", "购买后")
                        result.months.forEachIndexed { i, point ->
                            AmountLine(point.label, fmtAmount(base.months[i].cumulative), fmtAmount(point.cumulative))
                        }
                    }
                }
                item {
                    Caption("沙盘基线  ·  收入 ¥${fmtAmount(result.baseline.incomeMedian)} / 月，支出 ¥${fmtAmount(result.baseline.expenseMedian)} / 月。每个目标独立推演，模拟不会修改账本。")
                }
            }
        }
    }
}

@Composable
private fun AmountLine(label: String, before: String, after: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.width(42.dp), fontSize = 14.sp)
        Text(before, Modifier.weight(1f), fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End)
        Text(after, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable
private fun ShoppingBlock(content: @Composable ColumnScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun Caption(label: String) {
    Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 19.sp)
}

@Composable
private fun DetailButton(label: String, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = click).heightIn(min = 42.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Text("›", fontSize = 20.sp)
    }
}

@Composable
private fun NoteInput(value: String, label: String, edit: (String) -> Unit) {
    OutlinedTextField(value, { edit(it.take(120)) }, label = { Text(label) }, modifier = Modifier.fillMaxWidth(),
        maxLines = 4, shape = RoundedCornerShape(14.dp))
}

@Composable
internal fun PurchaseEditor(state: PersonalState, id: String, title: String, wish: Boolean, dropped: Boolean,
                            close: () -> Unit) {
    val previous = state.book.notes[id] ?: PurchaseNote()
    var reason by remember(id) { mutableStateOf(previous.reason) }
    var review by remember(id) { mutableStateOf(previous.review) }
    IosFormSheetOverlay(if (wish) "购买理由" else "写给未来的自己", close, trailingText = "保存", onTrailing = {
        state.update { book ->
            if (wish && book.wishes.none { it.id == id }) book
            else Shopping.annotate(book, id, PurchaseNote(reason.trim(), review.trim()))
        }
        close()
    }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            NoteInput(reason, "当时为什么想买") { reason = it }
            if (!wish || dropped) NoteInput(review, if (dropped) "最后为什么放弃" else "现在用得怎么样") { review = it }
            Caption("以后考虑相似物品时，闪记会带你回到这里。清空并保存可移除留言。")
        }
    }
}

@Composable
internal fun AlternativesSheet(txs: List<Tx>, book: PersonalBook, close: () -> Unit) {
    val today = LocalDate.now()
    var rules by remember { mutableStateOf(setOf(Shopping.Rule.REGRET)) }
    var overrides by remember { mutableStateOf(emptyMap<String, Boolean>()) }
    var search by remember { mutableStateOf("") }
    var selectedOnly by remember { mutableStateOf(false) }
    val actual = remember(AppStore.version.value, today) { txs.filter { toLocalDateTime(it.ts).toLocalDate() <= today } }
    val entries = remember(actual, book, today, rules, overrides) { Shopping.alternatives(actual, book, today, rules, overrides) }
    val picked = entries.filter { it.retained > 0 }
    val savings = picked.sumOf { it.retained }
    val goals = AppStore.goals.list.filter { !it.done && it.target > 0 }
    val shown = (if (selectedOnly) picked else entries).filter {
        it.tx.merchant.contains(search.trim(), true) || it.tx.note.contains(search.trim(), true)
    }
    IosFormSheetOverlay("如果当初没买", close, leadingText = "关闭") {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 36.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                SummaryBlock("过去一年 · ${picked.size} 笔理论可留", "¥${fmtAmount(savings)}",
                    "${today.minusYears(1).plusDays(1)} 至 $today  ·  不改变实际账本")
            }
            item {
                ShoppingBlock {
                    Shopping.Rule.entries.forEach { rule ->
                        IosSwitchRow(rule.label, rule in rules) {
                            rules = if (it) rules + rule else rules - rule
                            overrides = emptyMap()
                        }
                    }
                    Caption("按评价、商户和备注匹配，同一笔只算一次。切换规则会清除手动选择。")
                    if (overrides.isNotEmpty()) DetailButton("清除 ${overrides.size} 项手动选择") { overrides = emptyMap() }
                }
            }
            items(goals, key = { "goal_${it.id}" }) { goal ->
                val saved = GoalMath.progress(goal, actual, today).saved
                val gain = Shopping.forGoal(goal, picked)
                ShoppingBlock {
                    Text(goal.name, fontWeight = FontWeight.Bold)
                    Text("实际结余 ¥${fmtAmount(saved)}", fontSize = 14.sp)
                    IosProgressBar((saved / goal.target).toFloat().coerceIn(0f, 1f))
                    Text("模拟结余 ¥${fmtAmount(saved + gain)}", fontSize = 14.sp)
                    IosProgressBar(((saved + gain) / goal.target).toFloat().coerceIn(0f, 1f))
                    Caption("目标 ¥${fmtAmount(goal.target)}  ·  只计算目标建立后的支出")
                }
            }
            item {
                IosSegmented(listOf("逐笔选择", "已选 ${picked.size} 笔"), if (selectedOnly) 1 else 0) { selectedOnly = it == 1 }
                Spacer(Modifier.height(10.dp))
                IosSearchField(search, "搜索商户或备注", { search = it })
            }
            if (shown.isEmpty()) item { Caption("没有符合条件的支出") }
            items(shown, key = { "entry_${it.tx.id}" }) { row ->
                val t = row.tx
                val chosen = row.retained > 0
                Surface(onClick = { overrides = overrides + (t.id to !chosen) },
                    color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(16.dp)) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        IosCheckmark(chosen)
                        Column(Modifier.weight(1f)) {
                            Text(t.merchant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Caption("${toLocalDateTime(t.ts).toLocalDate()}  ·  ¥${fmtAmount(t.amount)}")
                            if (row.rule != null) Caption(row.rule.label)
                        }
                        if (chosen) Text("+¥${fmtAmount(row.retained)}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

