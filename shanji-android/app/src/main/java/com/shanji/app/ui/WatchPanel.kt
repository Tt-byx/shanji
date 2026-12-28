package com.shanji.app.ui

import com.shanji.app.data.Ledgers

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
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

import kotlinx.serialization.json.Json
import kotlinx.coroutines.launch

internal class PersonalState(private val app: android.content.Context, private val owner: String) {
    var book by mutableStateOf(PersonalBook())
        private set
    var pending by mutableIntStateOf(0)
        private set
    val loggedIn get() = owner.isNotEmpty()

    suspend fun collect() = kotlinx.coroutines.coroutineScope {
        launch { PersonalStore.observe(app, owner).collect { book = it } }
        if (loggedIn) launch {
            com.shanji.app.data.db.AppDatabase.getInstance(app).personalDao().pending(owner).collect { pending = it }
        }
    }

    fun update(change: (PersonalBook) -> PersonalBook) = PersonalStore.edit(app, owner, change)
}

@Composable
internal fun personalState(): PersonalState {
    LocalPersonal.current?.let { return it }
    val app = LocalContext.current.applicationContext
    val owner = remember(SyncManager.revision.value, app) { PersonalStore.scope(app) }
    val state = remember(app, owner) { PersonalState(app, owner) }
    LaunchedEffect(state) { state.collect() }
    return state
}

@Composable
internal fun MealChoice(value: String, auto: Boolean, editing: Boolean, select: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Schedule, null, Modifier.size(17.dp))
        Text(if (auto && editing) "  推测为$value · 仅供查询" else if (auto) "  按习惯补全 · $value" else "  餐次 · " + value.removePrefix("#"),
            Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Box {
            Text("更改  ˅", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            DropdownMenu(open, { open = false }, containerColor = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(16.dp)) {
                (MealHabits.labels + MealHabits.SKIP).forEach { label ->
                    DropdownMenuItem(text = { Text(label.removePrefix("#")) }, onClick = { select(label); open = false })
                }
            }
        }
    }
}

@Composable
internal fun PinAnswer(question: String, answer: String) {
    val seed = remember(question, answer) {
        val params = runCatching {
            Json { ignoreUnknownKeys = true }.decodeFromString<com.shanji.app.data.net.AiCard>(
                answer.substringAfter("#CARD#", "")).buttons.first { it.fn == "queryTx" }.params
        }.getOrNull()
        val suggested = Watch.suggest(question)
        val term = params?.get("keyword")?.toString()?.trim('"').orEmpty()
        val cat = params?.get("category")?.toString()?.trim('"')?.let { normalizeCatKey(it) }
        if (term.isNotBlank() || cat != null) Watch(term.ifBlank { suggested.keyword }, cat.orEmpty())
        else suggested
    }
    if (!answer.contains("¥") && !answer.contains("元") && !answer.contains("queryTx")) return
    var edit by remember { mutableStateOf(false) }
    TextButton(onClick = { edit = true }) {
        Icon(Icons.Outlined.BookmarkBorder, null, Modifier.size(17.dp))
        Text("  添加到月统计", fontSize = 13.sp)
    }
    if (edit) WatchEditor(personalState(), seed, null) { edit = false }
}

@Composable
private fun WatchEditor(state: PersonalState, seed: Watch, old: Watch?, close: () -> Unit) {
    var term by remember { mutableStateOf(seed.keyword.take(30)) }
    var cat by remember { mutableStateOf(seed.category) }
    val watch = Watch(term.trim(), cat)
    val txs = AppStore.store.txs
    val habits = remember(AppStore.version.value) { MealHabits(txs) }
    val hits = watch.hits(txs, habits, YearMonth.now())
    val duplicate = watch != old && watch in state.book.watches
    IosFormSheetOverlay("动态卡片", close, trailingText = "保存",
        trailingEnabled = watch.title.isNotBlank() && !duplicate, onTrailing = {
            state.update { b -> b.copy(watches = if (old == null) b.watches + watch else b.watches.map { if (it == old) watch else it }) }
            close()
        }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SummaryBlock(watch.title.ifBlank { "本月全部支出" }, "¥" + fmtAmount(hits.sumOf { it.amount }),
                "本月 · ${hits.size} 笔   /   随账单更新")
            OutlinedTextField(term, { term = it.take(30) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("商户、备注或餐次") }, placeholder = { Text("例如 午饭、外卖、咖啡") }, shape = RoundedCornerShape(16.dp))
            Text("选择分类", fontWeight = FontWeight.SemiBold)
            (listOf("" to "全部") + Categories.all.map { it.key to it.label }).chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (key, label) -> Choice(label, key == cat, Modifier.weight(1f)) { cat = key } }
                }
            }
            Text(if (duplicate) "统计页已有这张卡片" else "只统计支出。关键词与分类同时生效，每月自动切换到新月份。",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            hits.sortedByDescending { it.ts }.take(4).forEach { IosRow(it.merchant, value = "¥" + fmtAmount(it.amount)) }
            if (old != null) TextButton({ state.update { it.copy(watches = it.watches - old) }; close() }) {
                Text("移除卡片", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
internal fun WatchPanel(txs: List<Tx>, ym: YearMonth, trace: (Map<String, String>) -> Unit) {
    val state = personalState()
    var edit by remember { mutableStateOf<Watch?>(null) }
    val habits = remember(AppStore.version.value) { MealHabits(txs) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("动态卡片", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        TextButton({ edit = Watch() }) { Text("＋ 添加") }
    }
    if (!Ledgers.offline && state.pending > 0) Text("含待同步的消费手记或卡片", fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
    if (state.book.watches.isNotEmpty()) {
        val single = state.book.watches.size == 1
        val scroll = rememberScrollState()
        Row(Modifier.fillMaxWidth().then(if (single) Modifier else Modifier.horizontalScroll(scroll)).padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            state.book.watches.forEach { w ->
                val hits = w.hits(txs, habits, ym)
                val total = hits.sumOf { it.amount }
                val delta = round2(total - w.hits(txs, habits, ym.minusMonths(1)).sumOf { it.amount })
                Surface(onClick = { trace(mapOf("month" to ym.toString(), "category" to w.category,
                    "keyword" to w.keyword, "type" to "expense")) }, modifier = if (single) Modifier.fillMaxWidth() else Modifier.width(214.dp),
                    shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.padding(start = 16.dp, bottom = 16.dp, end = 5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(w.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            IconButton({ edit = w }) { Icon(Icons.Outlined.MoreHoriz, "编辑卡片") }
                        }
                        Text("¥" + fmtAmount(total), fontSize = 23.sp, fontWeight = FontWeight.Bold)
                        Text("${hits.size} 笔 · 比上月" + if (delta == 0.0) "持平" else
                            (if (delta > 0) "多 ¥" else "少 ¥") + fmtAmount(kotlin.math.abs(delta)),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                }
            }
        }
    }
    edit?.let { WatchEditor(state, it, it.takeIf { w -> w.title.isNotBlank() }) { edit = null } }
}
