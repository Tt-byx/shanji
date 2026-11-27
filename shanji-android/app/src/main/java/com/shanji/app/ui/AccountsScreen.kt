package com.shanji.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.Account
import com.shanji.app.data.AppStore
import com.shanji.app.data.Ledger
import com.shanji.app.data.UndoEntry
import com.shanji.app.data.UndoStore
import com.shanji.app.data.fmtAmount
import com.shanji.app.data.round2
import com.shanji.app.data.typeLabel
import com.shanji.app.ui.theme.Amber
import com.shanji.app.ui.theme.Green
import com.shanji.app.ui.theme.Primary
import com.shanji.app.ui.theme.Red
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.YearMonth
import kotlin.math.abs

/*
 * 账户页：资产/负债/净值总览、正负余额分组列表、转账入口、账户增删改、对账。
 *
 * v1.21 变化：
 *  - 对账（余额核正）：账实不符不再只有"改初始余额"这一条路（那是篡改历史起点），
 *    改成补记一笔 adjust 差额账单，历史账单原封不动；
 *  - 删除账户的数据出口：有账单的账户先迁移账单再删，不再制造"挂在已删账户上的孤儿账单"；
 *  - 总览从单一"总资产"升级为 总资产/总负债/净值 三行，列表按正负余额分两段；
 *  - 本月流水行带上手续费（转账时额外扣的钱，不进收支统计，但得让用户看得见）。
 */
