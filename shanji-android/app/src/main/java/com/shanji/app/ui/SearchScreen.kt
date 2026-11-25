package com.shanji.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.Account
import com.shanji.app.data.AiCallException
import com.shanji.app.data.AiClient
import com.shanji.app.data.AppStore
import com.shanji.app.data.Cat
import com.shanji.app.data.Categories
import com.shanji.app.data.Ledger
import com.shanji.app.data.Tx
import com.shanji.app.data.fmtAmount
import com.shanji.app.data.net.AiSearchPlan
import com.shanji.app.data.normalizeCatKey
import com.shanji.app.data.round2
import com.shanji.app.ui.theme.Primary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs

/** 金额比较的容差：50 与 50.00 在业务上是同一个数，浮点尾差不该把边界账单筛掉 */
private const val AMOUNT_EPS = 1e-6

/** 示例问法：只在「没输入、没任何筛选项」时出现，演示「一句话 → 条件」这条路怎么走 */
private val AI_SAMPLES = listOf("上周公司楼下那顿", "八月打车超过50的", "这个月的工资")

/**
 * 搜索页（N4 语义化搜索 + A18 多维筛选）。
 *
 * 口径（为什么这么设计）：
 * - **零幻觉**：语义搜索只让 AI 出「查询计划」（关键词/分类/金额区间/日期区间/类型），
 *   账本一笔都不上传、AI 也拿不到任何一笔账；页面上的笔数与金额永远由下面本地过滤出的
 *   [results] 现算。AI 返回体里即使带有任何数字，我们也不展示——只展示本地过滤结果。
 * - **统一收口**：类型/分类/账户/日期/金额/关键词 6 个维度全部在 [filterTxs] 一处过滤，
 *   分开过滤会让「N 个条件」「汇总行」「列表」三处口径互相不一致（搜索页最易出的错）。
 * - 关键词、类型、分类这些老能力全部保留，只是搬进了可折叠的筛选面板。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(onBack: () -> Unit, onEdit: (String) -> Unit = {}) {
    val f = remember { SearchFilters() }
    val txs = AppStore.store.txs
    val accounts = AppStore.accounts.list
    // 数据版本 + 稳定指纹做缓存 key：改一笔金额后笔数不变，用 txs.size 会让结果停在旧数据（A11）
    val dataVersion = AppStore.version.value
    val fingerprint = remember(dataVersion) { Ledger.dataFingerprint(txs) }

    // 折叠面板：默认收起，只留一行条件摘要（20+ 个 chip 全铺开会把结果挤到屏幕外）
    var panelOpen by remember { mutableStateOf(false) }
    // AI 语义搜索三兄弟：原句（非空 = 当前条件是这句话翻译来的）、加载中、失败文案。
    // 失败只写文案、绝不锁页面——AI 挂了照样能按关键词本地搜，这是「不能卡住」的底线。
    var aiQuery by remember { mutableStateOf("") }
    var aiLoading by remember { mutableStateOf(false) }
    var aiError by remember { mutableStateOf("") }
    // 日期弹窗步骤：0 关 / 1 选起始 / 2 选结束（选完起始自动接着问结束，两次点击给一个区间）
    var dateStep by remember { mutableStateOf(0) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val focus = remember { FocusRequester() }
    // 进入页面自动聚焦输入框，省一次点击
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    val accountLabel = if (f.accountId.isEmpty()) "" else AppStore.accounts.nameOf(f.accountId)
    // 筛选入口的文案：「筛选 · 3」一眼看出有几个条件在生效，展开箭头跟随面板状态
    val filterPillLabel = if (f.activeCount > 0) "筛选 · ${f.activeCount}" else "筛选"
    val filterPillSuffix = if (panelOpen) " ▴" else " ▾"

    // 过滤结果的 remember key 只放「8 个维度值 + 数据指纹」：
    // 折叠动画、AI 加载中、错误提示这些无关状态引起的重组不会白算一遍全量账本。
    val results = remember(
        f.query, f.type, f.category, f.accountId,
        f.fromDate, f.toDate, f.minAmount, f.maxAmount, fingerprint
    ) { filterTxs(txs, f) }

    // 合计拆成支出/收入两口径：原来收入+支出混加出来的「合计」没有意义；转账单独计数
    val sums = remember(results) {
        val exp = results.filter { it.type == "expense" }.sumOf { abs(it.amount) }
        val inc = results.filter { it.type == "income" }.sumOf { abs(it.amount) }
        val tr = results.count { it.type == "transfer" }
        Triple(round2(exp), round2(inc), tr)
    }

    // 这三个文案在组合期算好：摘要行要一直跟着当前条件变，别在 LazyColumn 的 item 里现算
    val hasAny = f.hasAny
    val summaryLine = if (hasAny) summarize(f, accountLabel) else ""
    val emptyHint = emptyReason(f, accountLabel)

    // 把 AI 查询计划落到本地筛选状态。
    // 计划里只有「条件」，没有任何一笔账、也没有任何统计数字；页面上显示的笔数与合计
    // 全部由上面的 results 得出 —— 这就是零幻觉的落点：AI 编不出不存在的账，
    // 因为它根本拿不到账本，它说的任何数字我们也不展示。
    fun applyPlan(plan: AiSearchPlan, rawQuery: String) {
        // 类型：只认三个真实存在的收支类型。adjust（对账差额）是系统生成的，不是用户会搜的东西
        val t = plan.type.lowercase()
        f.type = if (t == "expense" || t == "income" || t == "transfer") t else "all"
        // 分类：AI 可能给 key（dining）也可能给中文（餐饮）→ normalizeCatKey 统一；
        // 若分类与类型不在同一侧（type=income 却给了 dining），丢分类保类型，
        // 宁可少一个条件，也不要两个条件互相打架导致结果必然为空
        val catKey = normalizeCatKey(plan.category)
        f.category = if (catKey != null &&
            (f.type == "all" || Categories.isIncomeKey(catKey) == (f.type == "income"))
        ) catKey else ""
        // 日期：服务端已规范成 yyyy-MM-dd / 空串，这里再 parse 一次兜非法值（非法即不限）
        f.fromDate = parseDay(plan.fromDate)?.toString().orEmpty()
        f.toDate = parseDay(plan.toDate)?.toString().orEmpty()
        // 金额：0 是服务端约定的「不限」，不能当「≥0」塞进输入框，否则摘要行会写成「金额≥¥0」
        f.minAmount = if (plan.minAmount > 0) numText(plan.minAmount) else ""
        f.maxAmount = if (plan.maxAmount > 0) numText(plan.maxAmount) else ""
        // 关键词：用 AI 抽出的词替换输入框里的整句。整句留着会被本地关键词再 AND 一次，
        // 几乎必然 0 结果；原句改由摘要行展示，用户不会丢上下文
        f.query = plan.keyword.trim()
        // 账户维度计划里没有 → 清空。覆盖而不是合并：这句人话是整体翻译，
        // 混上旧条件容易拼出必然空结果的组合
        f.accountId = ""
        aiQuery = rawQuery
    }

    // 「AI 理解」：一句人话 → 查询计划 → 本地过滤。
    // 注意它是个按钮而不是第二个输入框：两个搜索框用户永远不知道该往哪个里打字。
    val onAiUnderstand: () -> Unit = {
        val text = f.query.trim()
        if (text.isNotEmpty() && !aiLoading) {
            aiLoading = true
            aiError = ""
            scope.launch {
                try {
                    val today = LocalDate.now()
                    // 只发「问题 + 当前年月」：账本数据不出端，服务端只回条件，本地再过滤
                    val plan = AiClient.searchPlan(context, text, today.year, today.monthValue)
                    applyPlan(plan, text)
                    // 条件已就位，收起键盘：结果立刻占满可视区，不用手动收键盘
                    runCatching { focusManager.clearFocus() }
                } catch (ce: CancellationException) {
                    throw ce // 页面退出导致协程取消：向上抛，别当成 AI 失败写进 UI
                } catch (e: AiCallException) {
                    // AI 忙/失败只影响这条快捷路径：页面不锁、输入框照常能搜
                    aiError = if (e.isBusy) {
                        "AI 正忙，先用关键词搜"
                    } else {
                        e.message.orEmpty().ifBlank { "AI 理解失败，请稍后再试" }
                    }
                } catch (e: Exception) {
                    aiError = e.message.orEmpty().ifBlank { "AI 理解失败，请稍后再试" }
                } finally {
                    // 任何分支都解除 loading：不能出现永远转圈的「理解中…」
                    aiLoading = false
                }
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .imePadding() // 键盘弹出时整页上推，不遮住输入框与结果
            .padding(horizontal = 20.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = MaterialTheme.colorScheme.onSurface)
            }
            Text("搜索账单", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }

        // 关键词框：商户/备注/分类模糊匹配，纯数字按金额精确匹配（搜 8 只命中 ¥8.00）
        OutlinedTextField(
            value = f.query,
            onValueChange = { f.query = it },
            placeholder = { Text("搜商户、备注、分类或金额") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Primary,
                focusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedContainerColor = MaterialTheme.colorScheme.surface
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            // 键盘上的「搜索」只负责收键盘（本地过滤是实时的，不需要再点一次）
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus)
        )
        Spacer(Modifier.height(4.dp))

        // 操作行：AI 理解（把一句人话翻成下面的条件）+ 筛选入口（默认收起，标题里带生效条件数）
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PillButton(
                label = if (aiLoading) "理解中…" else "AI 理解",
                enabled = f.query.isNotBlank() && !aiLoading,
                loading = aiLoading,
                onClick = onAiUnderstand
            )
            Spacer(Modifier.width(8.dp))
            PillButton(
                label = filterPillLabel + filterPillSuffix,
                selected = panelOpen,
                onClick = {
                    panelOpen = !panelOpen
                    focusManager.clearFocus() // 展开面板时收键盘，否则面板一半在键盘后面
                }
            )
            if (hasAny) {
                Spacer(Modifier.width(4.dp))
                Box(
                    Modifier.heightIn(min = 48.dp) // 热区 48dp：小字按钮也得点得准
                        .clickable {
                            // 一键清空全部维度（关键词也清）：只清一半会让用户以为「清除失效」
                            f.clearAll()
                            aiQuery = ""
                            aiError = ""
                        }
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center
                ) { Text("清除全部", fontSize = 12.sp, color = Primary) }
            }
        }

        // AI 失败提示：只占一行、可点掉、不挡输入框（失败后照样能关键词搜）
        if (aiError.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    aiError, fontSize = 12.sp, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    Modifier.heightIn(min = 48.dp).clickable { aiError = "" }.padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center
                ) { Text("知道了", fontSize = 12.sp, color = Primary) }
            }
        }

        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            // ① 条件摘要行：折叠状态下唯一的「已生效筛选项」出口。
            //    AI 计划也在这里复述（AI 理解「原句」），复述的是**条件**，不是 AI 给的数字
            if (hasAny) {
                item(key = "summary") {
                    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp)) {
                        if (aiQuery.isNotEmpty()) {
                            Text("AI 理解「$aiQuery」", fontSize = 12.sp, color = Primary)
                        }
                        Text(
                            summaryLine,
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                        if (aiQuery.isNotEmpty()) {
                            Text(
                                "条件已填进「筛选」，可直接改（改完就是纯本地筛选，不再问 AI）",
                                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                }
            }

            // ② 筛选面板：AnimatedVisibility 做展开/收起（本项目第一处动效，只在切换时跑）
            item(key = "panel") {
                AnimatedVisibility(
                    visible = panelOpen,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    FilterPanel(f = f, accounts = accounts, onPickDate = { dateStep = 1 })
                }
            }

            // ③ 示例问法：只在「输入框空 + 没有任何条件」时出现，有内容了就别再挡路
            if (!hasAny) {
                item(key = "examples") {
                    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                        Text(
                            "试试这样说", fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 2.dp)
                        )
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AI_SAMPLES.forEach { s ->
                                // 只填进输入框，不自动发请求：一次 AI 调用应该由用户明确触发
                                FilterChip2("「$s」", false) { f.query = s }
                            }
                        }
                    }
                }
            }

            // ④ 汇总行：口径不变（支出/收入分列、转账只计笔数），金额区间命中的是 tx.amount 绝对值
            item(key = "count") {
                Text(
                    if (hasAny) {
                        buildString {
                            append("找到 ${results.size} 笔")
                            if (sums.first > 0) append(" · 支出 ¥${fmtAmount(sums.first)}")
                            if (sums.second > 0) append(" · 收入 ¥${fmtAmount(sums.second)}")
                            if (sums.third > 0) append(" · 转账 ${sums.third} 笔")
                        }
                    } else {
                        "最近账单（共 ${results.size} 笔，输入关键词或点筛选可精确查找）"
                    },
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }

            // ⑤ 结果 / 空态
            if (results.isEmpty()) {
                item(key = "empty") {
                    Column(Modifier.fillMaxWidth().padding(top = 28.dp)) {
                        // 空态说「哪几个条件卡住了」，不是一句没有信息量的「没有匹配」
                        Text(emptyHint, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (hasAny) {
                            Text(
                                "试着放宽某个条件，或点上方「清除全部」",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            } else {
                // 稳定 key（UI 优化 #15）：编辑/删除后列表项按 id 复用，不会张冠李戴地错位
                items(count = results.size, key = { results[it].id }) { i ->
                    val tx = results[i]
                    TxRow(tx, onClick = { onEdit(tx.id) })
                }
                item(key = "tail") { Spacer(Modifier.height(24.dp)) }
            }
        }
    }

    // 日期选择：起始/结束分两次弹 M3 DatePickerDialog（项目记账页用的同一套 DatePicker）。
    // 为什么分两步而不是自绘区间选择器：M3 的 DatePicker 没有现成的区间模式，
    // 自绘要重新处理大小月/闰年/时区，出错面比多一次点击大得多。
    when (dateStep) {
        1 -> DatePickerModal(
            title = "选择起始日期",
            initial = parseDay(f.fromDate) ?: LocalDate.now(),
            onDismiss = { dateStep = 0 },
            onConfirm = { picked ->
                f.fromDate = picked.toString()
                // 旧终点早于新起点 → 作废，避免留下反向区间
                if (parseDay(f.toDate)?.isBefore(picked) == true) f.toDate = ""
                dateStep = 2 // 紧接着问终点
            }
        )

        2 -> DatePickerModal(
            title = "选择结束日期（取消 = 只按起始日筛）",
            initial = parseDay(f.toDate) ?: parseDay(f.fromDate) ?: LocalDate.now(),
            onDismiss = { dateStep = 0 },
            onConfirm = { picked ->
                val start = parseDay(f.fromDate)
                if (start != null && picked.isBefore(start)) {
                    // 终点早于起点：对调而不是报错，区间保持合法，用户不用重来
                    f.toDate = f.fromDate
                    f.fromDate = picked.toString()
                } else {
                    f.toDate = picked.toString()
                }
                dateStep = 0
            }
        )
    }
}

/** M3 日期弹窗：确定时按 UTC 还原日期（DatePicker 内部就是 UTC 毫秒，不还原会跨时区差一天） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DatePickerModal(
    title: String,
    initial: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate) -> Unit
) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                val picked = state.selectedDateMillis
                    ?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    ?: initial
                onConfirm(picked)
            }) { Text("确定", color = Primary, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    ) {
        DatePicker(
            state = state,
            // 复用 DatePicker 的标题槽位写中文说明：默认标题是英文「Select date」，
            // 换成自己的后不额外占高度，小屏也不会有弹窗被截断的风险
            title = {
                Text(
                    title,
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 24.dp, top = 16.dp, end = 24.dp)
                )
            }
        )
    }
}

/**
 * 胶囊按钮（「AI 理解」「筛选」共用）：视觉是 34dp 圆角胶囊，热区撑到 48dp。
 * 做成按钮而不是第二个输入框——两个搜索框会让用户不知道该往哪个里打字。
 */
