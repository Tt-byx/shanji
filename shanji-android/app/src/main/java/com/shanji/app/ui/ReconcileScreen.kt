package com.shanji.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.Account
import com.shanji.app.data.AppStore
import com.shanji.app.data.Ledger
import com.shanji.app.data.fmtAmount
import com.shanji.app.data.newTx
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.db.ReconcileEntity
import com.shanji.app.data.db.ReconcileMath
import com.shanji.app.ui.common.ChipFlow
import com.shanji.app.ui.common.PillChip
import com.shanji.app.ui.theme.Green
import com.shanji.app.ui.theme.Red
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 待复核队列每页条数：固定一页一查，历史积压时也能快速出首屏。 */
private const val PAGE = 20

/**
 * v1.26 账务底座（调研 §三 机会 4）：账户对账。
 *
 * 用户填银行/支付宝里看到的**实际余额** → 与账面（期初 + 收入 − 支出 ± 转账 ± adjust）比：
 * - 相符：显示「账实相符」；
 * - 不符：差额进复核队列，由用户决定「记一笔对账差额」把它对齐（adjust 只改余额、不进收支统计），
 *   或「标记为已知」（比如确实有一笔现金还没记）。
 *
 * 差额绝不悄悄改账——这正是调研里「差额进复核队列、不悄悄改数」的要求。
 */