@Composable
fun AccountsScreen(onTransfer: () -> Unit = {}) {
    val accounts = AppStore.accounts.list
    val txs = AppStore.store.txs
    val ym = YearMonth.now()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    var showAdd by remember { mutableStateOf(false) }
    var editingAcc by remember { mutableStateOf<Account?>(null) }
    // U4：删除账户先确认，并写清后果（不改数据语义，只加确认+文案）
    var confirmDelAcc by remember { mutableStateOf<Account?>(null) }
    // v1.21 A5：有账单的账户不能直接删——先弹「迁移账单」弹层，让用户选账单转到哪个账户。
    // 无账单的账户仍走原来的 ConfirmDeleteDialog（没有数据要处置，不必多一步选择）。
    var migrateAcc by remember { mutableStateOf<Account?>(null) }
    // v1.21 对账弹层：把「账户 + 打开那一刻的账面余额」一起快照下来。
    // 为什么快照而不是在弹层里现算：输入过程中若正好有账单回流（后台同步/小组件写入），
    // 账面余额一跳动，用户眼前"将补记 X"的数字就跟着变，确认时补的却不是他看到的那个差额。
    var reconcileTarget by remember { mutableStateOf<Pair<Account, Double>?>(null) }

    // 每个账户的账面余额只算一次：分组、总资产/负债/净值、卡片显示、对账快照共用同一份，
    // 避免同一笔账单在四处各算一遍（也可能出现两处数字对不上的观感问题）
    val balanceOf: Map<String, Double> = accounts.associate { it.id to Ledger.accountBalance(it, txs) }

    // 三行口径（调研 4.3）：余额 ≥0 计入资产、<0 计入负债，净值 = 资产 - 负债。
    // 「负债」不另建账户类型：微信/支付宝/银行卡余额为负就是欠款（信用卡透支、花呗等场景），
    // 再造一套"负债账户"既改不动现有数据，也让记账时多一个无谓的选择。
    var assetSum = 0.0
    var debtSum = 0.0
    for (acc in accounts) {
        val b = balanceOf[acc.id] ?: 0.0
        if (b >= 0.0) assetSum += b else debtSum -= b   // 负数取绝对值加进负债
    }
    val assetTotal = round2(assetSum)
    val debtTotal = round2(debtSum)
    val netTotal = round2(assetTotal - debtTotal)

    // 列表按「正余额 / 负余额」两段分组：本项目账户类型只有 wechat/alipay/cash/bank，
    // 都属资金类，按类型分组没有信息量；按余额正负分才能真正回答"哪些钱能花、哪些是欠的"。
    val fundAccounts = accounts.filter { (balanceOf[it.id] ?: 0.0) >= 0.0 }
    val debtAccounts = accounts.filter { (balanceOf[it.id] ?: 0.0) < 0.0 }

    // 本月转账手续费（A9）：手续费从转出方账户额外扣掉、不进收支统计，用户看不到它就会觉得
    // "钱莫名少了"。这里按账户聚合一次，卡片上并进流出文案展示。
    // 不用 remember 缓存：txs 是 SnapshotStateList，Room 回流时是原地 clear+addAll，
    // 同一个实例内容变了、remember 的 key 比较却看不出来，缓存会停在旧值（这正是统计数据不刷新的老坑）。
    val feeOf: Map<String, Double> = Ledger.monthTx(txs, ym)
        .filter { it.type == "transfer" && it.fee > 0.0 }
        .groupBy { it.accountId }
        .mapValues { (_, list) -> round2(list.sumOf { it.fee }) }

    // 三分支删除入口：只剩一个账户 → 拦住（记账必须有账户可选）；
    // 有账单 → 先迁移；无账单 → 普通确认。
    fun askDelete(acc: Account) {
        if (accounts.size <= 1) {
            // UI 上删除按钮此时已置灰，这里是兜底（按钮态与数据可能差一帧）
            AppSnack.show(ctx, "至少保留一个账户，否则记账没有账户可选")
            return
        }
        if (AppStore.accounts.txCount(acc.id) > 0) migrateAcc = acc else confirmDelAcc = acc
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            // v1.20 修过的 P0：账户多了会撑破屏幕，必须整页可滚
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("账户", fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Button(
                onClick = onTransfer,
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Primary)
            ) { Text("转账", fontSize = 14.sp) }
        }

        // 总览卡：总资产 / 总负债 / 净值（净值做视觉主体——它才是"我现在有多少钱"的答案）
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                StatLine("总资产", "¥" + fmtAmount(assetTotal))
                Spacer(Modifier.height(8.dp))
                StatLine(
                    "总负债", "¥" + fmtAmount(debtTotal),
                    // 有欠款时标红：这是要还的钱，不是能花的钱
                    color = if (debtTotal > 0.0) Red else Color.Unspecified
                )
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Text(
                        "净值", fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f)
                    )
                    Text(
                        "¥" + fmtAmount(netTotal), fontSize = 26.sp, fontWeight = FontWeight.Bold,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        color = if (netTotal >= 0.0) Green else Red
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "负债口径：账户余额为负即视为欠款（信用卡透支、花呗等）；净值 = 总资产 − 总负债",
                    fontSize = 11.sp, lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(14.dp))

        // 资金账户段（空段不显示：全新安装时全是 0，落在资金段；有过透支才会出现欠款段）
        if (fundAccounts.isNotEmpty()) {
            Text(
                "资金账户", fontSize = 13.sp, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            fundAccounts.forEach { acc ->
                AccountCard(
                    acc = acc,
                    balance = balanceOf[acc.id] ?: 0.0,
                    flow = Ledger.accountMonthFlow(acc, txs, ym),
                    fee = feeOf[acc.id] ?: 0.0,
                    onEdit = { editingAcc = acc },
                    onReconcile = { reconcileTarget = acc to (balanceOf[acc.id] ?: 0.0) }
                )
            }
        }

        if (debtAccounts.isNotEmpty()) {
            Text(
                "欠款账户", fontSize = 13.sp, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = if (fundAccounts.isEmpty()) 0.dp else 6.dp, bottom = 8.dp)
            )
            debtAccounts.forEach { acc ->
                AccountCard(
                    acc = acc,
                    balance = balanceOf[acc.id] ?: 0.0,
                    flow = Ledger.accountMonthFlow(acc, txs, ym),
                    fee = feeOf[acc.id] ?: 0.0,
                    onEdit = { editingAcc = acc },
                    onReconcile = { reconcileTarget = acc to (balanceOf[acc.id] ?: 0.0) }
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        // 新增账户入口
        Row(
            Modifier.fillMaxWidth().clickable { showAdd = true }.padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("+ 新增账户", fontSize = 15.sp, color = Primary, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(80.dp))
    }

    if (showAdd) AccountDialog(
        title = "新增账户",
        onConfirm = { name, type, balance ->
            AppStore.accounts.add(name, type, balance); showAdd = false
        },
        onDismiss = { showAdd = false }
    )

    editingAcc?.let { acc ->
        AccountDialog(
            title = "编辑账户",
            initialName = acc.name, initialType = acc.type, initialBalance = acc.initialBalance,
            showDelete = true, isDefault = acc.isDefault,
            // 只剩一个账户时删除入口置灰并说明原因（否则点了才知道不让删，或删完没账户可记账）
            deleteBlockedTip = if (accounts.size <= 1) {
                "至少保留一个账户：只剩这一个时不能删除，否则记账没有账户可选"
            } else null,
            onConfirm = { name, type, balance ->
                AppStore.accounts.update(acc.copy(name = name, type = type, initialBalance = balance))
                editingAcc = null
            },
            onDelete = { askDelete(acc); editingAcc = null },
            onSetDefault = { AppStore.accounts.setDefault(acc.id) },
            onDismiss = { editingAcc = null }
        )
    }

    // 对账弹层（A5 余额核正）
    reconcileTarget?.let { (acc, current) ->
        ReconcileDialog(
            account = acc,
            currentBalance = current,
            onConfirm = { actual ->
                // reconcile 是 void 返回（上游只负责把 adjust 账单落库，不回传新账单 id）。
                // 要拿到"刚生成的那一笔"做撤销，只能在调用前后做 id 差集：
                // 先记下该账户已有的 adjust id，调用后从 txs 里找新出现的那条。
                val knownAdjustIds = AppStore.store.txs
                    .filter { it.type == "adjust" && it.accountId == acc.id }
                    .mapTo(HashSet()) { it.id }
                val callTs = System.currentTimeMillis()
                AppStore.accounts.reconcile(acc.id, actual, current, ts = callTs)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                reconcileTarget = null
                val diff = round2(actual - current)
                val diffText = "¥" + (if (diff > 0) "+" else "") + fmtAmount(diff)
                scope.launch {
                    // 等一小段：写库在 IO 协程里，Room 插入 → observeAll 回流 → 主线程更新 txs，
                    // 这条链路本地只要几毫秒到几十毫秒，200ms 留足余量。
                    // 只等一次、不反复轮询：宁可退化成"没有撤销按钮"，也不能让 Snackbar 迟到太多——
                    // 用户点了确认却半天没反馈，会以为对账失败又点一次，反而多补一笔。
                    delay(200)
                    val created = AppStore.store.txs.firstOrNull {
                        it.type == "adjust" && it.accountId == acc.id &&
                            it.id !in knownAdjustIds && it.ts >= callTs
                    }
                    if (created == null) {
                        // 退化路径：拿不到新账单 id 就不给「撤销」。
                        // 不给假撤销的理由：点撤销只能"盲删该账户最新一笔 adjust"，而那可能是
                        // 用户上一次对账的结果——删错比不能删更糟。也不写 UndoStore 快照：
                        // 跨进程撤销入口会读到一条无法重放的快照，反而制造"点了没反应"。
                        AppSnack.show(
                            ctx,
                            "已对账「${acc.name}」$diffText（只改余额，不计入收支与预算）"
                        )
                    } else {
                        // 撤销快照落盘（UndoStore，5 分钟窗口）：kind 用 txAdd——语义与记账页的新增账单
                        // 完全同构（"刚新增了一笔账单，撤销 = 删掉它"），因此不用另造 kind。
                        // payload 必须存 Tx 本身而不是 id 数组：ProfileScreen 的跨进程撤销入口对 txAdd
                        // 走的是 decodeTxs + remove，存成 id 数组在那边解析不出来，会退化成"暂不支持"。
                        val entry = UndoEntry(
                            kind = "txAdd",
                            // 文案讲清语义：补记的是调整账单、只动余额。ProfileScreen 的撤销卡片也显示这句
                            label = "已对账「${acc.name}」$diffText（只改余额，不计收支与预算）",
                            payload = UndoStore.encodeTxs(listOf(created)),
                            at = System.currentTimeMillis()
                        )
                        UndoStore.put(ctx, entry)
                        AppSnack.show(ctx, entry.label, "撤销") {
                            // 幂等闸门：同一条快照只放行一次（Snackbar 可连点、进程恢复后可能重放），
                            // 否则"删掉→又删一次"虽无害，但跨进程重放会打出无谓的写库
                            if (UndoStore.markRestored(ctx, entry)) AppStore.store.remove(created.id)
                        }
                    }
                }
            },
            onDismiss = { reconcileTarget = null }
        )
    }

    // 有账单的账户：先选迁移目标，再删除
    migrateAcc?.let { acc ->
        MigrateDeleteDialog(
            account = acc,
            candidates = accounts.filter { it.id != acc.id },
            onConfirm = { target ->
                val n = AppStore.accounts.txCount(acc.id)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                AppStore.accounts.removeWithMigrate(acc.id, target.id)
                migrateAcc = null
                // 把上一条落盘撤销快照作废：账户删除本身不可撤销，若还留着"上一次对账/记账"的快照，
                // 用户之后在「我的」页点撤销会以为能恢复账户，实际却把不相干的账改掉了。
                UndoStore.clear(ctx)
                // 明确不给「撤销」：账单的归属已被批量改成目标账户，回滚要逐笔写回原 accountId/toAccountId，
                // 上游没有"删除前账单快照"这种能力；且账户 id 是新建时随机生成的，
                // AccountStore.add() 只能造出一个新 id 的同名账户，账单一笔也回不去。
                // 与其给一个点了只会半成功、让用户误以为恢复了的假撤销，不如把实际发生了什么说清楚。
                AppSnack.show(
                    ctx,
                    "已删除账户「${acc.name}」，$n 笔账单已转到「${target.name}」"
                )
            },
            onDismiss = { migrateAcc = null }
        )
    }

    // 无账单的账户：普通删除确认
    confirmDelAcc?.let { acc ->
        val balance = balanceOf[acc.id] ?: 0.0
        ConfirmDeleteDialog(
            title = "删除账户「${acc.name}」？",
            message = "不可恢复。该账户名下没有账单，但删除后总资产会减少 ¥${fmtAmount(balance)}。",
            onConfirm = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                AppStore.accounts.remove(acc.id)
                confirmDelAcc = null
                // 同上：作废遗留的撤销快照，避免"撤销"入口指向一个与本次删除无关的旧操作
                UndoStore.clear(ctx)
                // 同样不给「撤销」：add() 生成的是新的随机 id，原 id 已经被软删墓碑占住，
                // 加回去也只是一个"空壳同名账户"，而账单/默认账户指针还指着旧 id——
                // 看起来恢复了、实际没恢复，比不给撤销更误导。
                AppSnack.show(ctx, "已删除账户「${acc.name}」")
            },
            onDismiss = { confirmDelAcc = null }
        )
    }
}

/**
 * 单张账户卡：名称/类型/本月流水 + 余额/对账入口。
 * 整卡可点进编辑，但「对账」是独立按钮（内层手势优先，不会连带触发编辑）。
 */
@Composable
private fun AccountCard(
    acc: Account,
    balance: Double,
    flow: Pair<Double, Double>,
    fee: Double,
    onEdit: () -> Unit,
    onReconcile: () -> Unit
) {
    val (expense, income) = flow
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).clickable { onEdit() }
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(acc.name, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    if (acc.isDefault) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "默认", fontSize = 10.sp, color = Primary,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                // v1.22：对账入口放在「类型」这一行右侧。原来它是右列单独一行，
                // 夹在类型和本月流水之间，上不贴、下不贴，看着就是一行蓝字飘在卡里；
                // 挪到流水同一行又会在金额长时把流水挤成两行（现金卡实测）。
                // 类型文案很短（"微信/支付宝/现金/银行卡"），右边放个胶囊最不挤。
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        typeLabel(acc.type), fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button, onClick = onReconcile),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "对账", fontSize = 12.sp, color = Primary,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(999.dp))
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                // 本月流入/流出（不含转账与对账，口径同 Ledger.accountMonthFlow）。
                // 有手续费就并进来：手续费是转账时从本账户额外扣掉的，不进收支统计——
                // 不写出来用户会怀疑"余额怎么比账目少了一点点"。
                Text(
                    "本月流出 ¥" + fmtAmount(expense) + " · 流入 ¥" + fmtAmount(income) +
                        if (fee > 0.0) "（含手续费 ¥" + fmtAmount(fee) + "）" else "",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                "¥" + fmtAmount(balance), fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                // 负余额标红：它就是欠款
                color = if (balance < 0.0) Red else Color.Unspecified
            )
        }
    }
}

