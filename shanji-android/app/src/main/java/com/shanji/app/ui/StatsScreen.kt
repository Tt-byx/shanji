package com.shanji.app.ui

import com.shanji.app.data.Ledgers

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AppStore
import com.shanji.app.data.CatShare
import com.shanji.app.data.Categories
import com.shanji.app.data.Ledger
import com.shanji.app.data.MonthlyReportStore
import com.shanji.app.data.Summary
import com.shanji.app.data.TrendPoint
import com.shanji.app.data.Tx
import com.shanji.app.data.fmtAmount
import com.shanji.app.data.round2
import com.shanji.app.data.toLocalDateTime
import com.shanji.app.ui.common.IosSegmented
import com.shanji.app.ui.common.IosAlert
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import com.shanji.app.data.fmtInput
import com.shanji.app.data.BudgetProposal
import com.shanji.app.data.budgetProposal
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import com.shanji.app.data.net.AiCardBtn
import com.shanji.app.ui.common.EmptyState
import com.shanji.app.ui.common.SkeletonLines

import kotlinx.coroutines.launch
import java.time.YearMonth

/**
 * 周/月两种视图的全部派生数据，打包成一个不可变值。
 *
 * 为什么打包：只用 `AnimatedContent(targetState = range)` 是不够的——淡出中的旧内容
 * 与淡入中的新内容如果都去读外层 `range` 派生的变量，两边读到的都是**新**数据，
 * 动画就退化成"一闪"。把数据本身作为 targetState，旧内容自然还拿着旧那份。
 *
 * 性能口径与原来一致：只在 周/月切换、账单版本变化、跨月 时重算（O(n) 聚合不跟着无关注重组跑）。
 */
private data class StatsView(
    val week: Boolean,
    val summary: Summary,
    val cur: Double,
    val prev: Double,
    val diff: Double,
    val trend: List<TrendPoint>,
    val cats: List<CatShare>
)

/** 纯函数：按 周/月 口径算出一屏要用的聚合（与原来五段 remember 的取数逻辑一一对应） */
private fun buildStatsView(isWeek: Boolean, txs: List<Tx>, ym: YearMonth): StatsView {
    val summary = if (isWeek) Ledger.weekSummary(txs) else Ledger.monthSummary(txs, ym)
    val (cur, prev, diff) = if (isWeek) Ledger.weekOverWeek(txs) else Ledger.monthOverMonth(txs, ym)
    val trend = if (isWeek) Ledger.weekDaily(txs) else Ledger.monthlyTrend(txs, ym, 5)
    val cats = if (isWeek) {
        val (s, e) = Ledger.weekRange()
        Ledger.categoryBreakdown(
            txs.filter { t ->
                val d = toLocalDateTime(t.ts); d >= s && d < e && t.type == "expense"
            }
        )
    } else {
        Ledger.categoryBreakdown(Ledger.monthTx(txs, ym))
    }
    return StatsView(isWeek, summary, cur, prev, diff, trend, cats)
}