@Composable
fun ReconcileScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val accounts = AppStore.accounts.list

    var accountId by remember { mutableStateOf(accounts.firstOrNull()?.id ?: "acc_cash") }
    var actualText by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<ReconcileMath.Result?>(null) }
    var records by remember { mutableStateOf<List<ReconcileEntity>>(emptyList()) }
    // v1.30：差额复核队列——调研 §七 要求"解释不了的差额进复核队列"，
    // 之前只有 schema 没有状态机（pending 永不写入），这里把它做成真的队列。
    var pendingList by remember { mutableStateOf<List<ReconcileEntity>>(emptyList()) }
    // v1.32 P2：本月复核率指标（已处理 / 本月总条数）
    var monthTotal by remember { mutableStateOf(0) }
    var monthDone by remember { mutableStateOf(0) }
    // 待复核分页：pendingTotal 是数据库里的真实总数，loadedCount 是当前列表已加载条数。
    // 两者分开存，标题用真实总数，列表底部用差值算「还有多少」，不会把「没加载」误当成「没有」。
    var pendingTotal by remember { mutableStateOf(0) }
    var loadedCount by remember { mutableStateOf(0) }
    var pendingLoading by remember { mutableStateOf(false) }
    // v1.34 键集游标：上一页最后一条的 (at,id)，下一页从它之后取；初始 MAX_VALUE = 从最新一条开始
    var cursorAt by remember { mutableStateOf(Long.MAX_VALUE) }
    var cursorId by remember { mutableStateOf(Long.MAX_VALUE) }
    // 批量动作：true=全部补差额，false=全部标记已知，null=关闭
    var batchAccept by remember { mutableStateOf<Boolean?>(null) }
    // 账单版本：写完 adjust 后账面余额要立刻跟着变
    val txVersion = AppStore.version.value

    /**
     * 重新加载待复核列表（键集分页版，v1.34）。
     *
     * 为什么要保留原进度：用户可能已经手动点过「加载更多」，复核一条就缩回第一页会很突兀；
     * 目标条数取 max(PAGE, 已加载条数) 且不超过真实总数，从最新一条按 (at,id) 游标逐页回填。
     * 若处理完一轮后当前列表清空、但 pendingTotal 仍 > 0（说明后面还有历史），
     * 自动补拉第 0 页，让下一批直接顶上来——不能让用户面对空列表干等。
     *
     * 用游标而不是 OFFSET：offset 越大数据库越要先数过前面所有行，历史积压后"加载更多"会越来越慢；
     * 游标每页只扫 LIMIT 行，翻到多深都是同一量级。
     */
    suspend fun reloadPendingList() {
        val dao = AppDatabase.getInstance(ctx).reconcileDao()
        pendingTotal = withContext(Dispatchers.IO) {
            runCatching { dao.countByStatus("pending") }.getOrDefault(0)
        }
        val target = maxOf(PAGE, loadedCount).coerceAtMost(pendingTotal)
        val loaded = mutableListOf<ReconcileEntity>()
        var pageAt = Long.MAX_VALUE
        var pageId = Long.MAX_VALUE
        while (loaded.size < target) {
            val page = withContext(Dispatchers.IO) {
                runCatching { dao.byStatusBefore("pending", pageAt, pageId, PAGE) }.getOrDefault(emptyList())
            }
            if (page.isEmpty()) break
            loaded += page
            val last = page.last()
            pageAt = last.at
            pageId = last.id
        }
        pendingList = loaded.distinctBy { it.id }
        loadedCount = pendingList.size
        cursorAt = pageAt
        cursorId = pageId
        if (pendingList.isEmpty() && pendingTotal > 0) {
            val page = withContext(Dispatchers.IO) {
                runCatching { dao.byStatusBefore("pending", Long.MAX_VALUE, Long.MAX_VALUE, PAGE) }
                    .getOrDefault(emptyList())
            }
            pendingList = page
            loadedCount = page.size
            val last = page.lastOrNull()
            cursorAt = last?.at ?: Long.MAX_VALUE
            cursorId = last?.id ?: Long.MAX_VALUE
        }
    }

    /**
     * 「加载更多」按钮：从上一页最后一条的 (at,id) 之后继续取。
     * pendingLoading 防连点——同一页点两次虽然去重能挡住重复展示，但会白跑两次 IO。
     */
    fun loadMorePending() {
        if (pendingLoading || loadedCount >= pendingTotal) return
        pendingLoading = true
        scope.launch {
            try {
                val dao = AppDatabase.getInstance(ctx).reconcileDao()
                val page = withContext(Dispatchers.IO) {
                    runCatching { dao.byStatusBefore("pending", cursorAt, cursorId, PAGE) }
                        .getOrDefault(emptyList())
                }
                pendingList = (pendingList + page).distinctBy { it.id }
                loadedCount = pendingList.size
                page.lastOrNull()?.let { last ->
                    cursorAt = last.at
                    cursorId = last.id
                }
                // 翻页期间队列可能被别处写入改变，顺手校准总数，按钮上的「还有 X 条」才不说谎
                pendingTotal = withContext(Dispatchers.IO) {
                    runCatching { dao.countByStatus("pending") }.getOrDefault(pendingTotal)
                }
            } finally {
                pendingLoading = false
            }
        }
    }

    fun reload() {
        scope.launch {
            val dao = AppDatabase.getInstance(ctx).reconcileDao()
            records = withContext(Dispatchers.IO) {
                runCatching { dao.recent(20) }.getOrDefault(emptyList())
            }
            // 待复核队列改为分页加载：真实总数 + 当前页 + 本月复核率一起刷新
            reloadPendingList()
            val ymNow = java.time.YearMonth.now().toString()
            monthTotal = withContext(Dispatchers.IO) {
                runCatching { dao.countByYm(ymNow) }.getOrDefault(0)
            }
            monthDone = withContext(Dispatchers.IO) {
                runCatching {
                    dao.countByYmStatus(ymNow, "accepted") + dao.countByYmStatus(ymNow, "ignored")
                }.getOrDefault(0)
            }
        }
    }

    /**
     * 复核一条 pending（挂起版）：补一笔 adjust 对齐，或标记已知。
     * 返回 true = 状态真的写成功；false = 账户已删/月份已锁/写库失败，调用方必须保留 pending。
     * v1.32 P2：抽成可等待的返回值，单条和批量才能共用同一套"不假成功"逻辑。
     */
    suspend fun resolveOne(rec: ReconcileEntity, accept: Boolean): Boolean {
        if (accept) {
            val acc = AppStore.accounts.list.firstOrNull { it.id == rec.accountId } ?: return false
            // 等真实写入结果。月份已锁时 add 会被拦下，此时必须保留 pending
            val ok = AppStore.store.addAndWait(
                newTx(
                    type = "adjust",
                    amount = rec.diff,
                    merchant = "对账差额",
                    category = "other",
                    note = "${acc.name} 对账差额",
                    accountId = acc.id
                )
            )
            if (!ok) return false
        }
        return withContext(Dispatchers.IO) {
            runCatching {
                AppDatabase.getInstance(ctx).reconcileDao()
                    .setStatus(rec.id, if (accept) "accepted" else "ignored") > 0
            }.getOrDefault(false)
        }
    }

    /** 复核一条 pending（UI 入口） */
    fun resolve(rec: ReconcileEntity, accept: Boolean) {
        scope.launch {
            val ok = resolveOne(rec, accept)
            android.widget.Toast.makeText(
                ctx,
                when {
                    ok && accept -> "已补一笔对账差额"
                    ok -> "已标记为已知"
                    accept -> "这条没补成：账户已删除或该月已结账，仍留在待复核"
                    else -> "标记失败，仍留在待复核"
                },
                android.widget.Toast.LENGTH_LONG
            ).show()
            reload()
        }
    }

    /**
     * v1.32 P2：批量复核。逐条走 [resolveOne]，失败的保留 pending 并计数——
     * 批量不是"一键清空队列"，而是"能处理的都处理，处理不了的如实留下"。
     */
    fun resolveAll(accept: Boolean) {
        val targets = pendingList.toList()
        if (targets.isEmpty()) return
        scope.launch {
            var ok = 0
            var failed = 0
            for (rec in targets) {
                if (resolveOne(rec, accept)) ok++ else failed++
            }
            android.widget.Toast.makeText(
                ctx,
                "已处理 $ok 条" + if (failed > 0) "，$failed 条未能处理（账户已删/月份已结账），仍在待复核" else "",
                android.widget.Toast.LENGTH_LONG
            ).show()
            reload()
        }
    }

    LaunchedEffect(Unit) { reload() }

    val account = accounts.firstOrNull { it.id == accountId }
    val expected = remember(accountId, txVersion) {
        account?.let { Ledger.accountBalance(it, AppStore.store.txs) } ?: 0.0
    }

    fun persist(r: ReconcileMath.Result, acc: Account, status: String) {
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    AppDatabase.getInstance(ctx).reconcileDao().insert(
                        ReconcileEntity(
                            accountId = acc.id, accountName = acc.name,
                            ym = java.time.YearMonth.now().toString(),
                            kind = "balance_diff",
                            expected = r.expected, actual = r.actual, diff = r.diff,
                            status = status, at = System.currentTimeMillis()
                        )
                    )
                }
            }
            reload()
        }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack, "返回",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            Text("账户对账", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }

        // 账户选择
        Text("账户", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        ChipFlow {
            accounts.forEach { acc ->
                PillChip(acc.name, acc.id == accountId) {
                    accountId = acc.id
                    result = null
                }
            }
        }

        // v1.32 P2：本月复核率。只有 pending 状态可信之后，这个比例才有意义——
        // 已处理 = accepted + ignored，分母 = 本月全部对账记录；待复核条数单独列出（含历史）。
        Spacer(Modifier.height(14.dp))
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                if (monthTotal == 0) {
                    Text(
                        "本月还没有对账记录",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    val pct = (monthDone * 100.0 / monthTotal).toInt()
                    Text(
                        "本月复核率 $pct%",
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        color = if (pct >= 90) Green else Red
                    )
                    Text(
                        "已处理 $monthDone / 共 $monthTotal 条" +
                            if (pendingTotal > 0) " · 待复核 $pendingTotal 条（含历史）" else " · 无待复核",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // 实际余额
        OutlinedTextField(
            value = actualText,
            onValueChange = { actualText = it },
            label = { Text("实际余额（银行/支付宝里看到的）") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(10.dp))
        Text(
            "账面余额 ¥${fmtAmount(expected)}",
            fontSize = 15.sp, fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = {
                val actual = actualText.trim().toDoubleOrNull() ?: return@Button
                result = ReconcileMath.check(expected, actual)
            },
            enabled = actualText.trim().toDoubleOrNull() != null,
            modifier = Modifier.fillMaxWidth()
        ) { Text("对账") }

        // 对账结果
        result?.let { r ->
            val acc = account
            Spacer(Modifier.height(14.dp))
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(
                        "账面 ¥${fmtAmount(r.expected)} · 实际 ¥${fmtAmount(r.actual)}",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    if (r.matched) {
                        Text("账实相符", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Green)
                    } else {
                        Text(
                            "差额 ${if (r.diff > 0) "+" else "-"}¥${fmtAmount(kotlin.math.abs(r.diff))}",
                            fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                            color = if (r.diff > 0) Green else Red
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = {
                                if (acc == null) return@TextButton
                                AppStore.store.add(
                                    newTx(
                                        type = "adjust",
                                        amount = r.diff,
                                        merchant = "对账差额",
                                        category = "other",
                                        note = "${acc.name} 对账差额",
                                        accountId = acc.id
                                    )
                                )
                                persist(r, acc, "accepted")
                                result = null
                                actualText = ""
                                android.widget.Toast.makeText(
                                    ctx, "已补一笔对账差额 ¥${fmtAmount(kotlin.math.abs(r.diff))}",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }) { Text("记一笔对账差额", fontSize = 13.sp) }
                            TextButton(onClick = {
                                if (acc == null) return@TextButton
                                persist(r, acc, "ignored")
                                result = null
                                actualText = ""
                            }) { Text("标记为已知", fontSize = 13.sp) }
                            // v1.30：解释不了的差额先扔进复核队列，别逼用户当场做决定
                            TextButton(onClick = {
                                if (acc == null) return@TextButton
                                persist(r, acc, "pending")
                                result = null
                                actualText = ""
                                android.widget.Toast.makeText(
                                    ctx, "已进复核队列，稍后在这里处理",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }) { Text("先放着", fontSize = 13.sp) }
                        }
                    }
                }
            }
        }

        // v1.30 复核队列：能复核才算"队列"，否则只是三行死 DAO
        // 用 pendingTotal 判断而不是当前列表：总数 > 0 但第一页还没回来时，区块也要先占位
        if (pendingTotal > 0 || pendingList.isNotEmpty()) {
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 标题用数据库真实总数：分页只影响「显示多少」，不影响「总共多少」
                Text("待复核（${pendingTotal} 条）", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                // v1.32 P2：批量处理。按钮只负责弹确认，真正执行走 resolveAll 的逐条结果计数。
                Row {
                    TextButton(onClick = { batchAccept = true }) {
                        Text("全部补差额", fontSize = 12.sp)
                    }
                    TextButton(onClick = { batchAccept = false }) {
                        Text("全部标记已知", fontSize = 12.sp)
                    }
                }
            }
            // 让用户随时知道「看到的」和「总共的」差多少，避免以为队列已经清空
            Spacer(Modifier.height(2.dp))
            Text(
                "已显示 $loadedCount / $pendingTotal",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            // v1.34：加载更多放在进度下面而不是 20 张卡片之后。
            // 列表长时用户要滑很久才看得到入口，深翻页等于没有入口；按钮紧跟进度，第一屏就能点。
            if (loadedCount < pendingTotal) {
                TextButton(
                    onClick = { loadMorePending() },
                    enabled = !pendingLoading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (pendingLoading) "加载中…"
                        else "加载更多（还有 ${pendingTotal - loadedCount} 条）",
                        fontSize = 13.sp
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "解释不了的差额留在这里，你可以补一笔 adjust 把它对齐，或标记为已知。差额绝不悄悄改账。",
                fontSize = 11.sp, lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            pendingList.forEach { rec ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Text(
                            "${rec.ym} · ${rec.accountName}",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "账面 ¥${fmtAmount(rec.expected)} · 实际 ¥${fmtAmount(rec.actual)} · " +
                                "差额 ${if (rec.diff > 0) "+" else "-"}¥${fmtAmount(kotlin.math.abs(rec.diff))}",
                            fontSize = 13.sp, lineHeight = 18.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { resolve(rec, accept = true) }) {
                                Text("补差额对齐", fontSize = 13.sp)
                            }
                            TextButton(onClick = { resolve(rec, accept = false) }) {
                                Text("标记已知", fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
            // 列表底部不再放「加载更多」：入口已上移到进度行下方，避免长列表底部既难找又容易被裁掉
        }

        // 最近对账记录
        if (records.isNotEmpty()) {
            Spacer(Modifier.height(18.dp))
            Text("最近对账", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            records.forEach { rec ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Text(
                            "${rec.ym} · ${rec.accountName}",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "账面 ¥${fmtAmount(rec.expected)} · 实际 ¥${fmtAmount(rec.actual)} · " +
                                "差额 ${if (rec.diff > 0) "+" else "-"}¥${fmtAmount(kotlin.math.abs(rec.diff))}",
                            fontSize = 13.sp, lineHeight = 18.sp
                        )
                        Text(
                            when (rec.status) {
                                "accepted" -> "已补差额"
                                "ignored" -> "已标记为已知"
                                else -> "待处理"
                            },
                            fontSize = 11.sp,
                            color = when (rec.status) {
                                "accepted" -> Green
                                "ignored" -> MaterialTheme.colorScheme.onSurfaceVariant
                                else -> Red
                            }
                        )
                    }
                }
            }
        }

        // v1.32 P2：批量动作二次确认（一次处理多条，先说清会影响多少条）
        batchAccept?.let { accept ->
            // 安全边界：批量只遍历 pendingList（已加载部分），绝不偷偷动未加载的历史。
            // 文案必须把「已加载 M / 总数 N / 还差 N-M」说清楚，避免用户以为一键清空了整个队列。
            val remaining = (pendingTotal - loadedCount).coerceAtLeast(0)
            val boundaryText = "本次只处理已加载的 $loadedCount 条" +
                if (remaining > 0) "，剩余 $remaining 条需先加载更多。" else "。"
            val actionText = if (accept)
                "会逐条补一笔 adjust；账户已删除或该月已结账的条目会保留在队列，不会被清掉。"
            else
                "只改状态、不动账；以后仍可在最近对账里看到这些记录。"
            AlertDialog(
                onDismissRequest = { batchAccept = null },
                title = { Text(if (accept) "全部补差额？" else "全部标记已知？") },
                text = {
                    Text(
                        "待复核共 $pendingTotal 条，当前已显示 $loadedCount 条。" +
                            boundaryText + actionText,
                        fontSize = 14.sp, lineHeight = 20.sp
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        val a = accept
                        batchAccept = null
                        resolveAll(a)
                    }) { Text("开始处理") }
                },
                dismissButton = {
                    TextButton(onClick = { batchAccept = null }) { Text("取消") }
                }
            )
        }

        Spacer(Modifier.height(96.dp))
    }
}