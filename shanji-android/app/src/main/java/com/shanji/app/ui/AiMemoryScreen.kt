package com.shanji.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.shanji.app.ui.common.IosAlert
import com.shanji.app.ui.common.IosBackTitle
import com.shanji.app.ui.common.IosFormSheetOverlay
import com.shanji.app.ui.common.IosGroup
import com.shanji.app.ui.common.IosSectionHeader
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AppStore
import com.shanji.app.data.CatRule
import com.shanji.app.data.Categories
import com.shanji.app.data.CategoryLearner
import com.shanji.app.data.SuggestionStore
import com.shanji.app.data.db.AiSuggestionEntity
import com.shanji.app.data.db.ToolCallEntity
import com.shanji.app.data.net.AiToolAuditRow
import com.shanji.app.data.fmtAmount
import com.shanji.app.ui.common.ChipFlow
import com.shanji.app.ui.common.EmptyState
import com.shanji.app.ui.common.PillChip
import com.shanji.app.ui.theme.Amber
import com.shanji.app.ui.theme.Green
import com.shanji.app.ui.theme.Primary
import com.shanji.app.ui.theme.Red
import kotlin.math.roundToInt

/**
 * AI 记忆（T-3）：用户教过的分类规则，以及 AI 建议的采纳留痕（N3）。
 *
 * 两段内容其实是同一件事的两面：
 * 1. 「我教过它什么」——规则库是用户说了算，改分类/暂停/删除都必须在这里可见可控，
 *    否则"AI 会用你没同意的规则"这件事就无从发现；
 * 2. 「AI 建议留痕」——每次保存记下 AI 猜的分类与用户最终选的分类，让"准不准"可验证。
 *
 * 数据全在本机（SharedPreferences + Room），本页不做任何网络请求。
 */

/**
 * v1.39：规则的稳定 key。CatRule 没有 id（它不是 Room 实体），
 * 只能用「判定条件」当身份：同一条规则的条件唯一，删/改中间一条后其余行不会错位。
 */
private fun catRuleKey(r: CatRule): String =
    "${r.m}|${r.c}|${r.acc}|${r.aLo}|${r.aHi}|${r.hLo}|${r.hHi}"