/** 总览卡的一行：左侧标签、右侧等宽金额 */
@Composable
private fun StatLine(label: String, value: String, color: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            value, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = color
        )
    }
}

/**
 * 对账弹层（A5）。
 * 交互：显示账面余额 → 填实际余额（自动聚焦、Decimal 键盘）→ 差额实时预览 → 确认补记。
 * 差额为 0 时禁用确认并说明"账实相符"——否则每次打开都会多出一条 ¥0.00 的调整账单。
 * currentBalance 由调用方传入打开时的快照，保证预览的差额与最终补记的差额是同一个。
 */
@Composable
private fun ReconcileDialog(
    account: Account,
    currentBalance: Double,
    onConfirm: (actual: Double) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // 等弹层入场动画结束再抢焦点，否则焦点被动画打断、数字键盘不弹（与记账表单同一处理）
        delay(300)
        runCatching { focus.requestFocus() }
    }

    val actual = text.toDoubleOrNull()
    val diff = actual?.let { round2(it - currentBalance) }
    // 差额够不够成一笔调整：<0.005 视为 0（一分钱以下的浮点尾差不该落一笔账单）
    val canApply = diff != null && abs(diff) >= 0.005
    // 实时预览的文案与颜色在这里一次算好，不放到 UI 的 when 分支里算：
    // Kotlin 的智能转换不跨 when 分支，`abs(diff)` / `diff > 0` 直接用在 Double? 上编译不过；
    // if/else-if 链的后续条件处于前面条件的否定流里，才能安全地当非空用。
    // 差额正负含义：正 = 账面比实际少（要补进来），负 = 账面比实际多（要扣掉）。
    val diffNotice: Pair<String, Color> = if (diff == null) {
        "填上真实余额（微信/支付宝里看到的数字），这里会显示要补记多少" to
            MaterialTheme.colorScheme.onSurfaceVariant
    } else if (abs(diff) < 0.005) {
        "账实相符，不用调整" to Green
    } else if (diff > 0) {
        "将补记 ¥+" + fmtAmount(diff) + "（账面比实际少）" to Green
    } else {
        "将补记 ¥" + fmtAmount(diff) + "（账面比实际多）" to Red
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("对账「${account.name}」") },
        text = {
            Column {
                Text("账面余额", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Text(
                    "¥" + fmtAmount(currentBalance), fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    // 允许负号：信用卡/花呗这类账户的实际余额本来就是负的
                    onValueChange = { v -> text = v.filter { c -> c.isDigit() || c == '.' || c == '-' }.take(12) },
                    label = { Text("实际余额") },
                    prefix = { Text("¥") },
                    placeholder = { Text("0.00", fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done
                    ),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus)
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    diffNotice.first, fontSize = 13.sp, lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium, color = diffNotice.second
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "对账会补记一笔调整账单，只改账户余额，不计入收支与预算",
                    fontSize = 11.sp, lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                // 没填 / 差额为 0：不给确认（0 差额不该落一笔 ¥0.00 的账单）
                enabled = canApply,
                onClick = { actual?.let(onConfirm) }
            ) { Text("确认对账") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/**
 * 有账单账户的删除弹层（A5 数据出口）。
 * 删账户会让历史账单失去归属、总资产直接掉一块且无处可修，所以先让用户选账单迁到哪。
 * 余额不随迁移带走（initialBalance 属于旧账户），这一点必须明确提示，
 * 否则用户以为"钱也跟着过去了"，对账时反而更糊涂。
 */
@Composable
private fun MigrateDeleteDialog(
    account: Account,
    candidates: List<Account>,
    onConfirm: (target: Account) -> Unit,
    onDismiss: () -> Unit
) {
    // 笔数在打开时快照一次（读的是已回流的 Compose 状态，不查库；见 AccountStore.txCount 注释）
    val txCount = remember(account.id) { AppStore.accounts.txCount(account.id) }
    // 默认选中第一个候选：候选至少 1 个（调用处 accounts.size > 1 且排除自己），
    // 用户想快点删完时不必先点一次单选。选错也能取消，代价低。
    var targetId by remember(account.id) { mutableStateOf(candidates.firstOrNull()?.id) }
    val target = candidates.firstOrNull { it.id == targetId }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除账户「${account.name}」") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "该账户有 $txCount 笔账单，删除后这些账单会失去归属。请选择把它们转到：",
                    fontSize = 14.sp, lineHeight = 20.sp
                )
                Spacer(Modifier.height(10.dp))
                candidates.forEach { c ->
                    Row(
                        Modifier.fillMaxWidth().clickable { targetId = c.id }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = c.id == targetId, onClick = { targetId = c.id })
                        Spacer(Modifier.width(4.dp))
                        Text(c.name, fontSize = 14.sp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            typeLabel(c.type), fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "账户内余额不会随迁移带走，建议先对账再删除（对账入口在账户卡右侧）。",
                    fontSize = 12.sp, lineHeight = 18.sp, color = Amber
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "删除后不可恢复，也不提供撤销。",
                    fontSize = 12.sp, lineHeight = 18.sp, color = Red
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = target != null,
                colors = ButtonDefaults.textButtonColors(contentColor = Red),
                onClick = { target?.let(onConfirm) }
            ) { Text("迁移并删除") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun AccountDialog(
    title: String,
    initialName: String = "",
    initialType: String = "wechat",
    initialBalance: Double = 0.0,
    showDelete: Boolean = false,
    isDefault: Boolean = false,
    /** 非空 = 删除被拦住的原因（如只剩一个账户）：按钮置灰，并把这句话显示给用户 */
    deleteBlockedTip: String? = null,
    onConfirm: (name: String, type: String, balance: Double) -> Unit,
    onDelete: (() -> Unit)? = null,
    onSetDefault: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    var type by remember { mutableStateOf(initialType) }
    var balanceText by remember { mutableStateOf(if (initialBalance == 0.0) "" else fmtAmount(initialBalance)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(12) },
                    label = { Text("账户名称") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Text("类型", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    listOf("wechat", "alipay", "cash", "bank").forEach { t ->
                        val selected = t == type
                        Text(
                            typeLabel(t), fontSize = 13.sp,
                            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .background(
                                    if (selected) Primary else MaterialTheme.colorScheme.surfaceVariant,
                                    RoundedCornerShape(999.dp)
                                )
                                .clickable { type = t }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = balanceText,
                    // 金额框统一 Decimal 键盘（调研 UI #9）：默认键盘带字母和自动更正，慢且易错
                    onValueChange = { v -> balanceText = v.filter { c -> c.isDigit() || c == '.' || c == '-' }.take(12) },
                    label = { Text("初始余额（可留空）") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (showDelete) {
                    // 编辑模式下提示：改初始余额 = 改写历史起点，日常纠错应该走账户卡上的对账
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "改初始余额等于改写历史起点；账实不符请用账户卡上的「对账」",
                        fontSize = 11.sp, lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (showDelete && onSetDefault != null && !isDefault) {
                    TextButton(onClick = onSetDefault) { Text("设为默认账户", color = Primary) }
                }
                if (showDelete && !isDefault && deleteBlockedTip != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(deleteBlockedTip, fontSize = 11.sp, lineHeight = 15.sp, color = Amber)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    // 顺手修：初始余额回显用了 fmtAmount（带千分位逗号），
                    // 用户不改它直接保存时 toDoubleOrNull() 会失败。原来 `?: 0.0` 会把
                    // ¥1,234.56 的初始余额静默清成 0——一个无心点击就改掉了账户起点。
                    // 现在先去掉千分位再解析，解析不了就保留原值（新增时原值本来就是 0.0）。
                    val input = balanceText.replace(",", "").trim()
                    val balance = input.toDoubleOrNull() ?: initialBalance
                    onConfirm(name, type, balance)
                }
            ) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (showDelete && onDelete != null && !isDefault) {
                    TextButton(
                        enabled = deleteBlockedTip == null,
                        colors = ButtonDefaults.textButtonColors(contentColor = Red),
                        onClick = onDelete
                    ) { Text("删除") }
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    )
}
