package com.shanji.app.ui

import com.shanji.app.data.Ledgers

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import com.shanji.app.ui.common.IosBackTitle
import com.shanji.app.ui.common.IosDivider
import com.shanji.app.ui.common.IosFormSheetOverlay
import com.shanji.app.ui.common.IosGroup
import com.shanji.app.ui.common.IosNumberRow
import com.shanji.app.ui.common.IosRow
import com.shanji.app.ui.common.IosSectionHeader
import com.shanji.app.ui.common.IosTextFieldRow
import com.shanji.app.ui.common.IosToggle
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AppStore
import com.shanji.app.data.Categories
import com.shanji.app.data.Recurring
import com.shanji.app.data.ScanResult
import com.shanji.app.data.SubscriptionDetector
import com.shanji.app.data.alignCategoryToType
import com.shanji.app.data.fmtAmount
import com.shanji.app.data.fmtInput
import com.shanji.app.data.parseInputMoney
import com.shanji.app.ui.common.AiFailBanner
import com.shanji.app.ui.common.PillChip
import com.shanji.app.ui.theme.Green
import com.shanji.app.ui.theme.Primary
import com.shanji.app.ui.theme.Red
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 固定支出（F23 合并页）：周期记账与订阅一张表管理，卡片 tag 区分
 * 「自动记账」（到日子自动生成账单）与「到期提醒」（只提醒不扣款）。
 * AI 识别（F7）：账单摘要交服务端 AI 语义判断，失败降级本地规则。
 */
