package com.shanji.app.ui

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
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.graphics.Color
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
import com.shanji.app.data.SpendForecast
import com.shanji.app.data.Summary
import com.shanji.app.data.TrendPoint
import com.shanji.app.data.Tx
import com.shanji.app.data.fmtAmount
import com.shanji.app.data.round2
import com.shanji.app.data.toLocalDateTime
import com.shanji.app.ui.common.IosSegmented
import com.shanji.app.ui.common.IosAlert
import com.shanji.app.ui.common.AiBadge
import com.shanji.app.ui.common.EmptyState
import com.shanji.app.ui.common.SkeletonLines
import com.shanji.app.ui.theme.Amber
import com.shanji.app.ui.theme.Green
import com.shanji.app.ui.theme.Primary
import com.shanji.app.ui.theme.PrimarySoft
import com.shanji.app.ui.theme.Red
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
    var aiLoading by remember { mutableStateOf(true) } // 首帧即骨架，避免规则文案闪现
    // T-5：失败原因统一收口——AI 忙/网络/服务异常都记一句人话，页面用统一失败横幅展示
    var aiError by remember { mutableStateOf<String?>(null) }
    var insightTick by remember { mutableStateOf(0) }  // 「重新生成」自增打破缓存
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
                val amount = btn.params["amount"]?.toString()?.trim('"')?.toDoubleOrNull() ?: 0.0
                if (amount > 0) {
                    val scopeName = btn.params["scope"]?.toString()?.trim('"') ?: "total"
                    val cat = btn.params["category"]?.toString()?.trim('"') ?: ""
                    if (scopeName == "category") {
                        // G11：分类 key 合法性校验，非法则忽略并提示（避免存出「其他」预算/撞通知 id）
                        val catKey = com.shanji.app.data.normalizeCatKey(cat)
                        if (catKey == null) {
                            android.widget.Toast.makeText(
                                ctx, "分类「$cat」不认识，预算没设置", android.widget.Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            // A-21：执行前记旧值，落库后给「撤销」——budget_set 原来直落库无回退
                            val old = AppStore.budgets.ofCategory(catKey)
                            AppStore.budgets.set("category", catKey, amount)
                            AppSnack.show(
                                ctx,
                                "已设置${Categories.of(catKey).label}预算 ¥${fmtAmount(amount)}",
                                "撤销"
                            ) {
                                // 旧值 ≤0 时 BudgetStore 走删除分支，等价于回到"没设过"的状态
                                AppStore.budgets.set("category", catKey, old)
                            }
                        }
                    } else {
                        val old = AppStore.budgets.total()
                        AppStore.budgets.set("total", "", amount)
                        AppSnack.show(ctx, "已设置总预算 ¥${fmtAmount(amount)}", "撤销") {
                            AppStore.budgets.set("total", "", old)
                        }
                    }
                } else {
                    // U1：AI 没给金额时不能静默无反应
                    android.widget.Toast.makeText(
                        ctx, "AI 没给金额，去预算设置里手动填一下", android.widget.Toast.LENGTH_SHORT
                    ).show()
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

    androidx.compose.runtime.LaunchedEffect(ym, dataVersion, insightTick) {
        // T-5：每轮重新判定，上一轮的失败提示不残留
        aiError = null
        if (insights.isEmpty() || isWeek) { aiLoading = false; return@LaunchedEffect }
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
            aiError = com.shanji.app.ui.common.aiErrorText(r.exceptionOrNull())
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
        if (!portraitLoading) {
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
                    Icons.Filled.CalendarMonth, "日历",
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
                Text("复盘", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
            }
            // v1.26 账务底座：月结锁定入口
            TextButton(onClick = { showLockDialog = true }) {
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

        // 本月预算卡（仅月视图）。A20 的按月快照 / 上月结转 / 可调提醒阈值都在 BudgetCard 里收口，
        // 本页只负责在月视图把它挂上去——预算只有一套口径，避免两处各算一遍。
        if (!isWeek) BudgetCard(ym)
        // v1.34：预算改过但还没同步时，预算数字以本机为准
        if (!isWeek) PendingSyncHint(PendingSyncKind.BUDGET)

        // v1.29 预消费拦截（调研 §三 机会 6）：超支预提醒 + 本月还能花多少。
        // 放在预算卡下面：预算卡讲"用了多少"，这张卡讲"还来不来得及"。
        if (!isWeek) SpendForecastCard(ym, view.summary.expense)

        // v1.37 沙盘：预算卡讲"用了多少"，预消费卡讲"还来得及吗"，沙盘讲"如果……会怎样"。
        if (!isWeek) SandboxEntryCard(onOpen = onSandbox)

        // 总览卡：周/月切换时内容交叉淡入淡出（220ms，与 nav 代理的页面转场时长一致）。
        // targetState 用整份 view（不是 range），见 StatsView 注释。
        AnimatedContent(
            targetState = view,
            transitionSpec = {
                fadeIn(tween(220)) togetherWith fadeOut(tween(220))
            },
            label = "stats-summary"
        ) { v ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(
                        if (v.week) "本周总支出" else "${ym.monthValue}月总支出",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "¥" + fmtAmount(v.summary.expense), fontSize = 40.sp, lineHeight = 44.sp,
                        fontWeight = FontWeight.SemiBold, letterSpacing = (-0.8).sp
                    )
                    if (v.prev > 0 || v.cur > 0) {
                        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (v.diff <= 0) "较上${if (v.week) "周" else "月"}少花 ¥${fmtAmount(-v.diff)}"
                                else "较上${if (v.week) "周" else "月"}多花 ¥${fmtAmount(v.diff)}",
                                fontSize = 12.sp,
                                color = if (v.diff <= 0) Green else Amber
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("✨ 本月洞察", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        Text(
                            "重新生成", fontSize = 12.sp, color = Primary,
                            // U11+U14：点击区域 ≥48dp（宽高都兜底）+ 按钮语义
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clickable(role = Role.Button) { insightTick++ }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    // T-1：AI 生成合规标识单独一行，显眼且不和「重新生成」抢宽度
                    AiBadge()
                    Spacer(Modifier.height(10.dp))
                    val body = aiInsight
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
                                    if (card.title.isNotBlank()) {
                                        Spacer(Modifier.height(8.dp))
                                        Text(card.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, lineHeight = 19.sp)
                                    }
                                    card.lines.forEach {
                                        Text("· $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 18.sp)
                                    }
                                    if (card.buttons.isNotEmpty()) {
                                        Spacer(Modifier.height(8.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            card.buttons.forEach { b ->
                                                if (b.label.isBlank()) return@forEach
                                                Text(
                                                    b.label, fontSize = 12.sp, color = Primary,
                                                    // U11+U14：按钮触控区 ≥48dp（宽高都兜底）+ 按钮语义
                                                    modifier = Modifier
                                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                        .background(PrimarySoft, RoundedCornerShape(999.dp))
                                                        .clickable(role = Role.Button) { insightBtn(b) }
                                                        .padding(horizontal = 14.dp, vertical = 7.dp)
                                                )
                                            }
                                        }
                                    }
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
                                    "这次规则版也没算出要点", fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                insights.forEach {
                                    Text("· $it", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, lineHeight = 20.sp)
                                }
                            }
                        }
                    }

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
                        Text("完整消费画像", fontSize = 13.sp, color = Primary, modifier = Modifier.weight(1f))
                        Text(if (showPortrait) "收起 ▴" else "展开 ▾", fontSize = 12.sp, color = Primary)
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
            Spacer(Modifier.height(14.dp))
        }

        // 趋势图 + 分类占比：同样跟着周/月切换做淡入淡出
        AnimatedContent(
            targetState = view,
            transitionSpec = {
                fadeIn(tween(220)) togetherWith fadeOut(tween(220))
            },
            label = "stats-detail"
        ) { v ->
            Column(Modifier.fillMaxWidth()) {
                // 趋势图卡
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(
                            if (v.week) "本周各天支出" else "近 5 个月趋势",
                            fontSize = 14.sp, fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(14.dp))
                        BarChart(v.trend)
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
                        Text("分类占比", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(14.dp))
                        if (v.cats.isEmpty()) {
                            // 统一空态（调研 #20）：原来是一行 13sp 灰字，和其它页面的空态长得都不一样
                            EmptyState(
                                title = "还没有支出记录",
                                hint = if (v.week) "本周记一笔就能看到分类占比" else "本月记一笔就能看到分类占比"
                            )
                        } else {
                            val max = v.cats.first().amount
                            v.cats.forEach { c ->
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(Modifier.size(8.dp).background(Color(c.cat.color), CircleShape))
                                    Spacer(Modifier.width(8.dp))
                                    Text(c.cat.label, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                    Text("¥${fmtAmount(c.amount)}", fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "${c.pct}%", fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.width(36.dp), textAlign = TextAlign.End
                                    )
                                }
                                Box(
                                    Modifier.fillMaxWidth().height(6.dp)
                                        .background(MaterialTheme.colorScheme.outline, RoundedCornerShape(3.dp))
                                ) {
                                    Box(
                                        Modifier.fillMaxWidth((c.amount / max).toFloat())
                                            .height(6.dp).background(Color(c.cat.color), RoundedCornerShape(3.dp))
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(96.dp))
    }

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

/**
 * 统计页统一的小胶囊动作（生成/重试/重新生成）。
 * 视觉 32dp、热区 ≥48dp：调研 #12「芯片补 defaultMinSize(48dp)」的同一条规则，
 * 原来「查看」只有 18dp 高，手指根本点不准。
 */
@Composable
private fun MiniAction(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, fontSize = 12.sp, color = Primary, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier
                .background(PrimarySoft, RoundedCornerShape(999.dp))
                .padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun BarChart(points: List<TrendPoint>) {
    val max = (points.maxOfOrNull { it.expense } ?: 1.0).coerceAtLeast(1.0)
    // 数值/柱子/标签同列（weight 均分）：原来数值行 width(44) 与柱行 width(16) 各自 SpaceEvenly，
    // 首末列中心错位；周视图 7×44dp 也会超出卡片宽度被裁切
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        points.forEach { p ->
            Column(
                Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    // 金额必须显式 Locale.US：原来的 "¥%,.0f".format(...) 走系统区域，德语区会输出 1.234 这种错数；
                    // 不用 fmtAmount 是因为 11pt 在周视图约 40dp 窄列里放不下它的两位小数（会被裁成错数字），改短格式
                    when {
                        p.expense <= 0 -> "—"
                        p.expense >= 10_000 -> "¥" + String.format(java.util.Locale.US, "%.0fk", p.expense / 1000)
                        p.expense >= 1_000 -> "¥" + String.format(java.util.Locale.US, "%.1fk", p.expense / 1000)
                        else -> "¥" + String.format(java.util.Locale.US, "%,.0f", p.expense)
                    },
                    fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                    color = if (p.isCurrent) Primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier.fillMaxWidth().height(84.dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    // 空月不画小灰条（易被误读成「花了很少」），只留底部 —
                    if (p.expense > 0) {
                        val h = (4 + (p.expense / max * 70)).dp
                        Box(
                            Modifier.width(16.dp).height(h)
                                .background(if (p.isCurrent) Primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(5.dp))
                        )
                    } else {
                        Box(Modifier.width(16.dp).height(4.dp))
                    }
                }
                Text(
                    p.label, fontSize = 10.sp,
                    color = if (p.isCurrent) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline
                )
            }
        }
    }
}

/**
 * v1.29 预消费拦截卡（调研 §三 机会 6）：超支预提醒 + 本月还能花多少。
 *
 * 只讲两件事：照当前节奏月底大概花到哪、以及在预算里还剩多少可花。
 * 不做「预计你会失控」的判断——预测只是"保持当前速度"的外推，语气要克制，
 * 否则用户每次打开统计页都在被吓唬，最后关掉的不是超支而是这个 App。
 */
@Composable
private fun SandboxEntryCard(onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp)
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text("沙盘", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "如果……会怎样：裸辞、一笔大额、涨薪、砍订阅",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun SpendForecastCard(ym: YearMonth, spent: Double) {
    if (spent <= 0.0) return
    val budget = AppStore.budgets.total()
    val r = androidx.compose.runtime.remember(ym, spent, budget) {
        SpendForecast.of(ym, spent, budget)
    }
    val warn = r.shouldWarn
    val tint = if (warn) Red else Green
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp)
            .background(
                MaterialTheme.colorScheme.surface,
                RoundedCornerShape(16.dp)
            )
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "预消费提醒", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            Text(
                if (r.budget > 0) "预算 ¥${fmtAmount(r.budget)}" else "未设总预算",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            SpendForecast.line(r),
            fontSize = 14.sp, fontWeight = FontWeight.Medium,
            color = if (warn) tint else MaterialTheme.colorScheme.onSurface
        )
        if (r.budget > 0) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("本月还能花", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "¥" + fmtAmount(r.remain.coerceAtLeast(0.0)),
                        fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                        color = if (r.remain <= 0) Red else MaterialTheme.colorScheme.onSurface
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text("日均可用（剩 ${r.daysLeft} 天）", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "¥" + fmtAmount(r.dailyAllow),
                        fontSize = 17.sp, fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