@Composable
fun AiMemoryScreen(onBack: () -> Unit) {
    val context = LocalContext.current

    // 规则是 SharedPreferences 同步读、量也小（最多 300 条）；操作后手动 reload，
    // 保证"改一次、删一条，下一次记账立刻生效"在界面上当场可见。
    var rules by remember { mutableStateOf(CategoryLearner.list(context)) }
    fun reload() {
        rules = CategoryLearner.list(context)
    }

    // AI 建议留痕：本月 (总数, 采纳数) 与最近 20 条。读库在 IO 线程（SuggestionStore 内部切线程）。
    var monthStat by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    // v1.27.3：方向准确率单列（分母只含 AI 给过方向的保存）
    var dirStat by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var recent by remember { mutableStateOf<List<AiSuggestionEntity>>(emptyList()) }
    // v1.25 地基 D：工具调用审计记录（最近 20 条）
    var toolLog by remember { mutableStateOf<List<ToolCallEntity>>(emptyList()) }
    // v1.29：服务端读类工具审计（客户端拿不到这批调用，由服务端落库后回查）
    var serverLog by remember { mutableStateOf<List<AiToolAuditRow>>(emptyList()) }
    // v1.32 P2：工具健康度（写类工具的采纳率与开关状态）
    var toolHealth by remember { mutableStateOf<List<com.shanji.app.data.ToolHealth.Stat>>(emptyList()) }
    // 开关状态存在 SharedPreferences 里，不在 Compose 状态树中；用版本号强制行重组
    var healthRevision by remember { mutableStateOf(0) }
    // v1.33：外部 MCP 工具健康度（服务端熔断，客户端只读展示 + 恢复）
    var externalHealth by remember {
        mutableStateOf<com.shanji.app.data.ToolHealth.ExternalHealth?>(null)
    }
    /** 正在恢复的外部工具名（按钮置灰用，避免连点） */
    var resetting by remember { mutableStateOf<String?>(null) }

    // v1.22：AI 权限分级（auto/suggest/preview/disabled），默认 suggest（每次确认）
    var permPolicy by remember {
        mutableStateOf(
            context.getSharedPreferences("shanji_prefs", android.content.Context.MODE_PRIVATE)
                .getString("ai_perm_policy", "suggest") ?: "suggest"
        )
    }
    LaunchedEffect(Unit) {
        monthStat = SuggestionStore.monthStats(context)
        dirStat = SuggestionStore.directionStats(context)
        recent = SuggestionStore.recent(context, 20)
        toolLog = withContext(Dispatchers.IO) {
            runCatching { com.shanji.app.data.db.AppDatabase.getInstance(context).toolCallDao().recent(20) }.getOrDefault(emptyList())
        }
        serverLog = com.shanji.app.data.AiClient.toolAudit(context, 20)
        // 进页面时先跑一次自动评估：样本够、采纳率低的工具直接关掉（模型下一轮就看不到）
        com.shanji.app.data.ToolHealth.refresh(context)
        toolHealth = com.shanji.app.data.ToolHealth.stats(context)
        // v1.33：外部工具健康度要联网问服务端（客户端看不到外部工具的调用），失败保持 null 不显示
        externalHealth = com.shanji.app.data.ToolHealth.external(context)
    }

    // v1.22 Agent 待办：所有 userDecision = pending 的工具调用（跨会话，不再只是对话里的逐笔弹窗）
    var todoList by remember { mutableStateOf<List<ToolCallEntity>>(emptyList()) }
    val scope = rememberCoroutineScope()

    fun reloadHealth() {
        scope.launch {
            com.shanji.app.data.ToolHealth.refresh(context)
            toolHealth = com.shanji.app.data.ToolHealth.stats(context)
            externalHealth = com.shanji.app.data.ToolHealth.external(context)
            healthRevision++ // prefs 变化不在 state 里，必须显式触发
        }
    }

    fun reloadTodo() {
        scope.launch(Dispatchers.IO) {
            todoList = runCatching {
                com.shanji.app.data.db.AppDatabase.getInstance(context).toolCallDao().recentPending(50)
            }.getOrDefault(emptyList())
            // v1.22：采纳/驳回后同一份记录也要刷新（否则工具调用记录段还停在旧的 pending）
            toolLog = runCatching {
                com.shanji.app.data.db.AppDatabase.getInstance(context).toolCallDao().recent(20)
            }.getOrDefault(emptyList())
        }
    }

    LaunchedEffect(Unit) { reloadTodo() }

    /** execArgs 是 JSON 文本，取一个字段（取不到给空串） */
    fun argOf(raw: String, key: String): String = runCatching {
        (Json.parseToJsonElement(raw) as JsonObject)[key]?.let { (it as? JsonPrimitive)?.content }
    }.getOrNull().orEmpty()

    /** B-3：把一条「改分类」动作记成 source=chat 的建议留痕（对话产物，单条与批量都要记） */
    fun recordChatSuggestion(t: ToolCallEntity) {
        if (t.toolName != "update_tx") return
        val newCat = argOf(t.execArgs, "category")
        val txId = argOf(t.execArgs, "id")
        if (newCat.isBlank()) return
        val tx = AppStore.store.txs.firstOrNull { it.id == txId }
        SuggestionStore.recordAsync(
            context, tx?.merchant ?: "", tx?.amount ?: 0.0,
            newCat, newCat, source = "chat", txId = txId // 采纳即「建议 == 最终」，accepted 由此自动为 true
        )
    }


    /**
     * 采纳一条待办：真正落库（改账 / 删账），再回填「用户决定」。
     * add_tx 这类需要用户填表的动作不在这里执行 —— 留给记账页，避免静默写库。
     *
     * v1.39：落库必须带 [onDone]，只有数据层真的 `applied == true` 才记 accepted。
     * 原来 `AppStore.store.update/remove` 是 fire-and-forget，函数一返回就 decide("accepted")：
     * 锁定月会被数据层拦下（月结保护）却照样标了采纳 —— 审计与实际状态相反，
     * 而「采纳率」还会被这份假数据污染（工具被错误地自动关闭）。
     */
    fun accept(t: ToolCallEntity) {
        scope.launch {
            // 数据层的 onDone 回调切到 Main 线程，用 CompletableDeferred 把结果等回本协程
            val applied = kotlinx.coroutines.CompletableDeferred<Boolean>()
            when (t.toolName) {
                "update_tx" -> {
                    val id = argOf(t.execArgs, "id")
                    val old = AppStore.store.txs.firstOrNull { it.id == id }
                    if (old == null) {
                        // 目标账单已不在库里（被删/同步墓碑）：不能什么都不做还标采纳
                        applied.complete(false)
                    } else {
                        // G11：分类入参先归一化，中文 label 或未知值不直接写进库
                        val cat = com.shanji.app.data.normalizeCatKey(argOf(t.execArgs, "category"))
                        val amt = argOf(t.execArgs, "amount").toDoubleOrNull()
                        val merch = argOf(t.execArgs, "merchant")
                        AppStore.store.update(
                            old.copy(
                                category = cat ?: old.category,
                                amount = amt ?: old.amount,
                                merchant = if (merch.isBlank()) old.merchant else merch
                            )
                        ) { ok -> applied.complete(ok) }
                    }
                }
                "delete_tx" -> AppStore.store.remove(argOf(t.execArgs, "id")) { ok ->
                    applied.complete(ok)
                }
                // 其他类（add_tx 交给记账页）没有本地落库这一步，采纳即视为已应用
                else -> applied.complete(true)
            }
            // 回调可能因磁盘/锁异常不来，超时兜底不能把待办永久挂住
            val ok = kotlinx.coroutines.withTimeoutOrNull(10_000L) { applied.await() } ?: false
            withContext(Dispatchers.IO) {
                runCatching {
                    val dao = com.shanji.app.data.db.AppDatabase.getInstance(context).toolCallDao()
                    if (ok) {
                        recordChatSuggestion(t)
                        dao.decide(t.id, "accepted")
                    } else {
                        // D4/N2：被月结拦下要如实记 rejected，界面上也要看得见
                        dao.decide(t.id, "rejected")
                    }
                }
            }
            reloadTodo()
            if (!ok) android.widget.Toast.makeText(
                context,
                "该月已结账或这笔账单已不存在，这条待办没有执行",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun reject(t: ToolCallEntity) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                com.shanji.app.data.db.AppDatabase.getInstance(context).toolCallDao().decide(t.id, "rejected")
            }
            reloadTodo()
        }
    }

    /**
     * 落库一条待办（改账/删账）；add_tx 等留给记账页，避免静默写库。
     *
     * v1.39：改成挂起 + 返回**真实**结果。原来 fire-and-forget，全部采纳时不管数据层有没有
     * 拦下都照样 decide("accepted")——锁定月的待办会被记成「用户已采纳」。分类入参统一过
     * [com.shanji.app.data.normalizeCatKey]（G11：中文 label / 未知 key 不写库）。
     */
    suspend fun applyTool(t: ToolCallEntity): Boolean = when (t.toolName) {
        "update_tx" -> {
            val id = argOf(t.execArgs, "id")
            val old = AppStore.store.txs.firstOrNull { it.id == id } ?: return false
            val cat = com.shanji.app.data.normalizeCatKey(argOf(t.execArgs, "category"))
            val amt = argOf(t.execArgs, "amount").toDoubleOrNull()
            val merch = argOf(t.execArgs, "merchant")
            val applied = kotlinx.coroutines.CompletableDeferred<Boolean>()
            AppStore.store.update(
                old.copy(
                    category = cat ?: old.category,
                    amount = amt ?: old.amount,
                    merchant = if (merch.isBlank()) old.merchant else merch
                )
            ) { ok -> applied.complete(ok) }
            kotlinx.coroutines.withTimeoutOrNull(10_000L) { applied.await() } ?: false
        }
        "delete_tx" -> {
            val applied = kotlinx.coroutines.CompletableDeferred<Boolean>()
            AppStore.store.remove(argOf(t.execArgs, "id")) { ok -> applied.complete(ok) }
            kotlinx.coroutines.withTimeoutOrNull(10_000L) { applied.await() } ?: false
        }
        else -> true // 其他类待办没有本地落库这一步
    }

    /** v1.22：全部采纳（只对当前清单逐条落库，不静默跳过失败项） */
    fun acceptAll() {
        val items = todoList
        scope.launch {
            items.forEach { t ->
                // v1.39：按每一笔的真实落库结果记审计（被月结拦下的记 rejected，不能算采纳）
                val ok = runCatching { applyTool(t) }.getOrDefault(false)
                runCatching {
                    val dao = com.shanji.app.data.db.AppDatabase.getInstance(context).toolCallDao()
                    if (ok) {
                        recordChatSuggestion(t)
                        dao.decide(t.id, "accepted")
                    } else {
                        dao.decide(t.id, "rejected")
                    }
                }
            }
            reloadTodo()
        }
    }

    /** v1.22：全部驳回（只改 userDecision，不动账本） */
    fun rejectAll() {
        val items = todoList
        scope.launch(Dispatchers.IO) {
            items.forEach {
                runCatching {
                    com.shanji.app.data.db.AppDatabase.getInstance(context)
                        .toolCallDao().decide(it.id, "rejected")
                }
            }
            reloadTodo()
        }
    }

    // 弹窗目标用"整条规则"占位：规则没有独立 id，CategoryLearner 的 API 就是按条件全等定位。
    var reclassifyTarget by remember { mutableStateOf<CatRule?>(null) }
    var deleteTarget by remember { mutableStateOf<CatRule?>(null) }

    LazyColumn(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 20.dp)
    ) {
        item { IosBackTitle("AI 记忆", onBack) }

        item { SectionTitle("我教过它什么") }

        if (rules.isEmpty()) {
            item {
                EmptyState(
                    title = "还没教过它任何规则",
                    hint = "下次记账改一次分类就会记住"
                )
            }
        } else {
            // v1.39：补稳定 key。CatRule 没有 id，用「判定条件」当身份；用下标当 key 会在
            // 删掉中间一条后按位置复用行状态，暂停/删除可能落到相邻的那条规则上。
            items(rules, key = { catRuleKey(it) }) { rule ->
                RuleCard(
                    rule = rule,
                    onReclassify = { reclassifyTarget = rule },
                    onTogglePause = {
                        // 暂停只是"这次别用它"，规则本身保留，随时可恢复
                        CategoryLearner.setPaused(context, rule, !rule.paused)
                        reload()
                    },
                    onDelete = { deleteTarget = rule }
                )
            }
        }

        item { SectionTitle("AI 建议留痕") }

        item {
            val stat = monthStat
            when {
                stat == null -> Unit   // 首次读库中：不闪"本月还没有"的假空态
                stat.first == 0 -> Text(
                    "本月还没有 AI 建议记录",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                else -> {
                    val (total, accepted) = stat
                    val pct = (accepted * 100.0 / total).roundToInt()
                    Text(
                        "本月 AI 建议 $total 条 · 采纳 $accepted 条（$pct%）",
                        fontSize = 13.sp, fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // v1.27.3：方向准确率单独一行 —— 方向判错会让整月收支反向，比分类错严重，不能被分类率掩盖
        dirStat?.let { ds ->
            if (ds.first > 0) {
                item {
                    val (dt, da) = ds
                    val dp = (da * 100.0 / dt).roundToInt()
                    Text(
                        "收支方向：AI 判过 $dt 条 · 判对 $da 条（$dp%）",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }

        if (recent.isNotEmpty()) {
            item {
                Text(
                    "最近记录",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp, bottom = 6.dp)
                )
            }
            // v1.39：留痕行的库主键即身份，补 key 后列表内容变化不会错位复用
            items(recent, key = { it.id }) { s -> SuggestionRow(s) }
        }

        // v1.32 P2：工具健康度。这不是"看板数字"——样本够且采纳率 <70% 的工具，
        // 下一轮请求真的不再下发给模型；用户在这里可以手动恢复/关闭。
        item { SectionTitle("工具健康度") }
        item {
            Text(
                "按采纳率（同意 ÷ 已决定）自动开合：样本 ≥ ${com.shanji.app.data.ToolHealth.MIN_SAMPLE} 且 " +
                    "采纳率 < ${com.shanji.app.data.ToolHealth.THRESHOLD}% → 下一轮不再下发给模型；" +
                    "关闭之后的新样本 ≥ ${com.shanji.app.data.ToolHealth.RESTORE_SAMPLE} 次且采纳率回升到 " +
                    "${com.shanji.app.data.ToolHealth.RESTORE_THRESHOLD}% → 自动重新打开（两个方向都只看新样本，" +
                    "所以不会来回抖）。手动关闭的永不自动开。" +
                    // v1.39：自动关闭满 7 天也会自动解除——关了就不发 schema，永远攒不到新样本，
                    // 否则「样本回升才恢复」在自动关闭这条路上根本不可能成立。
                    "自动关闭满 7 天自动解除（重新下发、重新积累样本）。",
                fontSize = 11.sp, lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }
        // v1.39：工具名即身份（每种工具一行），补 key 让开关行状态不随位置漂移
        items(toolHealth, key = { it.name }) { s ->
            val disabled = remember(s, healthRevision) {
                com.shanji.app.data.ToolHealth.disabled(context).contains(s.name)
            }
            val auto = remember(s, healthRevision) {
                com.shanji.app.data.ToolHealth.isAutoDisabled(context, s.name)
            }
            // 手动恢复后处于观察期（还没回归自动评估）
            val observing = remember(s, healthRevision, disabled) {
                !disabled && com.shanji.app.data.ToolHealth.restoredAt(context, s.name) > 0
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s.label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(
                        when {
                            s.total == 0 -> "还没有调用样本"
                            s.lowSample -> "样本 ${s.sample}/${com.shanji.app.data.ToolHealth.MIN_SAMPLE} 次，暂不评估"
                            else -> "采纳率 ${s.rate}%（${s.accepted}/${s.sample} 次已决定）"
                        },
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (disabled) {
                        Text(
                            if (auto) "已按采纳率自动关闭" else "已手动关闭",
                            fontSize = 11.sp, color = Red
                        )
                    } else if (observing) {
                        // 手动恢复不是永久放行：观察期合格后回归自动评估（v1.33）
                        Text(
                            "观察期：再 ${com.shanji.app.data.ToolHealth.RESTORE_SAMPLE} 次决定合格即回归自动评估",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(onClick = {
                    com.shanji.app.data.ToolHealth.setEnabled(context, s.name, disabled)
                    reloadHealth()
                }) {
                    Text(if (disabled) "恢复" else "关闭", fontSize = 12.sp)
                }
            }
        }

        // v1.33：外部 MCP 工具的健康度。外部工具在服务端执行（客户端看不到调用），
        // 所以"采纳率"不适用——用成功率熔断，这里只负责展示与手动恢复。
        item { SectionTitle("外部 MCP 工具") }
        item {
            val win = externalHealth?.windowDays ?: 30
            val minCalls = externalHealth?.minCalls ?: 5
            val minRate = externalHealth?.minRate ?: 60
            Text(
                "外部工具由服务端自动执行，没有「同意/拒绝」这一拍，因此按成功率熔断：" +
                    "近 $win 天调用 ≥ $minCalls 次且成功率 < $minRate% 时，服务端不再把它下发给模型。" +
                    "熔断后按 1/2/4/8/16/24 小时冷却自动重试，也可手动恢复；恢复后从当前时间重新统计。",
                fontSize = 11.sp, lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }
        val extTools = externalHealth?.tools.orEmpty()
        if (extTools.isEmpty()) {
            item {
                Text(
                    "还没有可统计的外部工具：先在「MCP 接入」里登记外部服务，且该服务的工具要声明只读" +
                        "（readOnlyHint）或把上游标为只读，才会交给 AI 调用。",
                    fontSize = 11.sp, lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
        } else {
            // v1.39：外部工具按名字唯一（服务端聚合口径），补 key 让「恢复中…」状态跟行不跟位置
            items(extTools, key = { it.name }) { t ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        // 工具名是 mcp_<上游6位>_<原名>，原文展示便于和 MCP 管理页对上
                        Text(t.name, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Text(
                            if (t.calls == 0) "还没有调用" else "成功率 ${t.rate}%（${t.ok}/${t.calls} 次成功）",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (t.tripped) {
                            val retry = if (t.autoRestoreAt > 0) {
                                " · 将于 " + java.time.Instant.ofEpochMilli(t.autoRestoreAt)
                                    .atZone(java.time.ZoneId.systemDefault())
                                    .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm")) +
                                    " 自动重试"
                            } else ""
                            Text("已熔断 · 成功率过低，当前不再下发给模型$retry", fontSize = 11.sp, color = Red)
                            if (t.tripCount > 1) {
                                Text(
                                    "连续第 ${t.tripCount} 次熔断：重试间隔逐次拉长，最长 24 小时",
                                    fontSize = 10.sp, lineHeight = 14.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else if (t.autoRestored) {
                            Text("已自动恢复 · 从此刻重新统计（冷却期结束）", fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else if (t.calls >= 0 && t.resetAt > 0) {
                            Text("已恢复 · 从恢复时刻重新统计", fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (t.tripped) {
                        TextButton(
                            enabled = resetting == null,
                            onClick = {
                                resetting = t.name
                                scope.launch {
                                    val ok = com.shanji.app.data.ToolHealth.resetExternal(context, t.name)
                                    android.widget.Toast.makeText(
                                        context,
                                        if (ok) "已恢复该外部工具" else "恢复失败，检查登录与网络",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                    reloadHealth()
                                    resetting = null
                                }
                            }
                        ) { Text(if (resetting == t.name) "恢复中…" else "恢复", fontSize = 12.sp) }
                    }
                }
            }
        }

        item { SectionTitle("AI 权限") }
        item {
            Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Text(
                    "写类动作按此策略执行：自动=直接落库并留撤销、建议=每次弹确认、预览=只看不执行、关闭=不执行",
                    fontSize = 11.sp, lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("auto" to "自动", "suggest" to "建议", "preview" to "预览", "disabled" to "关闭").forEach { (k, label) ->
                        TextButton(onClick = {
                            permPolicy = k
                            context.getSharedPreferences("shanji_prefs", android.content.Context.MODE_PRIVATE)
                                .edit().putString("ai_perm_policy", k).apply()
                        }) {
                            Text(
                                label,
                                fontSize = 12.sp,
                                color = if (permPolicy == k) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        item {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionTitle("Agent 待办")
                if (todoList.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { rejectAll() }) {
                            Text("全部驳回", fontSize = 13.sp, color = Red)
                        }
                        TextButton(onClick = { acceptAll() }) {
                            Text("全部采纳", fontSize = 13.sp, color = Green)
                        }
                    }
                }
            }
        }
        if (todoList.isEmpty()) {
            item {
                EmptyState(
                    title = "没有待办",
                    hint = "AI 起草的改账/删账会出现在这里"
                )
            }
        } else {
            // v1.39：待办行有可交互状态（采纳/驳回），key 必须用库主键 ToolCallEntity.id：
            // 用下标时删掉中间一条 → 后续行按位置复用状态，用户点「采纳」可能采纳到上一条。
            items(todoList, key = { it.id }) { t -> TodoRow(t, onAccept = { accept(t) }, onReject = { reject(t) }) }
        }

        item { SectionTitle("工具调用记录") }
        if (toolLog.isEmpty()) {
            item {
                EmptyState(
                    title = "还没有工具调用记录",
                    hint = "AI 查账/记账时会自动记下"
                )
            }
        } else {
            // v1.39：审计记录同样用库主键 id 做 key，刷新时新增/删除行不会让旧行内容串位
            items(toolLog, key = { it.id }) { t -> ToolCallRow(t) }
        }

        // v1.29：读类工具在服务端直跑，客户端看不到——服务端落库后在这里回查，
        // 加上上面「工具调用记录」（写类，回客户端执行），才是完整的 100% 可追溯。
        item { SectionTitle("服务端替你跑的查询") }
        if (serverLog.isEmpty()) {
            item {
                EmptyState(
                    title = "还没有服务端查询记录",
                    hint = "AI 查账时读类工具在服务端直跑，会记在这里"
                )
            }
        } else {
            // v1.39：id 是服务端审计表主键（AiController.ToolAuditRow 取 e.getId()），逐行唯一
            items(serverLog, key = { it.id }) { r -> ServerToolRow(r) }
        }
    }

    // ---------------- 改分类弹窗（按需求只列支出分类集 Categories.forType("expense")） ----------------
    reclassifyTarget?.let { rule ->
        var picked by remember(rule) { mutableStateOf(rule.c) }
        IosFormSheetOverlay(
            title = "改分类",
            onDismiss = { reclassifyTarget = null },
            trailingText = "保存",
            onTrailing = {
                CategoryLearner.reclassify(context, rule, picked)
                reclassifyTarget = null
                reload()
            }
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                IosSectionHeader("${rule.m} → ${catLabel(rule.c)}")
                IosGroup {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        ChipFlow {
                            Categories.forType("expense").forEach { c ->
                                PillChip(c.label, picked == c.key) { picked = c.key }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // ---------------- 删除二次确认 ----------------
    deleteTarget?.let { rule ->
        IosAlert(
            title = "删除这条规则？",
            message = "${rule.m} → ${catLabel(rule.c)}",
            confirmText = "删除",
            destructive = true,
            onConfirm = {
                CategoryLearner.delete(context, rule)
                deleteTarget = null
                reload()
            },
            onDismiss = { deleteTarget = null }
        )
    }
}

/** 区块标题：统一上间距，避免每个 item 各写一套 padding。 */
@Composable
private fun SectionTitle(text: String) {
    Text(
        text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 18.dp, bottom = 8.dp)
    )
}

/**
 * 一条学到的规则：商户 + 分类、条件、命中次数、三个动作。
 * 条件只展示"真正收窄过"的维度——全宽金额区间（999999）等于没条件，写出来只会误导用户。
 */
@Composable
private fun RuleCard(
    rule: CatRule,
    onReclassify: () -> Unit,
    onTogglePause: () -> Unit,
    onDelete: () -> Unit
) {
    val conditions = buildList {
        if (rule.aHi < 999999.0) {
            add("¥${fmtAmount(rule.aLo)}-${fmtAmount(rule.aHi)}")
        }
        if (rule.hHi - rule.hLo <= 8) {
            add("${rule.hLo}-${rule.hHi}点")
        }
        if (rule.acc.isNotEmpty()) {
            AppStore.accounts.list.find { it.id == rule.acc }?.name?.let { add(it) }
        }
        add("命中 ${rule.n} 次")
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        // 已暂停的规则整行压暗：一眼能看出"这条现在不参与预测"
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
            .alpha(if (rule.paused) 0.55f else 1f)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${rule.m} → ${catLabel(rule.c)}",
                    fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                if (rule.paused) {
                    Text("已暂停", fontSize = 11.sp, color = Amber)
                }
            }
            Spacer(Modifier.height(5.dp))
            Text(
                conditions.joinToString(" · "),
                fontSize = 12.sp, lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                RuleAction("改分类", Primary, onReclassify)
                RuleAction(
                    if (rule.paused) "恢复" else "暂停",
                    MaterialTheme.colorScheme.onSurfaceVariant,
                    onTogglePause
                )
                RuleAction("删除", Red, onDelete)
            }
        }
    }
}

/** 规则卡上的小动作：视觉是文字按钮，触控高度补到 48dp。 */
@Composable
private fun RuleAction(label: String, color: Color, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
    ) {
        Text(label, fontSize = 13.sp, color = color)
    }
}

/** AI 建议留痕的一行：时间 + 商户金额 + AI 猜的/用户最终选的 + 是否采纳。 */
@Composable
private fun SuggestionRow(s: AiSuggestionEntity) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                "${fmtSuggestionTime(s.at)} · ${s.merchant} ¥${fmtAmount(s.amount)}",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            if (s.accepted) {
                Text(
                    "AI 说「${catLabel(s.suggested)}」· 已采纳",
                    fontSize = 13.sp, lineHeight = 18.sp, color = Green
                )
            } else {
                Text(
                    "AI 说「${catLabel(s.suggested)}」→ 你改成「${catLabel(s.finalValue)}」· 未采纳",
                    fontSize = 13.sp, lineHeight = 18.sp
                )
            }
        }
    }
}

/**
 * 分类 key → 展示名。
 * Categories.of() 对未知 key 会兜底成「其他」（key=other），所以用它反查后要再对一次 key：
 * 规则里可能存着已经下线的分类，这时诚实显示 key 本身，而不是伪装成「其他」。
 */
/** v1.22：待办的置信度（按参数齐备性推断，不引入新字段、不迁移） */
private fun confidenceOf(t: com.shanji.app.data.db.ToolCallEntity): String = when (t.toolName) {
    "update_tx", "delete_tx" -> if (jsonField(t.execArgs, "id").isNotBlank()) "高" else "低"
    "add_tx" -> if (jsonField(t.execArgs, "amount").isNotBlank()) "中" else "低"
    else -> "—"
}

/** v1.22：影响哪个月的统计（update_tx/delete_tx 取账单时间月；add_tx 取参数 month） */
private fun affectedMonthOf(t: com.shanji.app.data.db.ToolCallEntity): String? {
    val id = jsonField(t.execArgs, "id")
    if (id.isBlank()) return jsonField(t.execArgs, "month").ifBlank { null }
    val tx = runCatching { AppStore.store.txs.firstOrNull { it.id == id } }.getOrNull() ?: return null
    return runCatching {
        val d = java.time.Instant.ofEpochMilli(tx.ts).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        "%04d-%02d".format(d.year, d.monthValue)
    }.getOrNull()
}

private fun jsonField(raw: String, key: String): String = runCatching {
    (Json.parseToJsonElement(raw) as JsonObject)[key]?.let { (it as? JsonPrimitive)?.content }
}.getOrNull().orEmpty()

/** v1.22 Agent 待办的一行：时间 + 工具名 + 变更摘要 + 驳回/采纳。 */
@Composable
private fun TodoRow(t: ToolCallEntity, onAccept: () -> Unit, onReject: () -> Unit) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 4.dp)) {
            Text(
                "${fmtSuggestionTime(t.at)} · ${t.toolName}",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Text(t.resultSummary, fontSize = 13.sp, lineHeight = 18.sp)
            // v1.22：置信度 + 影响月份
            val meta = buildList {
                add("置信度 ${confidenceOf(t)}")
                affectedMonthOf(t)?.let { add("影响 $it") }
            }.joinToString(" · ")
            Text(meta, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onReject) { Text("驳回", fontSize = 13.sp, color = Red) }
                TextButton(onClick = onAccept) { Text("采纳", fontSize = 13.sp, color = Green) }
            }
        }
    }
}

/** v1.22 工具调用记录的一行：时间 + 工具名 + 结果摘要 + 用户决定。 */
@Composable
private fun ToolCallRow(t: ToolCallEntity) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                "${fmtSuggestionTime(t.at)} · ${t.toolName}",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Text(t.resultSummary, fontSize = 13.sp, lineHeight = 18.sp)
            when (t.userDecision) {
                "pending" -> Text("待确认", fontSize = 12.sp, color = Amber)
                "rejected" -> Text("已取消", fontSize = 12.sp, color = Red)
                "accepted" -> Text("已采纳", fontSize = 12.sp, color = Green)
                // v1.29：用户撤销了这次执行（撤销路径也要在审计里留痕）
                "undone" -> Text("已撤销", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun catLabel(key: String): String {
    val cat = Categories.of(key)
    return if (cat.key == key) cat.label else key
}

/** 毫秒时间戳 → 本地「MM-dd HH:mm」（留痕只看最近，不需要年份）。 */
private fun fmtSuggestionTime(ms: Long): String = java.time.Instant.ofEpochMilli(ms)
    .atZone(java.time.ZoneId.systemDefault())
    .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"))

/**
 * v1.29：服务端读类工具审计的一行。
 *
 * 只展示「什么时候、用什么工具、带了什么参数、拿回多少字」——
 * 审计要的是可追溯，不是把查询结果再存一份（那等于把账单抄到服务端日志里）。
 */
@Composable
private fun ServerToolRow(r: AiToolAuditRow) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                "${fmtSuggestionTime(r.at)} · ${r.tool}",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (r.args.isBlank() || r.args == "{}") "参数：无" else "参数：${r.args.take(120)}",
                fontSize = 12.sp, lineHeight = 17.sp
            )
            Text(
                "返回 ${r.resultLen} 字",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
