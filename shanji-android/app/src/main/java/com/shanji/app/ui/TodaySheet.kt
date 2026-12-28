package com.shanji.app.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.*
import com.shanji.app.ui.common.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.MonthDay
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// A presentation preference on this device. The account and guest settings are independent.
@Composable
private fun rememberBrief(): MutableState<Boolean> {
    val app = LocalContext.current.applicationContext
    val prefs = remember(app) { app.getSharedPreferences(com.shanji.app.data.Ledgers.key(app, "today_card"), Context.MODE_PRIVATE) }
    val key = remember(SyncManager.revision.value) { "show:" + PersonalStore.scope(app) }
    val state = remember(key) { mutableStateOf(prefs.getBoolean(key, true)) }
    DisposableEffect(key) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, k ->
            if (k == key) state.value = p.getBoolean(key, true)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    LaunchedEffect(state.value, key) {
        if (state.value != prefs.getBoolean(key, true)) prefs.edit().putBoolean(key, state.value).apply()
    }
    return state
}

private data class TodayData(
    val now: LocalDateTime, val menu: Menu, val memories: List<MemoryDay>,
    val entries: List<Tx>, val todayRows: List<Tx>
)

@Composable
private fun todayData(txs: List<Tx>, book: PersonalBook): TodayData? {
    val diningBudget = AppStore.budgets.ofCategory("dining")
    val version = AppStore.version.value
    val result by produceState<TodayData?>(null, version, book, diningBudget) {
        val snapshot = txs.toList()
        while (true) {
            val now = LocalDateTime.now()
            value = withContext(Dispatchers.Default) {
                val menu = buildMenu(snapshot, book, now, diningBudget)
                TodayData(now, menu, memoryDays(snapshot, book, menu, now), snapshot,
                    pastDay(snapshot, now.toLocalDate(), now))
            }
            delay((60L - now.minute) * 60_000L - now.second * 1_000L)
        }
    }
    return result
}

