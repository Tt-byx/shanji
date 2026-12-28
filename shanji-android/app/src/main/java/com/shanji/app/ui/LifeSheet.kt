package com.shanji.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.*
import com.shanji.app.ui.common.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

private val lifeTabs = listOf("我的物价局", "人生切片", "消费规律")
private val periods = listOf(30, 90, 365)
private val stamp = DateTimeFormatter.ofPattern("yyyy.MM.dd  HH:mm")
private fun yuan(n: Double) = "¥" + fmtAmount(n)
private fun diff(n: Double) = (if (n < 0) "−" else if (n > 0) "+" else "") + yuan(abs(n))
private fun percent(n: Double) = String.format(Locale.US, if (abs(n) < .05) "0.0%%" else "%+.1f%%", n)

@Composable
internal fun LifeEntry(txs: List<Tx>) {
    var target by remember { mutableIntStateOf(-1) }
    val icons = listOf(Icons.Outlined.PriceChange, Icons.Outlined.Layers, Icons.Outlined.Fingerprint)
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            lifeTabs.forEachIndexed { i, label ->
                if (i > 0) VerticalDivider(Modifier.height(19.dp), color = MaterialTheme.colorScheme.outline)
                Row(Modifier.weight(1f).heightIn(min = 52.dp).clickable(role = Role.Button) { target = i },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Icon(icons[i], null, Modifier.size(18.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(if (i == 0) "物价局" else label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
    if (target >= 0) LifeSheet(txs, { target = -1 }, target)
}

@Composable
internal fun LifeSheet(txs: List<Tx>, onClose: () -> Unit, initial: Int = 0) {
    val state = personalState()
    val today = LocalDate.now()
    var tab by remember(initial) { mutableIntStateOf(initial.coerceIn(lifeTabs.indices)) }
    val snapshot = remember(AppStore.version.value, txs) { txs.toList() }
    IosFormSheetOverlay("生活观察", onClose, leadingText = "关闭") {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            IosSegmented(lifeTabs, tab, Modifier.padding(vertical = 12.dp)) { tab = it }
            key(tab, state) {
                when (tab) {
                    0 -> Prices(snapshot, today)
                    1 -> Chapters(snapshot, state, today)
                    else -> Findings(snapshot, state.book, today)
                }
            }
        }
    }
}

@Composable
private fun FinePrint(text: String) {
    Text(text, fontSize = 13.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun RangeSelector(days: Int, options: List<Int> = periods, select: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { d -> Choice("$d 天", days == d, Modifier.weight(1f)) { select(d) } }
    }
}

@Composable
private fun Prices(txs: List<Tx>, today: LocalDate) {
    var days by remember { mutableIntStateOf(30) }
    val report = remember(txs, today, days) { priceReport(txs, today, days) }
    var selected by remember(report) { mutableStateOf<PriceLine?>(null) }
    val recent = today.minusDays(days - 1L)
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(11.dp),
        contentPadding = PaddingValues(bottom = 36.dp)) {
        item { RangeSelector(days) { days = it } }
        item {
            val change = report.percent
            if (change != null) {
                SummaryBlock("按上期购买次数估算 · 实付变化", percent(change),
                    "相同次数下，从 ${yuan(report.previous)} 到 ${yuan(report.atCurrentMeans)}")
            } else Panel {
                Text("还没有可比的项目", fontWeight = FontWeight.Bold, fontSize = 19.sp)
                FinePrint("试试更长的周期，或连续几周记下同一道菜的名字。")
            }
        }
        item {
            FinePrint("本期  $recent 至 $today\n上期  ${recent.minusDays(days.toLong())} 至 ${recent.minusDays(1)}")
        }
        item {
            Text("${report.lines.size} 个可比项目  ·  覆盖 ${report.covered} / ${report.count} 笔支出",
                fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }
        items(report.lines) { line ->
            Surface(onClick = { selected = line }, shape = RoundedCornerShape(17.dp),
                color = MaterialTheme.colorScheme.surface) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(line.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        FinePrint("${Categories.of(line.category).label} · 均价 ${yuan(line.oldMean)} → ${yuan(line.newMean)}")
                    }
                    Text(percent(line.percent), fontWeight = FontWeight.SemiBold)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "查看实付走势", Modifier.size(18.dp))
                }
            }
        }
        item {
            FinePrint("仅对比同分类同名事项，两期各记满 2 天。跳过通用名称、明显拼单或加料，以及最高实付超过最低 1.5 倍的项目。规格和折扣也会影响实付。")
        }
    }
    selected?.let { line -> PriceDetail(line) { selected = null } }
}

@Composable
private fun PriceDetail(line: PriceLine, close: () -> Unit) {
    val all = remember(line) { line.old + line.recent }
    IosFormSheetOverlay("实付走势", close, leadingText = "返回") {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Panel {
                Text(line.name, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text("${yuan(line.oldMean)} → ${yuan(line.newMean)}", fontSize = 25.sp, fontWeight = FontWeight.Bold)
                FinePrint("每笔平均实付  ·  上期 ${line.old.size} 笔，本期 ${line.recent.size} 笔")
                val ink = MaterialTheme.colorScheme.onSurface
                val values = remember(all) { all.map { it.amount } }
                val min = values.min()
                val max = values.max()
                val range = max - min
                Canvas(Modifier.fillMaxWidth().height(84.dp).padding(6.dp)) {
                    fun point(i: Int) = Offset(size.width * i / values.lastIndex,
                        size.height * if (range == 0.0) .5f else ((max - values[i]) / range).toFloat())
                    val boundary = (point(line.old.lastIndex).x + point(line.old.size).x) / 2
                    drawLine(ink.copy(alpha = .15f), Offset(boundary, 0f), Offset(boundary, size.height), 1.dp.toPx())
                    values.indices.forEach { i ->
                        val color = ink.copy(alpha = if (i < line.old.size) .38f else 1f)
                        if (i > 0) drawLine(color, point(i - 1), point(i), 2.dp.toPx(), StrokeCap.Round)
                        if (values.size <= 36) drawCircle(color, 3.dp.toPx(), point(i))
                    }
                }
                FinePrint("逐笔实付  ·  最低 ${yuan(min)}，最高 ${yuan(max)}  ·  灰色为上期")
            } }
            item { Panel {
                Measure("支出变化", diff(line.change))
                IosDivider(0.dp)
                Measure("次数变化带来", diff(line.frequency))
                Measure("每笔实付变化带来", diff(line.paid))
                FinePrint("先按上期均价计算次数变化，再按本期次数计算均价变化。若保持上期次数，本期约需 ${yuan(line.sameCount)}。")
            } }
            item { Text("本期", fontWeight = FontWeight.SemiBold) }
            items(line.recent.asReversed()) { Bill(it) }
            item { Text("上期", fontWeight = FontWeight.SemiBold) }
            items(line.old.asReversed()) { Bill(it) }
        }
    }
}

@Composable
private fun Measure(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 15.sp)
        Text(value, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

@Composable
private fun Bill(t: Tx) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Measure(t.merchant.ifBlank { Categories.of(t.category).label }, (if (t.type == "income") "+" else "−") + yuan(t.amount))
            FinePrint(toLocalDateTime(t.ts).format(stamp) + "  ·  " + Categories.of(t.category).label)
            if (t.note.isNotBlank()) FinePrint(t.note)
        }
    }
}