@Composable
private fun PillButton(
    label: String,
    enabled: Boolean = true,
    selected: Boolean = false,
    loading: Boolean = false,
    onClick: () -> Unit
) {
    val bg = when {
        selected -> Primary
        enabled -> MaterialTheme.colorScheme.surface
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val fg = when {
        selected -> Color.White
        enabled -> Primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Row(
            Modifier.background(bg, RoundedCornerShape(999.dp))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (loading) {
                // 加载中用小转圈替代文字前缀：按钮宽度基本不变，不会把「筛选」挤走
                CircularProgressIndicator(
                    Modifier.size(12.dp),
                    color = if (selected) Color.White else Primary,
                    strokeWidth = 1.5.dp
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(label, fontSize = 13.sp, color = fg, fontWeight = FontWeight.Medium)
        }
    }
}

/** 胶囊 chip：视觉 34dp、热区 48dp（M3 官方 chip 也是「看着小、点得着」） */
@Composable
private fun FilterChip2(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 48.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(
            label,
            fontSize = 13.sp,
            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .background(
                    if (selected) Primary else MaterialTheme.colorScheme.surface,
                    RoundedCornerShape(999.dp)
                )
                .padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

/** 筛选面板里的一行：左侧 36dp 维度标签 + 右侧内容，5 个维度左边缘对齐 */
@Composable
private fun FilterSection(label: String, content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(36.dp)
        )
        Box(Modifier.weight(1f)) { content() }
    }
}

/** 金额输入框：只收数字与小数点（非法字符先挡掉，过滤端 toDoubleOrNull 再兜一层） */
@Composable
private fun AmountField(
    value: String,
    hint: String,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = { s -> onChange(s.filter { it.isDigit() || it == '.' }) },
        placeholder = { Text(hint, fontSize = 13.sp) },
        singleLine = true,
        // 用 bodyLarge 收窄字号：两个金额框并排要放得下，同时 placeholder 与输入值字号一致
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Primary,
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface
        ),
        modifier = modifier.heightIn(min = 48.dp)
    )
}

/**
 * 完整筛选面板（A18：在原有 类型/分类 之外加 账户/日期/金额）。
 * 只在用户点「筛选」时展开——筛选器是配角，结果才是主角。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterPanel(f: SearchFilters, accounts: List<Account>, onPickDate: () -> Unit) {
    // 「今天」只取一次：跨零点边界重算一次无伤大雅，但不必每次重组都问系统时间
    val today = remember { LocalDate.now() }
    val quick = remember(today) { quickRanges(today) }
    val hasDate = f.fromDate.isNotEmpty() || f.toDate.isNotEmpty()
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        // 类型
        FilterSection("类型") {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip2("全部", f.type == "all") { setType(f, "all") }
                FilterChip2("支出", f.type == "expense") { setType(f, "expense") }
                FilterChip2("收入", f.type == "income") { setType(f, "income") }
                FilterChip2("转账", f.type == "transfer") { setType(f, "transfer") }
            }
        }
        // 分类：跟着类型走（收入是 in_ 前缀那套）。否则选了收入类型还摆着「餐饮」，
        // 点一下就必然 0 结果
        FilterSection("分类") {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip2("全部分类", f.category.isEmpty()) { f.category = "" }
                categoryOptions(f).forEach { c ->
                    FilterChip2(c.label, f.category == c.key) {
                        f.category = if (f.category == c.key) "" else c.key
                    }
                }
            }
        }
        // 账户：同时匹配 toAccountId，否则搜「转到银行卡」那笔只命中付款侧、看着像漏了
        if (accounts.isNotEmpty()) {
            FilterSection("账户") {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip2("全部账户", f.accountId.isEmpty()) { f.accountId = "" }
                    accounts.forEach { a ->
                        FilterChip2(a.name, f.accountId == a.id) {
                            f.accountId = if (f.accountId == a.id) "" else a.id
                        }
                    }
                }
            }
        }
        // 日期：一个入口选起止（弹两次 M3 日历）+ 4 个常用快捷区间
        FilterSection("日期") {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip2(if (hasDate) dateRangeText(f) else "选择日期", hasDate, onPickDate)
                if (hasDate) FilterChip2("清除", false) { f.fromDate = ""; f.toDate = "" }
                quick.forEach { (label, from, to) ->
                    FilterChip2(label, f.fromDate == from && f.toDate == to) {
                        // 再点一次同一个快捷区间 = 取消，省得再去找「清除」
                        if (f.fromDate == from && f.toDate == to) {
                            f.fromDate = ""
                            f.toDate = ""
                        } else {
                            f.fromDate = from
                            f.toDate = to
                        }
                    }
                }
            }
        }
        // 金额：留空 = 不限；命中口径是 tx.amount 的绝对值
        FilterSection("金额") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AmountField(f.minAmount, "最小", Modifier.weight(1f)) { f.minAmount = it }
                Text(
                    "~", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
                AmountField(f.maxAmount, "最大", Modifier.weight(1f)) { f.maxAmount = it }
                if (f.minAmount.isNotBlank() || f.maxAmount.isNotBlank()) {
                    Box(
                        Modifier.heightIn(min = 48.dp)
                            .clickable { f.minAmount = ""; f.maxAmount = "" }
                            .padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) { Text("清除", fontSize = 12.sp, color = Primary) }
                }
            }
        }
    }
}

/**
 * 搜索页的全部筛选维度（A18 从 3 维扩到 7 维：关键词/类型/分类/账户/日期/金额）。
 *
 * 集中成一个状态持有者而不是 8 个散落的 var：过滤函数的入参、过滤缓存的 remember key、
 * 「N 个条件」计数、清空动作都只跟这一份结构对齐，以后加维度不容易漏改某一处。
 * minAmount/maxAmount 存文本（用户可能只输入一半，比如刚打了个「5」），
 * 解析留到过滤时用 toDoubleOrNull 兜住非法输入。
 */
private class SearchFilters {
    var query by mutableStateOf("")
    var type by mutableStateOf("all")      // all | expense | income | transfer
    var category by mutableStateOf("")     // "" = 全部分类
    var accountId by mutableStateOf("")    // "" = 全部账户
    var fromDate by mutableStateOf("")     // yyyy-MM-dd，空 = 不限
    var toDate by mutableStateOf("")
    var minAmount by mutableStateOf("")    // 空 = 不限
    var maxAmount by mutableStateOf("")

    /** 生效的条件数：摘要行的「N 个条件」与「清除全部」的显隐都用它 */
    val activeCount: Int
        get() = (if (query.isNotBlank()) 1 else 0) +
            (if (type != "all") 1 else 0) +
            (if (category.isNotEmpty()) 1 else 0) +
            (if (accountId.isNotEmpty()) 1 else 0) +
            (if (fromDate.isNotEmpty() || toDate.isNotEmpty()) 1 else 0) +
            (if (minAmount.isNotBlank() || maxAmount.isNotBlank()) 1 else 0)

    val hasAny: Boolean get() = activeCount > 0

    fun clearAll() {
        query = ""
        type = "all"
        category = ""
        accountId = ""
        fromDate = ""
        toDate = ""
        minAmount = ""
        maxAmount = ""
    }
}

/**
 * 统一过滤：6 个维度全部在这里收口（分开过滤会让「N 个条件」「汇总行」「列表」口径不一致）。
 *
 * - 类型/分类：精确匹配；收入分类带 in_ 前缀，与支出分类不会串台
 * - 账户：匹配 accountId；转账再匹配 toAccountId（只看付款侧会漏掉「转到某账户」那笔）
 * - 日期：按本机时区取当天边界，起止双含（起始 00:00 ~ 结束 23:59:59.999）
 * - 金额：取绝对值比较，最小/最大填反按区间处理
 * - 关键词：商户/备注/分类名模糊匹配 + 纯数字按金额精确匹配（搜 8 只命中 ¥8.00）
 */
private fun filterTxs(txs: List<Tx>, f: SearchFilters): List<Tx> {
    val q = f.query.trim()
    val qAmount = q.toDoubleOrNull()
    val minRaw = f.minAmount.trim().toDoubleOrNull()
    val maxRaw = f.maxAmount.trim().toDoubleOrNull()
    // 两个框填反（或 AI 给的区间反了）按有序区间处理：min > max 恒空只会让人以为搜索坏了
    val minA = if (minRaw != null && maxRaw != null) minOf(minRaw, maxRaw) else minRaw
    val maxA = if (minRaw != null && maxRaw != null) maxOf(minRaw, maxRaw) else maxRaw
    val fromDay = parseDay(f.fromDate)
    val toDay = parseDay(f.toDate)
    val rangeStart = if (fromDay != null && toDay != null) minOf(fromDay, toDay) else fromDay
    val rangeEnd = if (fromDay != null && toDay != null) maxOf(fromDay, toDay) else toDay
    val startMs = rangeStart?.let { dayStartMs(it) }
    val endMs = rangeEnd?.let { dayEndMs(it) }
    return txs.filter { tx ->
        val amount = abs(tx.amount)
        (f.type == "all" || tx.type == f.type) &&
            (f.category.isEmpty() || tx.category == f.category) &&
            (f.accountId.isEmpty() || tx.accountId == f.accountId || tx.toAccountId == f.accountId) &&
            (startMs == null || tx.ts >= startMs) &&
            (endMs == null || tx.ts <= endMs) &&
            (minA == null || amount >= minA - AMOUNT_EPS) &&
            (maxA == null || amount <= maxA + AMOUNT_EPS) &&
            (q.isEmpty() ||
                tx.merchant.contains(q, true) ||
                tx.note.contains(q, true) ||
                Categories.of(tx.category).label.contains(q, true) ||
                (qAmount != null && abs(amount - qAmount) < 0.005))
    }
}

/** 切类型时顺手清掉对侧的分类：收入切支出还留着 in_salary，只会得到 0 结果 */
private fun setType(f: SearchFilters, type: String) {
    f.type = type
    if (f.category.isNotEmpty() && type != "all" &&
        Categories.isIncomeKey(f.category) != (type == "income")
    ) {
        f.category = ""
    }
}

/** 当前类型对应的分类集；已选分类不在集合里（AI 给了收入分类而类型是「全部」）就补进去免得看不见 */
private fun categoryOptions(f: SearchFilters): List<Cat> {
    val base = Categories.forType(f.type)
    if (f.category.isEmpty() || base.any { it.key == f.category }) return base
    return listOf(Categories.of(f.category)) + base
}

/** 解析 yyyy-MM-dd；不合法返回 null（= 这一端不限）。AI 那边已规范化，这里只是兜底 */
private fun parseDay(s: String): LocalDate? =
    if (s.isBlank()) null else runCatching { LocalDate.parse(s.trim()) }.getOrNull()

/** 某日本机 0 点毫秒：账单 ts 是本机时区时间戳，边界必须按本机时区算，否则会差一整天 */
private fun dayStartMs(d: LocalDate): Long =
    d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

/** 某日 23:59:59.999：区间「含当天」，少这一毫秒就会把当天账单整批漏掉 */
private fun dayEndMs(d: LocalDate): Long =
    d.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1

/**
 * 4 个常用区间快捷项：label + (起, 止)。
 * 止日一律取今天——未来没有账，把区间拉到月末只会让文案看起来更长。
 */
private fun quickRanges(today: LocalDate): List<Triple<String, String, String>> {
    val lastMonth = YearMonth.from(today).minusMonths(1)
    return listOf(
        Triple("本月", today.withDayOfMonth(1).toString(), today.toString()),
        Triple("上月", lastMonth.atDay(1).toString(), lastMonth.atEndOfMonth().toString()),
        Triple("近 7 天", today.minusDays(6).toString(), today.toString()),
        Triple("近 30 天", today.minusDays(29).toString(), today.toString())
    )
}

/** 区间文案：「8/17~8/23」；只有一端就是单边（起始/截止），一侧也照样有效 */
private fun dateRangeText(f: SearchFilters): String = when {
    f.fromDate.isNotEmpty() && f.toDate.isNotEmpty() -> "${mdText(f.fromDate)}~${mdText(f.toDate)}"
    f.fromDate.isNotEmpty() -> "${mdText(f.fromDate)} 起"
    f.toDate.isNotEmpty() -> "至 ${mdText(f.toDate)}"
    else -> "选择日期"
}

/** yyyy-MM-dd → 8/17（筛选 chip 上放不下年份，同年内足够读） */
private fun mdText(iso: String): String =
    parseDay(iso)?.let { "${it.monthValue}/${it.dayOfMonth}" } ?: iso

/** 金额转文本：整数不带小数尾巴（50 而不是 50.00）；小数固定两位 */
private fun numText(d: Double): String =
    if (d % 1.0 == 0.0) d.toLong().toString() else String.format(Locale.US, "%.2f", d)

private fun typeText(type: String): String = when (type) {
    "expense" -> "支出"
    "income" -> "收入"
    "transfer" -> "转账"
    "adjust" -> "对账"
    else -> type
}

/**
 * 生效条件的中文短句列表：摘要行、空结果原因、AI 计划摘要共用同一份口径，
 * 改一处文案三处一起变，不会出现「摘要说 3 个条件、空态说另一套」。
 */
private fun conditionParts(f: SearchFilters, accountLabel: String): List<String> = buildList {
    if (f.type != "all") add("类型=" + typeText(f.type))
    if (f.category.isNotEmpty()) add("分类=" + Categories.of(f.category).label)
    if (f.accountId.isNotEmpty()) add("账户=" + accountLabel.ifEmpty { "指定账户" })
    if (f.fromDate.isNotEmpty() || f.toDate.isNotEmpty()) add(dateRangeText(f))
    val minA = f.minAmount.trim().toDoubleOrNull()
    val maxA = f.maxAmount.trim().toDoubleOrNull()
    when {
        minA != null && maxA != null ->
            add("金额 ¥${numText(minOf(minA, maxA))}~¥${numText(maxOf(minA, maxA))}")
        minA != null -> add("金额≥¥${numText(minA)}")
        maxA != null -> add("金额≤¥${numText(maxA)}")
    }
    if (f.query.isNotBlank()) add("关键词「${f.query.trim()}」")
}

/** 条件摘要行：「分类=餐饮 · 8/17~8/23 · 金额≥¥50」 */
private fun summarize(f: SearchFilters, accountLabel: String): String =
    conditionParts(f, accountLabel).joinToString(" · ").ifEmpty { "全部账单" }

/** 空结果原因：把真正生效的条件复述出来，用户才知道该松开哪一个 */
private fun emptyReason(f: SearchFilters, accountLabel: String): String {
    val parts = conditionParts(f, accountLabel)
    if (parts.isEmpty()) return "账本里还没有账单，先去记一笔吧"
    return parts.joinToString(" + ") + " 没有账单"
}