@Composable
internal fun TodayBrief(txs: List<Tx>, plan: DailyPlan?, onOpen: () -> Unit) {
    var enabled by rememberBrief()
    if (!enabled) return
    val personal = personalState()
    val book = personal.book
    val data = key(personal) { todayData(txs, book) } ?: return
    val today = data.now.toLocalDate()
    val hour = data.now.hour
    val due = book.wishes.firstOrNull { !it.dropped && LocalDate.parse(it.since).plusDays(it.days.toLong()) == today }
    val anniversary = data.memories.firstOrNull {
        (it.date < today || it.caption == "人生切片") && MonthDay.from(it.date) == MonthDay.from(today)
    }
    val meal = mealNow(hour)
    val dish = data.menu.choices(meal, MenuMode.REGULAR).firstOrNull()
    var wish by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<LocalDate?>(null) }
    var archive by remember { mutableStateOf(false) }
    if (wish) WishesSheet(txs, { wish = false })
    if (archive) TodaySheet(txs, { archive = false }, memories = true)
    detail?.let { d ->
        MemoryDetails(data, d, plan.takeIf { d == today }, { detail = null }) {
            detail = null
            archive = true
        }
    }
    val caption: String
    val headline: String
    val icon: ImageVector
    val open: () -> Unit
    when {
        due != null -> {
            caption = "冷静期今天结束"
            headline = due.name
            icon = Icons.Outlined.HourglassEmpty
            open = { wish = true }
        }
        anniversary != null -> {
            caption = if (anniversary.date == today) "今天的人生切片" else "消费时光机  ·  ${anniversary.date}"
            headline = anniversary.title
            icon = Icons.Outlined.History
            open = { detail = anniversary.date }
        }
        hour in 5..9 && plan != null -> {
            caption = "今天的预算"
            headline = if (plan.reserved > 0) "已预留固定支出，查看安排" else "看看今天的可用额度"
            icon = Icons.Outlined.AccountBalanceWallet
            open = { detail = today }
        }
        dish != null && meal !in data.menu.recorded && hour in 5..20 -> {
            caption = "${meal}吃什么  ·  ${dish.gap} 天前记过"
            headline = dish.name
            icon = Icons.Outlined.Restaurant
            open = onOpen
        }
        hour >= 18 && data.todayRows.isNotEmpty() -> {
            caption = "今日回顾  ·  ${data.todayRows.size} 笔"
            headline = "看看今天的钱花在哪"
            icon = Icons.Outlined.ReceiptLong
            open = { detail = today }
        }
        data.memories.any { it.date < today } -> {
            val choices = data.memories.filter { it.date < today }
            val past = choices[Math.floorMod(today.toEpochDay(), choices.size.toLong()).toInt()]
            caption = "消费时光机  ·  ${past.date}"
            headline = past.title
            icon = Icons.Outlined.History
            open = { detail = past.date }
        }
        else -> return
    }
    Surface(onClick = open, color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp), shape = RoundedCornerShape(18.dp)) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(21.dp)) }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(caption, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(headline, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton({ enabled = false }) {
                Icon(Icons.Outlined.Close, "关闭明细页今日卡片", Modifier.size(17.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TodayGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
        Column(content = content)
    }
}

@Composable
internal fun TodaySheet(txs: List<Tx>, onClose: () -> Unit, memories: Boolean = false) {
    var tab by remember { mutableIntStateOf(if (memories) 1 else 0) }
    var enabled by rememberBrief()
    val personal = personalState()
    val data = key(personal) { todayData(txs, personal.book) }
    IosFormSheetOverlay("今日", onClose, leadingText = "关闭") {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IosSegmented(listOf("今天吃什么", "消费时光机"), tab, Modifier.padding(top = 12.dp)) { tab = it }
            Box(Modifier.weight(1f)) {
                if (data != null) {
                    if (tab == 0) MenuPage(data, onClose) else MemoryPage(data)
                }
            }
            TodayGroup {
                IosRow("在明细显示今日卡片", trailing = { IosToggle(enabled, { enabled = it }) })
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun MenuPage(data: TodayData, close: () -> Unit) {
    val menu = data.menu
    val current = mealNow(data.now.hour)
    val available = remember(menu) { MealHabits.labels.filter { label ->
        menu.dishes.any { it.meal == label && it.gap > 0 }
    } }
    var meal by remember(current, available) {
        mutableStateOf(current.takeIf { it in available } ?: available.firstOrNull() ?: current)
    }
    var mode by remember { mutableStateOf(MenuMode.REGULAR) }
    val options = remember(menu, mode, meal) { menu.choices(meal, mode) }
    var index by remember(options, mode) { mutableIntStateOf(0) }
    var record by remember { mutableStateOf<String?>(null) }
    val selected = options.getOrNull(index)
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 20.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MealHabits.labels.forEach { label ->
                    Choice(label, label == meal, Modifier.weight(1f)) { meal = label }
                }
            }
        }
        if (selected == null) item {
            EmptyState(title = "还没有合适的${meal}推荐",
                hint = if (available.isEmpty()) "记下具体菜名，下次就能从吃过的菜里挑选" else "可以看看其他餐次")
        } else {
            item {
                Surface(color = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${meal}  /  ${mode.title}", Modifier.weight(1f), fontSize = 14.sp)
                            Icon(Icons.Outlined.Restaurant, null, Modifier.size(22.dp))
                        }
                        Crossfade(selected, label = "menu") { d ->
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(d.name, fontSize = 29.sp, fontWeight = FontWeight.SemiBold, lineHeight = 36.sp)
                                Text("记过 ${d.days} 天  ·  上次是 ${d.gap} 天前" + if (d.liked) "  ·  评过值得" else "",
                                    fontSize = 14.sp)
                                Text("实付中位数  ¥${fmtAmount(d.median)}", fontSize = 14.sp)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (options.size > 1) OutlinedButton({ index = (index + 1) % options.size },
                                modifier = Modifier.weight(1f), border = BorderStroke(1.dp, LocalContentColor.current.copy(alpha = .35f))) {
                                Text("换一道", color = MaterialTheme.colorScheme.surface)
                            }
                            Button({ record = selected.presetName },
                                Modifier.weight(1f), colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface)) {
                                Text("就吃这个")
                            }
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    MenuMode.entries.forEach { choice ->
                        val short = when (choice) {
                            MenuMode.REGULAR -> "随便吃"
                            MenuMode.LIGHT -> "省一点"
                            MenuMode.FAVORITE -> "犒劳"
                            MenuMode.RETURN -> "怀旧"
                            MenuMode.PICK -> "帮我选"
                        }
                        Choice(short, choice == mode, Modifier.weight(1f)) { mode = choice }
                    }
                }
            }
            menu.left?.let { left -> item {
                Text(if (left >= 0) "本月餐饮预算余 ¥${fmtAmount(left)}" else "本月餐饮已超预算 ¥${fmtAmount(-left)}",
                    fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
            item {
                Text("近一年 · ${selected.entries.size} 笔记录", fontWeight = FontWeight.SemiBold)
            }
            items(selected.entries, key = { it.id }) { row ->
                TodayGroup {
                    IosRow(row.merchant, subtitle = toLocalDateTime(row.ts).toLocalDate().toString() +
                        if (MealHabits.explicit(row.merchant + " " + row.note) == null) "  ·  推测餐次" else "",
                        value = "¥" + fmtAmount(row.amount))
                }
            }
        }
    }
    record?.let { name ->
        FormWindow({ record = null }) {
            RecordSheet(null, { record = null }, presetMerchant = name, presetCategory = "dining",
                onRecorded = { record = null; close() })
        }
    }
}

@Composable
private fun MemoryPage(data: TodayData) {
    var picking by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<LocalDate?>(null) }
    val today = data.now.toLocalDate()
    val context = LocalContext.current
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 20.dp)) {
        item {
            TodayGroup {
                IosRow("回到某一天", leading = { Icon(Icons.Outlined.CalendarMonth, null) }, chevron = true) { picking = true }
            }
        }
        if (data.memories.isEmpty()) item {
            EmptyState(title = "时光机还没有回忆", hint = "有了第一笔收支，就能从这里回看那一天")
        }
        items(data.memories) { day ->
            TodayGroup {
                IosRow(day.title, subtitle = "${day.date}  ·  ${day.caption}", chevron = true,
                    leading = { Icon(Icons.Outlined.History, null, Modifier.size(20.dp)) }) { detail = day.date }
            }
        }
    }
    if (picking) IosDatePickerOverlay("选择日期", today, {
        picking = false
        if (it <= today) detail = it
        else android.widget.Toast.makeText(context, "请选择今天或更早的日期", android.widget.Toast.LENGTH_SHORT).show()
    }, { picking = false })
    detail?.let { MemoryDetails(data, it, null, { detail = null }) }
}

@Composable
private fun MemoryDetails(data: TodayData, day: LocalDate, plan: DailyPlan?, close: () -> Unit,
                          more: (() -> Unit)? = null) {
    val rows = remember(day, data) { pastDay(data.entries, day, data.now) }
    val summary = Ledger.summary(rows)
    val clock = remember { DateTimeFormatter.ofPattern("HH:mm") }
    IosFormSheetOverlay("${day.year} 年 ${day.monthValue} 月 ${day.dayOfMonth} 日", close, leadingText = "返回") {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
            if (plan != null) item {
                SummaryBlock("含今天日均可用", "¥" + fmtAmount(plan.perDay),
                    "已预留固定支出 ¥" + fmtAmount(plan.reserved))
            }
            if (rows.isEmpty()) item { Text("这一天没有记录", Modifier.padding(vertical = 16.dp)) }
            else item {
                BalancePanel("当日支出", summary.expense, "收入", summary.income, "结余", summary.balance)
            }
            items(rows, key = { it.id }) { tx ->
                TodayGroup {
                    Text(toLocalDateTime(tx.ts).format(clock), Modifier.padding(start = 14.dp, top = 10.dp),
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TxRow(tx, enabled = false)
                }
            }
            if (more != null) item { Choice("更多回忆", false, Modifier.fillMaxWidth(), more) }
        }
    }
}