@Composable
fun RecurringScreen(onBack: () -> Unit) {
    val store = AppStore.recurring
    val rules = store.list
    var editing by remember { mutableStateOf<Recurring?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    // U8：删除固定支出/订阅先确认，误触不再直接丢规则
    var confirmDelRec by remember { mutableStateOf<Recurring?>(null) }

    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var detecting by remember { mutableStateOf(false) }
    var scan by remember { mutableStateOf<ScanResult?>(null) }
    var existingCount by remember { mutableStateOf(0) }   // 扫描时已有的固定支出数（空结果文案用）
    var showDetect by remember { mutableStateOf(false) }

    // AI 识别入口：按钮点击与失败横幅的「重试」共用同一条扫描链路，避免两处逻辑跑偏
    val startScan: () -> Unit = {
        if (!detecting) {
            detecting = true
            val existing = store.list.map { it.merchant }
            existingCount = existing.size
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    val txs = AppStore.store.txs
                    if (Ledgers.offline) {
                        ScanResult(
                            SubscriptionDetector.detect(txs, existing),
                            usedAi = false,
                            error = if (txs.none { it.type == "expense" }) "没有可分析的账单" else null
                        )
                    } else SubscriptionDetector.scan(ctx, txs, existing, AppStore.accounts.defaultId())
                }
                scan = result
                detecting = false
                showDetect = true
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        IosBackTitle("固定支出", onBack)

        // v1.34：固定支出/订阅改过但还没同步时，先标明数字口径
        PendingSyncHint(PendingSyncKind.FIXED)

        // v1.26 订阅体检：年费 / 疑似不用 / 涨价（纯本地规则；只给结论，不代劳取消）
        run {
            val insights = com.shanji.app.data.SubscriptionCheck.all(rules, AppStore.store.txs)
            if (insights.isNotEmpty()) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("订阅体检", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "年费合计 ¥${fmtAmount(com.shanji.app.data.SubscriptionCheck.totalYearly(rules))}",
                            fontSize = 20.sp, fontWeight = FontWeight.SemiBold
                        )
                        val unused = insights.filter { it.suspectedUnused }
                        val hiked = insights.filter { it.priceHike }
                        Spacer(Modifier.height(6.dp))
                        if (unused.isEmpty() && hiked.isEmpty()) {
                            Text(
                                "近 90 天都有消费，暂时没有可疑项",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Text(
                                "疑似不用 ${unused.size} 个 · 涨价 ${hiked.size} 个",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            (unused + hiked).distinctBy { it.rule.id }.forEach { s ->
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "· ${s.rule.merchant} ¥${fmtAmount(s.rule.amount)}" +
                                        (if (s.suspectedUnused) "（近 90 天没消费）" else "") +
                                        (if (s.priceHike) "（最近扣得比登记的贵）" else ""),
                                    fontSize = 12.sp, lineHeight = 17.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        if (rules.isEmpty()) {
            Text("还没有固定支出", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
        }

        // G10：老版订阅扣款日曾被截断到 28 号，迁入后提示用户核对一次（点「知道了」不再出现）
        var showDayHint by remember {
            mutableStateOf(
                ctx.getSharedPreferences(com.shanji.app.data.Ledgers.key(ctx, "shanji_flags"), android.content.Context.MODE_PRIVATE)
                    .getBoolean("sub_day_check_hint", false)
            )
        }
        if (showDayHint) {
            Row(
                Modifier.fillMaxWidth()
                    .background(Primary.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "从旧版迁入的订阅，扣款日可能被压到 28 号，点开每条核对一下日期。",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 17.sp, modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "知道了", fontSize = 12.sp, color = Primary,
                    // U11+U14：全 App 最小的可点目标 → ≥48dp + 按钮语义
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                            showDayHint = false
                            ctx.getSharedPreferences(com.shanji.app.data.Ledgers.key(ctx, "shanji_flags"), android.content.Context.MODE_PRIVATE)
                                .edit().putBoolean("sub_day_check_hint", false).apply()
                        }
                        .padding(horizontal = 6.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
        }

        // UI 优化 #19（列表增删动效）：这里刻意没加 Modifier.animateItem()。
        // animateItem 只存在于 LazyItemScope（LazyColumn/LazyRow）里，本页是 verticalScroll 的普通
        // Column（v1.20 的 P0 修复要求保留滚动容器），没有 LazyList 就调不到那个 API；
        // 为了动效把整页改成 LazyColumn 又会牵动空态/提示条/按钮布局，收益不抵风险 → 先跳过。
        rules.forEach { r ->
            FixedCard(
                r = r,
                onEdit = { editing = r },
                onToggle = { store.setEnabled(r, it) }
            )
        }

        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(
                Modifier.weight(1f).clickable { showAdd = true }.padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("+ 新增", fontSize = 15.sp, color = Primary, fontWeight = FontWeight.Medium)
            }
            Row(
                Modifier.weight(1f).clickable(enabled = !detecting) { startScan() }.padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    when {
                        detecting -> "识别中…"
                        Ledgers.offline -> "本机识别订阅"
                        else -> "AI 识别订阅"
                    },
                    fontSize = 15.sp, color = Primary, fontWeight = FontWeight.Medium
                )
            }
        }
        Spacer(Modifier.height(60.dp))
    }

    // AI 识别结果确认（来源标注：AI / 本地规则；AI 失败会附原因）
    if (showDetect) {
        val result = scan
        val found = result?.items ?: emptyList()
        val noData = result?.error == "没有可分析的账单"
        IosFormSheetOverlay(
            title = when {
                found.isNotEmpty() -> "认出 ${found.size} 个订阅"
                result?.usedAi == true -> "没发现新的固定支出"
                noData -> "没有可分析的账单"
                Ledgers.offline -> "没发现新的固定支出"
                else -> "AI 不可用，已用本地规则识别"
            },
            onDismiss = { showDetect = false },
            trailingText = "全部添加",
            trailingEnabled = found.isNotEmpty(),
            onTrailing = {
                store.addAll(found)
                showDetect = false
            }
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                if (!Ledgers.offline && scan?.usedAi == false && !noData) {
                    AiFailBanner(
                        message = "AI 识别不可用，已改用本地规则",
                        onRetry = { startScan() }
                    )
                    Spacer(Modifier.height(8.dp))
                }
                if (found.isNotEmpty()) {
                    IosGroup {
                        found.forEachIndexed { i, f ->
                            IosRow(
                                f.merchant,
                                value = "¥${fmtAmount(f.amount)}" +
                                    if (f.cycle == "yearly") " / 年" else " / 月"
                            )
                            if (i < found.lastIndex) IosDivider()
                        }
                    }
                } else {
                    Text(
                        when {
                            noData -> "添加支出后再来看看"
                            Ledgers.offline -> "同一商户连续三个月有金额相近的支出时，这里会建议设为固定支出。"
                            else -> "没有新发现"
                        },
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, top = 8.dp)
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // 新增：先选类型（自动记账 / 到期提醒）
    if (showAdd) RecurringDialog(
        title = "新增固定支出",
        showKind = true,
        onConfirm = { type, amount, merchant, cat, day, cycle, dueMonth, autoRecord ->
            store.add(
                type, amount, merchant, cat, AppStore.accounts.defaultId(), day,
                cycle = cycle, dueMonth = dueMonth, autoRecord = autoRecord
            )
            showAdd = false
        },
        onDismiss = { showAdd = false }
    )

    // 编辑（点卡片）：类型与来源沿用原记录，可改可删
    editing?.let { r ->
        RecurringDialog(
            title = if (r.autoRecord) "编辑周期规则" else "编辑订阅",
            initial = r,
            showDelete = true,
            showCycle = !r.autoRecord,
            initialCycle = r.cycle,
            initialDueMonth = r.dueMonth,
            onConfirm = { _, amount, merchant, cat, day, cycle, dueMonth, _ ->
                store.update(
                    r.copy(
                        amount = amount, merchant = merchant, category = cat, dayOfMonth = day,
                        cycle = if (r.autoRecord) r.cycle else cycle,
                        dueMonth = if (r.autoRecord) r.dueMonth else if (cycle == "yearly") dueMonth else 0
                    )
                )
                editing = null
            },
            onDelete = { confirmDelRec = r; editing = null },
            onDismiss = { editing = null }
        )
    }

    // U8：删除固定支出二次确认
    confirmDelRec?.let { r ->
        ConfirmDeleteDialog(
            title = "删除「${r.merchant}」？",
            message = if (r.autoRecord)
                "不可恢复。删除后每月不再自动生成这笔账单。"
            else
                "不可恢复。删除后不再有到期提醒。",
            onConfirm = {
                store.remove(r.id)
                confirmDelRec = null
            },
            onDismiss = { confirmDelRec = null }
        )
    }
}

/** 固定支出卡片：tag 标明 自动记账/到期提醒，开关 = 启用（生成 / 提醒） */
@Composable
private fun FixedCard(r: Recurring, onEdit: () -> Unit, onToggle: (Boolean) -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Column(Modifier.weight(1f).clickable(onClick = onEdit)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.merchant, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(8.dp))
                    val tagAuto = r.autoRecord
                    Text(
                        if (tagAuto) "自动记账" else "到期提醒",
                        fontSize = 11.sp,
                        color = if (tagAuto) Green else Primary,
                        modifier = Modifier
                            .background(
                                (if (tagAuto) Green else Primary).copy(alpha = 0.12f),
                                RoundedCornerShape(6.dp)
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    (if (r.cycle == "yearly") "每年${r.dueMonth}月${r.dayOfMonth}日" else "每月 ${r.dayOfMonth} 日") +
                        " · " + (if (r.type == "income") "+" else "-") + "¥" + fmtAmount(r.amount) +
                        " · ${Categories.of(r.category).label}" +
                        when (r.source) {
                            "ai" -> if (Ledgers.offline) " · 已导入" else " · AI 识别"
                            "local" -> " · 规则识别"
                            else -> " · 手动"
                        } +
                        (if (r.autoRecord && r.lastRunDate.isNotEmpty()) " · 上次 ${r.lastRunDate}" else ""),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            // 卡片里已有商户/规则/金额信息，开关单独在右侧：用不带标签的 IosToggle（苹果绿），
            // 整行不是「标签 + 开关」形态，所以不换成 IosSwitchRow
            IosToggle(
                checked = r.enabled,
                onChange = onToggle
            )
            // H4：右箭头提示卡片可点开编辑（原来只有开关，用户不知道能点）
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "编辑",
                tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(start = 2.dp)
            )
        }
    }
}

/**
 * 固定支出新增/编辑对话框。
 * showKind：新增时选「自动记账 / 到期提醒」；选到期提醒（或 showCycle）时出现每月扣/每年扣。
 */
@Composable
private fun RecurringDialog(
    title: String,
    initial: Recurring? = null,
    showDelete: Boolean = false,
    showKind: Boolean = false,
    initialAutoRecord: Boolean = true,
    showCycle: Boolean = false,
    initialCycle: String = "monthly",
    initialDueMonth: Int = 0,
    onConfirm: (
        type: String, amount: Double, merchant: String, category: String,
        day: Int, cycle: String, dueMonth: Int, autoRecord: Boolean
    ) -> Unit,
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var type by remember { mutableStateOf(initial?.type ?: "expense") }
    var autoRecord by remember { mutableStateOf(initial?.autoRecord ?: initialAutoRecord) }
    var amountText by remember { mutableStateOf(initial?.let { fmtInput(it.amount) } ?: "") }
    var merchant by remember { mutableStateOf(initial?.merchant ?: "") }
    // A19：老数据里可能存着"收入规则 + 支出分类"这种不匹配组合（升级前收入也挂支出分类），
    // 进弹层先纠正一次；用户不动分类也会在保存时顺手自愈
    var category by remember {
        mutableStateOf(alignCategoryToType(initial?.type ?: "expense", initial?.category ?: "daily"))
    }
    // 数字键盘的「下一步 / Done」需要它来收键盘：弹层里 Done 不直接提交，避免误触保存
    val focusManager = LocalFocusManager.current
    var day by remember { mutableStateOf((initial?.dayOfMonth ?: 1).toString()) }
    var cycle by remember { mutableStateOf(initialCycle) }
    var dueMonthText by remember { mutableStateOf(if (initialDueMonth in 1..12) initialDueMonth.toString() else "") }
    // 自动记账规则只有按月生成；到期提醒才需要 每月扣/每年扣
    val cycleVisible = if (showKind) !autoRecord else showCycle
    val isYearly = cycleVisible && cycle == "yearly"

val canSave = (parseInputMoney(amountText) ?: 0.0) > 0.0 &&
        merchant.isNotBlank() &&
        (day.toIntOrNull() in 1..31) &&
        (!isYearly || dueMonthText.toIntOrNull() in 1..12)
    IosFormSheetOverlay(
        title = title,
        onDismiss = onDismiss,
        trailingText = "保存",
        trailingEnabled = canSave,
        onTrailing = {
            onConfirm(
                type, parseInputMoney(amountText) ?: 0.0, merchant, category,
                (day.toIntOrNull() ?: 1).coerceIn(1, 31),
                cycle,
                (dueMonthText.toIntOrNull() ?: 1).coerceIn(1, 12),
                autoRecord
            )
        }
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            if (showKind || initial == null) {
                IosSectionHeader("类型")
                IosGroup {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("expense" to "支出", "income" to "收入").forEach { (t, label) ->
                                Chip(label, t == type) {
                                    category = alignCategoryToType(t, category)
                                    type = t
                                }
                            }
                        }
                    }
                    if (showKind) {
                        IosDivider()
                        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(true to "自动记账", false to "到期提醒").forEach { (v, label) ->
                                    Chip(label, autoRecord == v) { autoRecord = v }
                                }
                            }
                        }
                    }
                    if (cycleVisible) {
                        IosDivider()
                        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("monthly" to "每月", "yearly" to "每年").forEach { (c, label) ->
                                    Chip(label, cycle == c) { cycle = c }
                                }
                            }
                        }
                    }
                }
            } else if (cycleVisible) {
                IosSectionHeader("周期")
                IosGroup {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("monthly" to "每月", "yearly" to "每年").forEach { (c, label) ->
                                Chip(label, cycle == c) { cycle = c }
                            }
                        }
                    }
                }
            }

            IosSectionHeader("规则")
            IosGroup {
                IosNumberRow("金额", amountText, { amountText = it })
                IosDivider()
                IosTextFieldRow("商户 / 事项", merchant, "商户 / 事项") {
                    merchant = it.take(30)
                }
                IosDivider()
                IosNumberRow(
                    if (isYearly) "到期日" else "每月",
                    day, { day = it }, suffix = "号", decimal = false
                )
                if (isYearly) {
                    IosDivider()
                    IosNumberRow(
                        "月份", dueMonthText, { dueMonthText = it },
                        suffix = "月", decimal = false
                    )
                }
            }

            IosSectionHeader("分类")
            IosGroup {
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Column {
                        Categories.forType(type).chunked(4).forEach { rowCats ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                rowCats.forEach { c ->
                                    Chip(c.label, c.key == category) { category = c.key }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }
            }

            if (showDelete && onDelete != null) {
                IosSectionHeader("操作")
                IosGroup {
                    IosRow(
                        "删除规则",
                        titleColor = com.shanji.app.ui.theme.Red,
                        onClick = onDelete
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 单选小圆片：直接复用全站共用件（v1.22 收口，原来这里是第 3 份独立实现） */
@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    PillChip(label, selected, onClick = onClick)
}