@Composable
private fun Bills(title: String, rows: List<Tx>, close: () -> Unit) {
    IosFormSheetOverlay("账单明细", close, leadingText = "返回") {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            item { Text("$title  ·  ${rows.size} 笔", fontWeight = FontWeight.SemiBold, fontSize = 18.sp) }
            items(rows.sortedByDescending { it.ts }) { Bill(it) }
        }
    }
}

@Composable
private fun Findings(txs: List<Tx>, book: PersonalBook, today: LocalDate) {
    var days by remember { mutableIntStateOf(90) }
    val facts = remember(txs, book.ratings, today, days) { lifeFindings(txs, book, today, days) }
    var selected by remember(facts) { mutableStateOf<LifeFinding?>(null) }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 36.dp)) {
        item { RangeSelector(days) { days = it } }
        item { FinePrint("最近 $days 天  ·  ${today.minusDays(days - 1L)} 至 $today") }
        if (facts.isEmpty()) item {
            Panel {
                Text("还没有明显的规律", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                FinePrint("试试更长的周期。至少在 4 个不同日期记录同一道菜，就能看到第一条用餐发现。")
            }
        }
        items(facts) { fact ->
            val colors = MaterialTheme.colorScheme
            val hero = fact == facts.first()
            Surface(onClick = { selected = fact }, shape = RoundedCornerShape(20.dp),
                color = if (hero) colors.onSurface else colors.surface,
                contentColor = if (hero) colors.surface else colors.onSurface) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(fact.title, fontSize = if (hero) 27.sp else 21.sp, fontWeight = FontWeight.Bold)
                    Text(fact.fact, fontSize = 15.sp, lineHeight = 23.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("查看 ${fact.rows.size} 笔记录", fontSize = 13.sp)
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp))
                    }
                }
            }
        }
    }
    selected?.let { fact -> Bills(fact.title, fact.rows) { selected = null } }
}