@Composable
fun StatsScreen(
    onCalendar: () -> Unit = {},
    onReview: () -> Unit = {},
    onSandbox: () -> Unit = {}
) {
    val txs = AppStore.store.txs
    var range by remember { mutableStateOf("month") }
    val ym = YearMonth.now()
    val isWeek = range == "week"

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // v1.26 账务底座：月结锁定（当前月）。锁定后该月账单不允许增删改
    var monthLocked by remember { mutableStateOf(false) }
    var showLockDialog by remember { mutableStateOf(false) }
    LaunchedEffect(ym) {
        monthLocked = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                com.shanji.app.data.db.AppDatabase.getInstance(ctx)
                    .monthLockDao().find(ym.toString())?.let { it.unlockTrail.isBlank() } ?: false
            }.getOrDefault(false)
        }
    }
    // 五组统计只在 数据版本/周月切换/跨月 时重算，避免无关重组跑 O(n)
    val dataVersion = AppStore.version.value
    val view = remember(range, dataVersion, ym) { buildStatsView(isWeek, txs, ym) }
    val insights = remember(range, dataVersion, ym) {
        if (isWeek) emptyList() else Ledger.insights(txs, ym)
    }

    // AI 洞察：带缓存（同月同数据版本不重复调用——原来每次进页都重调一次）；
    // 骨架屏 → 淡入，不再规则文案整块跳变成 AI 文案
    var aiInsight by remember { mutableStateOf<String?>(null) }
    var aiLoading by remember { mutableStateOf(!Ledgers.offline) } // 首帧即骨架，避免规则文案闪现
    // T-5：失败原因统一收口——AI 忙/网络/服务异常都记一句人话，页面用统一失败横幅展示
    var aiError by remember { mutableStateOf<String?>(null) }
    var pendingBudget by remember { mutableStateOf<BudgetProposal?>(null) }
    var insightTick by remember(ym, dataVersion, isWeek) { mutableStateOf(0) }  // 「重新生成」自增打破缓存
    // F22：洞察数字可点开溯源明细；#CARD# 操作按钮与 AI 对话同一套协议
    var traceQuery by remember { mutableStateOf<Map<String, String>?>(null) }
    // U5：addTx 按钮先弹确认再入库（与对话页语义一致，防误触直落真账单）
    var pendingAdd by remember { mutableStateOf<Map<String, String>?>(null) }
    // T-2：正文截取后客户端补链——模型没给的 shanji-trace，按金额反查本机账本补齐（唯一定位才挂）
    val insightBody = remember(aiInsight, dataVersion, ym) {
        val body = aiInsight?.let { it.substringBefore("\n#CARD#").substringBefore("#CARD#").trim() } ?: ""
        com.shanji.app.data.TraceLinks.ensure(body, txs, ym)
    }
    val insightCard = remember(aiInsight) {
        aiInsight?.let { text ->
            val idx = text.indexOf("#CARD#")
            if (idx < 0) null else runCatching {
                kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                    .decodeFromString<com.shanji.app.data.net.AiCard>(text.substring(idx + 6).trim())
            }.getOrNull()
        }
    }
    /** 洞察卡按钮：与 AI 对话卡片同一分发逻辑（queryTx 弹明细 / budget_set / addTx 本地执行） */
    fun insightBtn(btn: com.shanji.app.data.net.AiCardBtn) {
        when (btn.fn) {
            "queryTx" -> traceQuery = btn.params.mapValues { it.value.toString().trim('"') }
            "budget_set" -> {
                pendingBudget = btn.budgetProposal()
                if (pendingBudget == null) {
                    android.widget.Toast.makeText(ctx, "无法识别预算分类，请在预算设置中手动填写", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            "addTx" -> {
                val amount = btn.params["amount"]?.toString()?.trim('"')?.toDoubleOrNull() ?: 0.0
                if (amount > 0) {
                    // U5：与对话页同语义——先弹确认再入库，防误触/AI 幻觉值直落账本
                    pendingAdd = btn.params.mapValues { it.value.toString().trim('"') }
                } else {
                    android.widget.Toast.makeText(
                        ctx, "AI 没给金额，这笔没记上", android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }
    /** 溯源链接 shanji-trace:category=dining&month=2026-11 → 弹出对应账单明细（洞察卡/画像共用） */
    fun onTraceUrl(url: String) {
        val params = url.substringAfter("shanji-trace:", "")
            .split("&").mapNotNull { kv ->
                val i = kv.indexOf('=')
                if (i > 0) kv.substring(0, i) to kv.substring(i + 1) else null
            }.toMap()
        if (params.isNotEmpty()) traceQuery = params
    }
    val persona = remember {
        ctx.getSharedPreferences("shanji_prefs", android.content.Context.MODE_PRIVATE)
            .getString("ai_persona", null)
    }

    androidx.compose.runtime.LaunchedEffect(ym, dataVersion, insightTick, isWeek) {
        // T-5：每轮重新判定，上一轮的失败提示不残留
        aiError = null
        aiInsight = null
        if (Ledgers.offline || insights.isEmpty() || isWeek) { aiLoading = false; return@LaunchedEffect }
        // 缓存 key 必须是数据指纹：进程内 version 重启归零会撞上别的时期的旧缓存（同屏两个矛盾数字），
        // 而且每写一次库 version++ 会让缓存永远不命中、每次进页都白调 AI。
        // 指纹只算当月账单（改 9 月的账不该让 11 月缓存失效）；Long 位宽防 32 位碰撞（G7/G8）
        val fp = Ledger.dataFingerprint(Ledger.monthTx(txs, ym))
        // insight2 前缀：卡片协议改成「lines=正文」后旧缓存格式不同，换前缀一次性作废
        val cacheKey = "insight2_${ym}_$fp"
        if (insightTick == 0) {
            MonthlyReportStore.get(ctx, cacheKey)?.let {
                aiInsight = it; aiLoading = false; return@LaunchedEffect
            }
        }
        aiLoading = true
        val r = runCatching {
            // 分类给 key(label) 两态 + 标明月份：洞察卡的 shanji-trace 链接要靠它拼 category/month（F22）
            val stats = "月份=$ym；本月支出¥${fmtAmount(view.summary.expense)}、收入¥${fmtAmount(view.summary.income)}；" +
                "分类：" + view.cats.take(5).joinToString("、") { "${it.cat.key}(${it.cat.label})¥${fmtAmount(it.amount)}" }
            com.shanji.app.data.AiClient.insight(ctx, "insight", insights, stats, persona)
        }
        r.getOrNull()?.let {
            aiInsight = it
            // U6：clearPrefix 用全前缀 insight2_——往月条目同样不再被读，一次清光不随月份堆积
            MonthlyReportStore.put(ctx, cacheKey, it, clearPrefix = "insight2_")
        }
        if (r.isFailure) {
            // T-5：不论是否限流都记原因——降级不能无提示，页面要告诉用户为什么只剩规则版
            // （aiErrorText 把 AI_BUSY 翻成「AI 正忙，稍后再试」，其余用异常 message 兜底）
            val failure = r.exceptionOrNull()
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            aiError = com.shanji.app.ui.common.aiErrorText(failure)
        }
        aiLoading = false
    }

    // ---------------- N5 本月消费画像（替换掉名不副实的"月度报告"） ----------------
    // 服务端 kind="monthly_report" 现在走专用画像提示词：总览 + 结构/趋势/异常三维度 + 建议。
    // 其中"趋势"维度只有在 [统计] 里给了对比月份时才允许写，所以 stats 必须同时带**上月**数据。
    // 按需生成（进页不自动烧一次 AI 调用），生成过就按月+账单指纹缓存在本机。
    var portrait by remember { mutableStateOf<String?>(null) }
    // 合并后画像默认收起：用户先看结论与行动，想看「结构/趋势/异常」再展开。
    var showPortrait by remember { mutableStateOf(false) }
    var portraitLoading by remember { mutableStateOf(false) }
    var portraitError by remember { mutableStateOf<String?>(null) }
    // 指纹覆盖「本月 + 上月」：画像的趋势维度和环比结论都依赖上月数据，只算本月的指纹会漏掉上月改账
    val portraitKey = remember(dataVersion, ym) {
        "portrait_${ym}_" + Ledger.dataFingerprint(
            Ledger.monthTx(txs, ym) + Ledger.monthTx(txs, ym.minusMonths(1))
        )
    }

    /**
     * 画像的 [统计] 段：服务端硬性规则是"每个数字都必须来自 [统计]，没给的维度省略"，
     * 所以这里要给全：本月支出/收入/结余、分类占比、支出笔数、预算使用率，
     * 以及上一月的同口径数据（趋势/环比维度唯一的数据来源）。
     */
    fun portraitStats(target: YearMonth): String {
        val s = Ledger.monthSummary(txs, target)
        val targetTxs = Ledger.monthTx(txs, target)
        val cs = Ledger.categoryBreakdown(targetTxs).take(5)
        val expenseCount = targetTxs.count { it.type == "expense" }
        // 预算使用率：读当前生效的总预算（画像只出本月，口径与预算卡一致）
        val totalBudget = AppStore.budgets.total()
        val usage = if (totalBudget > 0) {
            "预算使用率${Math.round(s.expense / totalBudget * 100)}%（总预算¥${fmtAmount(totalBudget)}）"
        } else {
            "本月没设预算"
        }
        val prev = target.minusMonths(1)
        val ps = Ledger.monthSummary(txs, prev)
        val pcs = Ledger.categoryBreakdown(Ledger.monthTx(txs, prev)).take(5)
        val d = round2(s.expense - ps.expense)
        val trendWord = when {
            d > 0 -> "多"
            d < 0 -> "少"
            else -> "持平" // 持平不写金额差异，避免"多/少 ¥0.00"这种别扭句子
        }
        val trendText = if (d == 0.0) "环比：本月支出与上月持平"
        else "环比：本月支出比上月${trendWord}¥${fmtAmount(kotlin.math.abs(d))}"
        return "月份=$target；本月支出¥${fmtAmount(s.expense)}、收入¥${fmtAmount(s.income)}、" +
            "结余¥${fmtAmount(s.balance)}、支出笔数$expenseCount、$usage；" +
            "分类：" + cs.joinToString("、") { "${it.cat.key}(${it.cat.label})¥${fmtAmount(it.amount)}占${it.pct}%" } +
            "；上月($prev)：支出¥${fmtAmount(ps.expense)}、收入¥${fmtAmount(ps.income)}、结余¥${fmtAmount(ps.balance)}；" +
            "上月分类：" + pcs.joinToString("、") { "${it.cat.label}¥${fmtAmount(it.amount)}" } +
            "；$trendText"
    }

    /** force=true 表示「重新生成」：跳过本机缓存；false 表示首次生成，能命中缓存就不烧 AI */
    val loadPortrait: (Boolean) -> Unit = { force ->
        if (!Ledgers.offline && !portraitLoading) {
            val cached = if (force) null else MonthlyReportStore.get(ctx, portraitKey)
            if (cached != null) {
                portrait = cached
                portraitError = null
            } else {
                portraitLoading = true
                portraitError = null
                scope.launch {
                    runCatching {
                        com.shanji.app.data.AiClient.insight(
                            ctx, "monthly_report",
                            Ledger.insights(txs, ym), // 规则命中当 [事件] 段：异常维度只在这几条里挑
                            portraitStats(ym),
                            persona
                        )
                    }.onSuccess {
                        portrait = it
                        // clearPrefix 只清 portrait_：洞察缓存 insight2_ 不能被画像连带清掉
                        MonthlyReportStore.put(ctx, portraitKey, it, clearPrefix = "portrait_")
                    }.onFailure { e ->
                        // T-5：失败文案统一走 aiErrorText（忙/不可用两种口径由共用件收口）
                        portraitError = com.shanji.app.ui.common.aiErrorText(e)
                    }
                    portraitLoading = false
                }
            }
        }
    }

    // 展开画像时才真正生成（默认收起 = 不多烧一次 AI）；已有内容/正在生成则不重复触发。
    androidx.compose.runtime.LaunchedEffect(showPortrait) {
        if (showPortrait && portrait == null && !portraitLoading) loadPortrait(false)
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        // 页头两行：原来「统计 + 复盘 + 月结 + 日历 + 周/月分段」全挤一行，360dp 屏上大标题只剩约 36dp
        // 必然折行；拆成「Large Title + 日历」/「复盘·月结 + 周月分段」，标题独占一行，动作按层级落到第二行
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "统计",
                style = MaterialTheme.typography.displayLarge,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onCalendar) {
                Icon(
                    Icons.Outlined.CalendarMonth, "日历",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(21.dp)
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // v1.26 月度复盘：一次点击出整份复盘
            TextButton(onClick = onReview) {
                Icon(Icons.Outlined.Assessment, null, Modifier.size(17.dp))
                Spacer(Modifier.width(5.dp))
                Text("复盘", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
            }
            // v1.26 账务底座：月结锁定入口
            TextButton(onClick = { showLockDialog = true }) {
                Icon(if (monthLocked) Icons.Outlined.Lock else Icons.Outlined.LockOpen, null, Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    if (monthLocked) "已结账" else "月结",
                    fontSize = 13.sp,
                    color = if (monthLocked) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.weight(1f))
            IosSegmented(
                options = listOf("周", "月"),
                selectedIndex = if (range == "week") 0 else 1,
                modifier = Modifier.width(120.dp)
            ) { idx -> range = if (idx == 0) "week" else "month" }
        }

        val comparison = when {
            view.diff == 0.0 -> "与上期持平"
            else -> "较上" + (if (isWeek) "周" else "月") +
                (if (view.diff > 0) "多花 " else "少花 ") + "¥" + fmtAmount(kotlin.math.abs(view.diff))
        }
        BalancePanel(if (isWeek) "本周支出" else "${ym.monthValue}月支出", view.summary.expense,
            "收入", view.summary.income, "结余", view.summary.balance, comparison)
        Spacer(Modifier.height(14.dp))
        LifeEntry(txs)
        Spacer(Modifier.height(8.dp))
        if (!isWeek) WatchPanel(txs, ym) { traceQuery = it }
        // 趋势图 + 分类占比：同样跟着周/月切换做淡入淡出
        AnimatedContent(
            targetState = view,
            transitionSpec = {
                fadeIn(tween(220)) togetherWith fadeOut(tween(220))
            },
            label = "stats-detail"
        ) { v ->
            var selection by remember(v.week, ym) { mutableStateOf<Int?>(null) }
            val period = chartPeriod(ym, v.week, selection)
            val breakdown = remember(period, dataVersion, v) {
                when {
                    selection == null -> v.cats
                    v.week -> Ledger.categoryBreakdown(txs.filter { toLocalDateTime(it.ts).toLocalDate().toString() == period["day"] })
                    else -> Ledger.categoryBreakdown(Ledger.monthTx(txs, YearMonth.parse(period.getValue("month"))))
                }
            }
            Column(Modifier.fillMaxWidth()) {
                // 趋势图卡
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        BarChart(v.trend, v.week, selection) { index ->
                            selection = if (selection == index || (!v.week && index == v.trend.lastIndex)) null else index
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // 分类占比卡
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // 条目增减（周切月分类数变多/变少）用 animateContentSize 平滑过渡。
                    // 调研 #19 原本建议列表项用 Modifier.animateItem()——它是 LazyItemScope 的 API，
                    // 而本页根容器必须是 verticalScroll（要求保留），把 LazyColumn 塞进同方向滚动容器
                    // 会因"高度无界"直接崩，所以这里用尺寸动画代替，不引懒列表。
                    Column(Modifier.fillMaxWidth().padding(16.dp).animateContentSize()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.DonutSmall, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(7.dp))
                            val title = selection?.let { (if (v.week) "周" else "") + v.trend[it].label } ?: if (v.week) "本周" else "本月"
                            Text("${title}分类占比", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            if (selection != null) {
                                Text(if (v.week) "查看全周" else "回到本月", fontSize = 13.sp,
                                    modifier = Modifier.clickable { selection = null }.padding(6.dp))
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        if (breakdown.isEmpty()) {
                            // 统一空态（调研 #20）：原来是一行 13sp 灰字，和其它页面的空态长得都不一样
                            EmptyState(
                                title = "还没有支出记录",
                                hint = if (selection != null) "点选其他日期查看支出" else "记一笔支出后即可查看分类占比"
                            )
                        } else {
                            val sum = breakdown.sumOf { it.amount }.coerceAtLeast(0.01)
                            breakdown.forEach { c ->
                                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) {
                                    traceQuery = mapOf("category" to c.cat.key, "type" to "expense") +
                                        period
                                }.heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(36.dp).background(MaterialTheme.colorScheme.background, RoundedCornerShape(11.dp)),
                                        contentAlignment = Alignment.Center) {
                                        Icon(transactionIcon("expense", c.cat.key), null, Modifier.size(20.dp))
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(c.cat.label, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                            Text("¥${fmtAmount(c.amount)}", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                            Text("${c.pct}%", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.width(42.dp), textAlign = TextAlign.End)
                                        }
                                        Spacer(Modifier.height(7.dp))
                                        Box(Modifier.fillMaxWidth().height(4.dp).background(MaterialTheme.colorScheme.outline, CircleShape)) {
                                            Box(Modifier.fillMaxWidth((c.amount / sum).toFloat().coerceIn(0f, 1f))
                                                .height(4.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                                        }
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "查看明细",
                                        Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        // 本月预算卡（仅月视图）。A20 的按月快照 / 上月结转 / 可调提醒阈值都在 BudgetCard 里收口，
        // 本页只负责在月视图把它挂上去——预算只有一套口径，避免两处各算一遍。
        if (!isWeek) BudgetCard(ym, onSandbox)
        // v1.34：预算改过但还没同步时，预算数字以本机为准
        if (!isWeek) PendingSyncHint(PendingSyncKind.BUDGET)

        // 洞察卡（v1.22.1 合并「本月洞察」+「本月画像」）：
        // 原来两张卡各调一次 AI、内容都在讲本月消费，用户看到的是两份重复结论。
        // 现在只保留一张卡：主视图是可点的洞察（要点 + 行动按钮），
        // 「完整消费画像」（结构/趋势/异常）降级为卡内可展开的一段，默认收起。
        // 画像能力没丢，但不会和洞察同时糊在屏幕上。
        if (!isWeek) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.fillMaxWidth().padding(14.dp)) {
                    val body = aiInsight
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("本月洞察", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Text(
                                when {
                                    aiLoading -> "正在分析本月收支…"
                                    !body.isNullOrBlank() -> "AI 生成 · 依据本地账本"
                                    else -> "本地账本分析"
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp, lineHeight = 17.sp
                            )
                        }
                        if (Ledgers.offline) {
                            view.cats.firstOrNull()?.let { top ->
                                MiniAction("查看${top.cat.label}明细") {
                                    traceQuery = mapOf("month" to ym.toString(), "category" to top.cat.key, "type" to "expense")
                                }
                            }
                        } else if (aiLoading) {
                            CircularProgressIndicator(Modifier.padding(12.dp).size(18.dp), strokeWidth = 2.dp)
                        } else if (insights.isNotEmpty() && aiError == null) {
                            MiniAction("重新生成") { insightTick++ }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    when {
                        // 骨架屏：提前占好三行版面，AI 返回后原地淡入替换（统一走 ui/common 的骨架件）
                        aiLoading -> SkeletonLines(3)
                        !body.isNullOrBlank() -> {
                            val fade = remember(body) { Animatable(0f) }
                            androidx.compose.runtime.LaunchedEffect(body) { fade.animateTo(1f, tween(400)) }
                            Column(Modifier.alpha(fade.value)) {
                                // 正文走 Markdown：数字后的 shanji-trace 链接可点开明细（F22）
                                MarkdownText(
                                    insightBody,
                                    modifier = Modifier.fillMaxWidth(),
                                    onLink = { url -> onTraceUrl(url) }
                                )
                                // 操作卡片：标题/补充行/按钮（queryTx 查明细 · budget_set 设预算 · addTx 记一笔）
                                insightCard?.let { card ->
                                    // 模型的行动标题可能与实际分类矛盾，按钮已说明下一步。
                                    if (card.title.isNotBlank() && !(card.buttons.isNotEmpty() && card.title.trimStart().startsWith("下一步"))) {
                                        Spacer(Modifier.height(8.dp))
                                        Text(card.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, lineHeight = 19.sp)
                                    }
                                    card.lines.forEach {
                                        Text("· $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 18.sp)
                                    }
                                    InsightActions(card.buttons, ::insightBtn)
                                }
                            }
                        }
                        else -> {
                            // T-5：失败态统一成「原因横幅 + 重试」，下面照常展示规则文案；
                            // 原 EmptyState 标题与横幅语义重复，这里不再重复一遍
                            if (aiError != null) {
                                com.shanji.app.ui.common.AiFailBanner(
                                    message = aiError!!,
                                    onRetry = { insightTick++ }
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                            if (insights.isEmpty()) {
                                // 没有规则要点时也要给一句收尾，不能只剩一条横幅
                                Text(
                                    "本月有支出后，这里会显示消费分析。", fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                insights.forEach {
                                    Text("· $it", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, lineHeight = 20.sp)
                                }
                            }
                        }
                    }

                    if (!Ledgers.offline) {
                        // ---- 完整消费画像（原「本月画像」卡合并到这里，默认收起）----
                        Spacer(Modifier.height(12.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clickable(role = Role.Button) { showPortrait = !showPortrait },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("完整消费画像", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                            Icon(
                                if (showPortrait) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                if (showPortrait) "收起" else "展开", Modifier.size(20.dp)
                            )
                        }
                        AnimatedVisibility(
                            visible = showPortrait,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                                val text = portrait
                                val err = portraitError
                                when {
                                    portraitLoading -> SkeletonLines(4)
                                    text != null -> {
                                        MarkdownText(
                                            // T-2：画像正文同样补链，数字可点开溯源明细
                                            com.shanji.app.data.TraceLinks.ensure(text, txs, ym),
                                            modifier = Modifier.fillMaxWidth(),
                                            onLink = { url -> onTraceUrl(url) }
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                            MiniAction("重新生成") { loadPortrait(true) }
                                        }
                                    }
                                    err != null -> com.shanji.app.ui.common.AiFailBanner(
                                        message = err,
                                        onRetry = { loadPortrait(true) }
                                    )
                                    else -> EmptyState(
                                        title = "还没有完整画像",
                                        hint = "按本月支出结构、趋势和预算使用率生成，一次约 3 秒",
                                        glyph = false,
                                        action = { MiniAction("生成完整画像") { loadPortrait(false) } }
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        Spacer(Modifier.height(96.dp))
    }

    pendingBudget?.let { ProposalDialog(it) { pendingBudget = null } }

    // 洞察数字溯源明细（F22 共享弹层；统计页只读，不带编辑入口）
    TraceSheet(query = traceQuery, onDismiss = { traceQuery = null })

    // v1.26 月结锁定确认（锁定 / 解锁都要明确点一下，解锁写留痕）
    if (showLockDialog) {
        IosAlert(
            title = if (monthLocked) "解除月结锁定？" else "月结锁定 $ym？",
            confirmText = if (monthLocked) "解除" else "锁定",
            destructive = !monthLocked,
            onConfirm = {
                showLockDialog = false
                val wasLocked = monthLocked
                val dao = com.shanji.app.data.db.AppDatabase.getInstance(ctx).monthLockDao()
                scope.launch {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        if (wasLocked) {
                            // 解锁不删行：留下 unlockTrail 作为重开痕迹
                            dao.markUnlocked(ym.toString(), System.currentTimeMillis().toString() + ";manual unlock")
                        } else {
                            dao.insert(
                                com.shanji.app.data.db.MonthLockEntity(
                                    ym = ym.toString(),
                                    lockedAt = System.currentTimeMillis()
                                )
                            )
                        }
                    }
                    monthLocked = !wasLocked
                    android.widget.Toast.makeText(
                        ctx, if (wasLocked) "已解除月结锁定" else "已结账锁定",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            },
            onDismiss = { showLockDialog = false }
        )
    }

    // U5：addTx 确认弹层——金额/商户/分类过目后再入库（type/category 先 sanitize 收口）
    pendingAdd?.let { p ->
        val amount = p["amount"]?.toDoubleOrNull() ?: 0.0
        val (txType, txCat) = com.shanji.app.data.sanitizeAiTx(
            p["type"] ?: "expense", p["category"] ?: "other"
        )
        val merchant = p["merchant"]?.takeIf { it.isNotBlank() } ?: "未填商户"
        IosAlert(
            title = "记一笔？",
            message = "¥${fmtAmount(amount)} · $merchant · " +
                "${Categories.of(txCat).label} · ${if (txType == "income") "收入" else "支出"}",
            confirmText = "记下",
            onConfirm = {
                AppStore.store.add(
                    com.shanji.app.data.newTx(txType, amount, p["merchant"] ?: "", txCat)
                )
                android.widget.Toast.makeText(
                    ctx, "已记一笔 ¥${fmtAmount(amount)}", android.widget.Toast.LENGTH_SHORT
                ).show()
                pendingAdd = null
            },
            onDismiss = { pendingAdd = null }
        )
    }
}


@Composable
private fun MiniAction(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 6.dp)) {
        if (text == "重新生成") {
            Icon(Icons.Default.Refresh, null, Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(text, fontSize = 12.sp)
    }
}

@Composable
internal fun InsightActions(buttons: List<AiCardBtn>, onClick: (AiCardBtn) -> Unit) {
    val actions = buttons.filter { it.label.isNotBlank() && it.fn in listOf("queryTx", "budget_set", "addTx") }
        .sortedBy { it.fn != "queryTx" }
    if (actions.isEmpty()) return
    Spacer(Modifier.height(14.dp))
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale
        if (actions.size == 2 && maxWidth >= (308 * scale).dp && actions.all { it.label.length <= 7 }) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                actions.forEachIndexed { i, b ->
                    InsightButton(b, i == 0, Modifier.weight(1f)) { onClick(b) }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                actions.forEachIndexed { i, b ->
                    InsightButton(b, i == 0, Modifier.fillMaxWidth()) { onClick(b) }
                }
            }
        }
    }
}

@Composable
private fun InsightButton(action: AiCardBtn, primary: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val icon: ImageVector = when (action.fn) {
        "queryTx" -> Icons.AutoMirrored.Outlined.ReceiptLong
        "budget_set" -> Icons.Outlined.AccountBalanceWallet
        else -> Icons.Default.Add
    }
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(13.dp),
        colors = if (primary) ButtonDefaults.buttonColors() else
            ButtonDefaults.buttonColors(containerColor = colors.surface, contentColor = colors.onSurface),
        border = if (primary) null else BorderStroke(1.dp, colors.onSurface.copy(alpha = 0.24f)),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
    ) {
        Icon(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.width(7.dp))
        val budget = action.budgetProposal()
        val label = when {
            budget == null -> action.label
            budget.key.isEmpty() -> "设置总预算"
            else -> "设置${Categories.of(budget.key).label}预算"
        }
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            lineHeight = 20.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun BarChart(points: List<TrendPoint>, week: Boolean, selection: Int?, onPick: (Int) -> Unit) {
    if (points.isEmpty()) return
    val current = points.indexOfFirst { it.isCurrent }.takeIf { it >= 0 } ?: points.lastIndex
    val picked = selection ?: current
    val peak = (points.maxOfOrNull { it.expense } ?: 0.0).coerceAtLeast(.01)
    val colors = MaterialTheme.colorScheme
    val active = points[picked]
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.InsertChartOutlined, null, Modifier.size(19.dp))
        Spacer(Modifier.width(7.dp))
        Text(if (week) "本周支出" else "近 5 个月", fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f))
        androidx.compose.animation.Crossfade(active, animationSpec = tween(140), label = "chartAmount") { value ->
            Text((if (week) "周" else "") + value.label + "  ¥" + fmtAmount(value.expense),
                fontWeight = FontWeight.Medium, fontSize = 14.sp)
        }
    }
    Spacer(Modifier.height(14.dp))
    val grow = remember(points) { Animatable(0f) }
    LaunchedEffect(points) { grow.animateTo(1f, tween(310)) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        points.forEachIndexed { i, point ->
            val isPicked = i == picked
            val emphasis by androidx.compose.animation.core.animateFloatAsState(
                if (isPicked) 1f else 0f, tween(150), label = "column")
            Column(Modifier.weight(1f).clip(RoundedCornerShape(11.dp))
                .background(colors.onSurface.copy(alpha = .052f * emphasis))
                .semantics { selected = isPicked }
                .clickable(role = Role.Button) { onPick(i) }
                .padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(compactExpense(point.expense), fontSize = 11.sp, maxLines = 1,
                    color = if (isPicked) colors.onSurface else colors.onSurfaceVariant)
                Box(Modifier.fillMaxWidth().height(78.dp), contentAlignment = Alignment.BottomCenter) {
                    if (point.expense > 0) {
                        val height = (point.expense / peak * 70).toFloat().coerceIn(2f, 70f)
                        Box(Modifier.width(if (week) 18.dp else 25.dp).height((height * grow.value).dp)
                            .background(colors.onSurface.copy(alpha = .26f + .74f * emphasis),
                                RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)))
                    } else {
                        Box(Modifier.size(4.dp).background(colors.outline, CircleShape))
                    }
                }
                Spacer(Modifier.height(7.dp))
                Text(point.label.substringAfter("年"), fontSize = 12.sp,
                    fontWeight = if (isPicked) FontWeight.Bold else FontWeight.Normal,
                    color = if (isPicked) colors.onSurface else colors.onSurfaceVariant)
            }
        }
    }
}

internal fun compactExpense(value: Double): String = when {
    value <= 0 -> "—"
    value < 1 -> "<1"
    value >= 100000000 -> String.format(java.util.Locale.US, "%.1f亿", value / 100000000)
    value >= 10000 -> String.format(java.util.Locale.US, "%.1f万", value / 10000)
    else -> String.format(java.util.Locale.US, "%.0f", value)
}

@Composable
internal fun ProposalDialog(proposal: BudgetProposal, dismiss: () -> Unit) {
        val ctx = LocalContext.current
        val key = proposal.key
        val total = key.isEmpty()
        val label = if (total) "每月总预算" else "${Categories.of(key).label}月预算"
        val kind = if (total) "total" else "category"
        val old = if (total) AppStore.budgets.total() else AppStore.budgets.ofCategory(key)
        val current = if (old > 0) "当前 ¥${fmtAmount(old)}" else "当前未设置"
        var input by remember(proposal) { mutableStateOf(proposal.amount?.let(::fmtInput).orEmpty()) }
        val amount = input.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surface,
            onDismissRequest = { dismiss() },
            title = { Text(label, fontSize = 19.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(current, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(16.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = input,
                        onValueChange = { if (it.matches(Regex("[0-9]{0,8}([.][0-9]{0,2})?"))) input = it },
                        label = { Text(if (proposal.amount == null) "预算金额" else "AI 建议金额，可修改") },
                        prefix = { Text("¥ ") },
                        singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal
                        ),
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            },
            dismissButton = { TextButton(onClick = { dismiss() }) { Text("取消") } },
            confirmButton = {
                Button(enabled = amount != null, onClick = {
                    if (amount != null) {
                        dismiss()
                        AppStore.budgets.set(kind, key, amount)
                        AppSnack.show(ctx, "已设置$label ¥${fmtAmount(amount)}", "撤销") {
                            AppStore.budgets.set(kind, key, old)
                        }
                    }
                }) { Text("确认设置") }
            }
        )
    }

internal fun chartPeriod(month: YearMonth, week: Boolean, index: Int?,
                         today: java.time.LocalDate = java.time.LocalDate.now()): Map<String, String> {
    if (!week) return mapOf("month" to month.minusMonths(4L - (index ?: 4)).toString())
    if (index == null) return mapOf("period" to "week")
    return mapOf("day" to Ledger.weekRange(today).first.toLocalDate().plusDays(index.toLong()).toString())
}
