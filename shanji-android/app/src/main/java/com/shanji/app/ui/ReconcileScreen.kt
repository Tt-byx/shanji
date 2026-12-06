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
    // 批量动作：true=全部补差额，false=全部标记已知，null=关闭
    var batchAccept by remember { mutableStateOf<Boolean?>(null) }
    // 账单版本：写完 adjust 后账面余额要立刻跟着变
    val txVersion = AppStore.version.value

    fun reload() {
        scope.launch {
            val dao = AppDatabase.getInstance(ctx).reconcileDao()
            records = withContext(Dispatchers.IO) {
                runCatching { dao.recent(20) }.getOrDefault(emptyList())
            }
            pendingList = withContext(Dispatchers.IO) {
                runCatching { dao.byStatus("pending", 20) }.getOrDefault(emptyList())
            }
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
                            if (pendingList.isNotEmpty()) " · 待复核 ${pendingList.size} 条（含历史）" else " · 无待复核",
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
        if (pendingList.isNotEmpty()) {
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("待复核（${pendingList.size} 条）", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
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
            AlertDialog(
                onDismissRequest = { batchAccept = null },
                title = { Text(if (accept) "全部补差额？" else "全部标记已知？") },
                text = {
                    Text(
                        "共 ${pendingList.size} 条待复核。" +
                            if (accept) "会逐条补一笔 adjust；账户已删除或该月已结账的条目会保留在队列，不会被清掉。"
                            else "只改状态、不动账；以后仍可在最近对账里看到这些记录。",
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