@Composable
private fun Chapters(txs: List<Tx>, state: PersonalState, today: LocalDate) {
    var adding by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    val chapters = state.book.chapters.sortedByDescending { it.since }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 36.dp)) {
        item { Choice("＋  添加人生节点", true, Modifier.fillMaxWidth()) { adding = true } }
        if (chapters.isEmpty()) item {
            Panel {
                Text("那次搬家，生活变贵了吗？", fontWeight = FontWeight.Bold, fontSize = 19.sp)
                FinePrint("选一个对你重要的日子，比较前后一样长的两段时间。")
            }
        }
        items(chapters, key = { it.id }) { c ->
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                IosRow(c.name, subtitle = c.since, chevron = true, leading = {
                    Icon(Icons.Outlined.Layers, null, Modifier.size(22.dp))
                }) { selectedId = c.id }
            }
        }
    }
    if (adding) {
        var name by remember { mutableStateOf("") }
        var date by remember { mutableStateOf(today) }
        var pick by remember { mutableStateOf(false) }
        val duplicate = chapters.any { it.name == name.trim() && it.since == date.toString() }
        IosFormSheetOverlay("添加人生节点", { adding = false }, trailingText = "保存",
            trailingEnabled = name.isNotBlank() && date <= today && !duplicate, onTrailing = {
                val chapter = Chapter(UUID.randomUUID().toString(), name.trim(), date.toString())
                state.update { it.copy(chapters = it.chapters + chapter) }
                selectedId = chapter.id
                adding = false
            }) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedTextField(name, { name = it.take(30) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("发生了什么") }, placeholder = { Text("搬家、换工作、开始健身…") },
                    shape = RoundedCornerShape(16.dp))
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                    IosRow("开始日期", value = date.toString(), chevron = true) { pick = true }
                }
                when {
                    date > today -> FinePrint("请选择今天或更早的日期")
                    duplicate -> FinePrint("这一天已有同名节点")
                    else -> FinePrint("开始日期计入新阶段，只比较已经结束的完整日期。")
                }
            }
            if (pick) IosDatePickerOverlay("开始日期", date, { date = it }, { pick = false })
        }
    }
    chapters.firstOrNull { it.id == selectedId }?.let { c ->
        ChapterDetail(txs, c, today, { selectedId = null }) {
            state.update { b -> b.copy(chapters = b.chapters.filterNot { it.id == c.id }) }
            selectedId = null
        }
    }
}

@Composable
private fun ChapterDetail(
    txs: List<Tx>, chapter: Chapter, today: LocalDate, close: () -> Unit, remove: () -> Unit
) {
    var days by remember { mutableIntStateOf(30) }
    var confirm by remember { mutableStateOf(false) }
    val since = LocalDate.parse(chapter.since)
    val c = remember(txs, since, today, days) { compareLife(txs, since, today, days) }
    val rows = remember(c) { c.before + c.after }
    var source by remember(c) { mutableStateOf<Pair<String, List<Tx>>?>(null) }
    IosFormSheetOverlay("人生切片", close, leadingText = "返回", trailingText = "移除", onTrailing = { confirm = true }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(chapter.name, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                FinePrint("始于 ${chapter.since}")
            }
            item { RangeSelector(days, listOf(7, 30, 90)) { days = it } }
            if (c.days > 0) item {
                FinePrint("之前  ${since.minusDays(c.days)} 至 ${since.minusDays(1)}\n之后  $since 至 ${since.plusDays(c.days - 1)}")
            }
            if (!c.comparable) item {
                Panel {
                    Text("等待前后两段支出记录", fontWeight = FontWeight.Bold)
                    FinePrint("从节点当天开始，按前后相同天数比较。今天还没结束，明天再计入。")
                }
            } else {
                item {
                    SummaryBlock("前后各 ${c.days} 天  ·  支出变化", diff(round2(c.current.expense - c.previous.expense)),
                        "${yuan(c.previous.expense)} → ${yuan(c.current.expense)}")
                }
                item {
                    Panel {
                        val categories = rows.filter { it.type == "expense" }.groupBy { it.category }
                            .entries.sortedByDescending { (_, list) -> list.sumOf { it.amount } }
                        Text("分类支出", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        categories.forEach { (key, bills) ->
                            val label = Categories.of(key).label
                            val (old, recent) = bills.partition { toLocalDateTime(it.ts).toLocalDate() < since }
                            val a = round2(old.sumOf { it.amount })
                            val b = round2(recent.sumOf { it.amount })
                            IosDivider(0.dp)
                            Column(Modifier.fillMaxWidth().clickable { source = label to bills }.padding(vertical = 4.dp)) {
                                Measure(label, diff(round2(b - a)))
                                FinePrint("${yuan(a)} → ${yuan(b)}")
                            }
                        }
                    }
                }
                if (rows.any { it.type == "income" }) item {
                    Panel {
                        Measure("收入", "${yuan(c.previous.income)} → ${yuan(c.current.income)}")
                        Measure("结余", "${yuan(c.previous.balance)} → ${yuan(c.current.balance)}")
                    }
                }
                item {
                    Panel {
                        Text("单笔最高支出", fontWeight = FontWeight.SemiBold)
                        listOf("之前" to c.before, "之后" to c.after).forEach { (label, period) ->
                            val bill = period.filter { it.type == "expense" }.maxBy { it.amount }
                            Measure("$label · ${bill.merchant.ifBlank { Categories.of(bill.category).label }}", yuan(bill.amount))
                        }
                    }
                }
            }
            if (rows.isNotEmpty()) item {
                Choice("查看 ${rows.size} 笔收支", false, Modifier.fillMaxWidth()) { source = chapter.name to rows }
            }
            item { FinePrint("只统计已记账的收支。最长对比天数由第一笔收支日期和昨天共同决定，漏记和大额消费会影响结果。") }
        }
        if (confirm) ConfirmDeleteDialog("移除「${chapter.name}」？", "保留全部原始账单。", onConfirm = remove, onDismiss = { confirm = false })
        source?.let { (name, list) -> Bills(name, list) { source = null } }
    }
}
