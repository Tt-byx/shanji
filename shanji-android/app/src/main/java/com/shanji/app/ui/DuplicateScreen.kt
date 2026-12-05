package com.shanji.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AiClient
import com.shanji.app.data.AppStore
import com.shanji.app.data.DuplicateDetector
import com.shanji.app.data.DuplicateGroup
import com.shanji.app.data.DuplicateIgnoreStore
import com.shanji.app.data.fmtAmount
import com.shanji.app.data.net.AiDupCand
import com.shanji.app.data.net.AiDupVerdict
import com.shanji.app.data.round2
import com.shanji.app.data.toLocalDateTime
import com.shanji.app.ui.common.AiFailBanner
import com.shanji.app.ui.theme.Amber
import com.shanji.app.ui.theme.Primary
import com.shanji.app.ui.theme.Red
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter

/**
 * 重复 / 可疑账单检测页（v1.21 调研文档「档二①」首推的新功能）。
 *
 * 为什么是「建议式」而不是自动合并：
 * 判据本身只是启发式——「同商户、同金额、相邻一天内」完全可能是用户真的买了两次
 * （同一天两杯同价咖啡、两趟同价地铁）。自动合并会吃掉真实账目且不可逆，
 * 所以这里一条都不自动删，默认**全不勾选**，由用户逐笔确认。误报的代价是多点一下，
 * 误删的代价是账丢了。
 *
 * 判据分三层落地（这是本页最核心的结构，别把顺序改乱）：
 * 1. **本地规则**（[DuplicateDetector]）：进页面即算、无网可用，结果先呈现；
 * 2. **AI 复核**（[AiClient.duplicateScan]）：只在用户点「AI 复核」时才调，把本地候选交过去复核；
 *    AI 只能把组「降级」（isDuplicate=false → 标灰折叠），**不能新增**组——服务端返回的、
 *    对不上任何本地组 id 的结论一律丢弃，防幻觉凭空造出一笔"重复"引导用户删账；
 * 3. **失败降级**：无网 / 429 / 5xx 都只提示一行「AI 复核失败」，本地结果照常可操作，不阻塞。
 */
@Composable
fun DuplicateScreen(onBack: () -> Unit, onEdit: (String) -> Unit) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val txs = AppStore.store.txs
    val dataVersion = AppStore.version.value

    // 被用户明确判过「不是重复」的组：持久忽略，不再出现在列表与首页入口计数里。
    // 忽略的是这一组账单的组合（id key），不是商户规则——以后新的同商户同金额账单仍会正常检测。
    var ignoredKeys by remember { mutableStateOf(DuplicateIgnoreStore.load(context)) }
    // 第一层：本地规则结果。remember(dataVersion, ignoredKeys) 必须包住——勾选复选框、AI 状态变化、
    // 滚动都会触发重组，不缓存的话每重组一次就是一次全表分桶（O(n)），上千笔账单勾一下卡一下。
    // dataVersion 是 AppStore 每次 Room 回流后自增的版本号，改一笔/删一笔都会变。
    val localGroups = remember(dataVersion, ignoredKeys) {
        DuplicateDetector.findDuplicates(txs).filterNot {
            DuplicateIgnoreStore.groupKey(it.ids) in ignoredKeys
        }
    }
    // 候选过多时只渲染前 MAX_GROUPS 组：一屏几百组既滚不完也失去"逐条确认"的意义（#15 同类问题）
    val groups = remember(localGroups) { localGroups.take(MAX_GROUPS) }

    // 单次能交给 AI 复核的组：服务端 AiService.DUP_SCAN_MAX_CANDS = 40，超出会**静默截断**。
    // 所以客户端先按组累加到 40 条候选为止，剩下的组在文案里明确说"仅按本地判据展示"——
    // 否则用户看到"AI 复核完成"，其实后半页根本没送出去。
    val aiGroups = remember(groups) {
        val out = mutableListOf<DuplicateGroup>()
        var sent = 0
        for (g in groups) {
            if (sent + g.txs.size > AI_MAX_CANDS) break
            out += g
            sent += g.txs.size
        }
        // 极端情况：单独一组就超过 40 笔（同商户同金额一天记了 40+ 次），至少把它整组送出去
        if (out.isEmpty() && groups.isNotEmpty()) out += groups.first()
        out
    }

    var aiState by remember { mutableStateOf(AiReviewState.Idle) }
    var verdicts by remember { mutableStateOf<List<AiDupVerdict>>(emptyList()) }

    // 账单数据一变（刚才删了几笔 / 别处编辑过），旧的 AI 结论就作废：
    // 结论是按 id 组出来的，组员都换了还把旧结论贴上去，等于告诉用户"AI 说这组不是重复"
    // 而屏幕上这组已经换成另外两笔了。作废后回到纯本地视图，用户可再点一次复核。
    LaunchedEffect(dataVersion) {
        if (verdicts.isNotEmpty() || aiState != AiReviewState.Idle) {
            verdicts = emptyList()
            aiState = AiReviewState.Idle
        }
    }

    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showDegraded by remember { mutableStateOf(false) }

    // 选中 id 可能因别处删除而失效，统一用当前账本过滤一遍再算笔数/金额
    val selectedTxs = remember(selected, dataVersion) { txs.filter { it.id in selected } }
    val checkedIds = remember(selectedTxs) { selectedTxs.map { it.id }.toSet() }

    // 有勾选时，系统返回键先退选择态而不是直接离开页面（和首页多选同一套手感）
    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }

    /**
     * 第二层：AI 复核。
     *
     * 只送**本地已经判出的候选**，不把整本账扔给 AI 让它自己找重复——那才是幻觉的温床，
     * 而且账本数据也不该为了"找重复"整本出端。
     */
    fun runAiReview() {
        if (aiGroups.isEmpty() || aiState == AiReviewState.Running) return
        aiState = AiReviewState.Running
        scope.launch {
            val cands = aiGroups.flatMap { g ->
                g.txs.map { tx ->
                    AiDupCand(
                        id = tx.id,
                        merchant = tx.merchant,
                        amount = tx.amount,
                        // 服务端只拿它看先后，不参与统计口径
                        tsText = toLocalDateTime(tx.ts).format(DUP_TS_FMT),
                        category = tx.category
                    )
                }
            }
            try {
                verdicts = AiClient.duplicateScan(context, cands)
                aiState = AiReviewState.Done
            } catch (e: kotlinx.coroutines.CancellationException) {
                // 页面退出导致协程被取消，这不是"AI 失败"，别闪一条失败提示
                throw e
            } catch (e: Exception) {
                // 无网 / 429 / 服务端 500 全落这里：不阻塞，上面的本地结果继续可用
                verdicts = emptyList()
                aiState = AiReviewState.Failed
            }
        }
    }

    fun toggle(id: String) {
        selected = if (id in selected) selected - id else selected + id
    }

    /**
     * 删除勾选的账单。
     *
     * - 删除本身走软删墓碑（removeMany），所以撤销能逐笔 restore 回来；
     * - 撤销快照用 UndoStore 落盘（5 分钟窗口）而不是留个内存变量：进程被系统杀掉后
     *   Snackbar 和内存快照都会消失，落盘才救得回来；
     * - 删除成功给一次触觉（#14 关键动作补触觉：删除是不可逆操作，手感要"重"一点）。
     */
    fun deleteSelected() {
        val ids = selectedTxs.map { it.id }
        if (ids.isEmpty()) return
        confirmDelete = false
        selected = emptySet()
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        // 删除 + 撤销落盘收在 HomeScreen.kt 的共用件里，首页多选删除走同一份逻辑，避免两处口径跑偏
        deleteTxsWithUndo(context, ids, "已删除 ${ids.size} 笔疑似重复账单")
    }

    /**
     * 标记若干组为「不是重复」：持久忽略 + 立即从列表移除，**一笔账单都不动**。
     * 这是用户判完「这确实是两次真实消费」后的正式出口——原来只能清空勾选，
     * 下次进来同样的组又出现，看起来像处理没生效。
     */
    fun ignoreGroups(targets: List<DuplicateGroup>) {
        if (targets.isEmpty()) return
        val keys = targets.map { DuplicateIgnoreStore.groupKey(it.ids) }
        DuplicateIgnoreStore.add(context, keys)
        ignoredKeys = ignoredKeys + keys
        selected = emptySet()
        AppSnack.show(context, "已标记 ${targets.size} 组为不是重复，以后不再提示")
    }

    // 分组：AI 复核过的组按结论拆成"仍可疑"和"已降级"两段。
    // 匹配口径必须严：结论里的 id 全部落在本组内才算命中（AI 只能降级不能新增）。
    val sections = remember(groups, verdicts) {
        groups.map { g ->
            val v = verdicts.firstOrNull { it.ids.isNotEmpty() && it.ids.all { id -> id in g.ids } }
            DupSection(g, v)
        }
    }
    val activeSections = sections.filter { it.verdict?.isDuplicate != false }
    val degradedSections = sections.filter { it.verdict?.isDuplicate == false }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            // ---- 标题栏 ----
            Row(
                Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack, "返回",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text("疑似重复账单", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                // 只有存在候选才可点：没有候选时调 AI 是纯浪费 token，也给不出任何东西
                TextButton(
                    onClick = { runAiReview() },
                    enabled = groups.isNotEmpty() && aiState != AiReviewState.Running
                ) {
                    if (aiState == AiReviewState.Running) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = Primary)
                        Spacer(Modifier.width(6.dp))
                        Text("复核中…", fontSize = 13.sp)
                    } else {
                        Text("AI 复核", fontSize = 13.sp)
                    }
                }
            }

            Text(
                "只列出可疑组，不会自动合并；勾选后由你决定删哪几笔。",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 17.sp
            )
            // 用户最容易走错的一条路径：打开每笔点「保存修改」并不会让这一组消失
            // （金额/商户/日期没变，判据仍成立）。明确告诉他确认不是重复的正确出口。
            Text(
                "确认是两次真实消费 → 点组右上角「不是重复」，以后不再提示；只改分类/备注不会让本组消失。",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.outline, lineHeight = 16.sp,
                modifier = Modifier.padding(top = 4.dp)
            )

            // ---- AI 复核结果/失败提示（一行，不占版面也不阻塞）----
            when (aiState) {
                AiReviewState.Failed -> AiFailBanner(
                    message = "AI 复核失败，以上是本地规则结果",
                    onRetry = { runAiReview() }
                )
                AiReviewState.Done -> {
                    val degradedHint =
                        if (degradedSections.isNotEmpty()) "，${degradedSections.size} 组被 AI 认为不像重复（已折叠到下方）"
                        else ""
                    // 标注没送出去复核的部分，避免"复核完成"被理解成整页都判过了
                    val notReviewed = groups.size - aiGroups.size
                    val limitHint =
                        if (notReviewed > 0) "；另有 $notReviewed 组超出单次复核上限（$AI_MAX_CANDS 条候选），仅按本地判据展示"
                        else ""
                    Text(
                        "AI 复核完成：${activeSections.size} 组仍可疑$degradedHint$limitHint",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                else -> {}
            }

            Spacer(Modifier.height(10.dp))

            if (groups.isEmpty()) {
                // ---- 空态：说清"为什么没有"，而不是甩一句「暂无数据」----
                Column(
                    Modifier.fillMaxWidth().padding(top = 56.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "没有发现疑似重复账单",
                        fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "判据：只看支出，同商户（忽略空格/大小写）、同金额（精确到分）、" +
                            "时间差在相邻一天内。\n宁可少报也不错杀——同一天真的买了两次同价的东西，不会被报出来。",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.outline,
                        textAlign = TextAlign.Center, lineHeight = 18.sp
                    )
                }
            } else {
                LazyColumn(
                    // 底部留出操作栏高度，避免勾选后最后一行被盖住
                    contentPadding = PaddingValues(bottom = if (selected.isEmpty()) 24.dp else 120.dp)
                ) {
                    item(key = "head") {
                        val moreHint =
                            if (localGroups.size > MAX_GROUPS) "（候选较多，仅显示前 $MAX_GROUPS 组；处理完会自动接上）"
                            else ""
                        Text(
                            "共 ${localGroups.size} 组疑似重复$moreHint",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }

                    items(
                        count = activeSections.size,
                        key = { i -> "g_" + activeSections[i].group.ids.first() }
                    ) { i ->
                        DuplicateGroupCard(
                            section = activeSections[i],
                            checkedIds = checkedIds,
                            greyed = false,
                            onToggle = { toggle(it) },
                            onToggleAll = { on ->
                                activeSections[i].group.txs.forEach { tx ->
                                    if (on != (tx.id in checkedIds)) toggle(tx.id)
                                }
                            },
                            onEdit = onEdit,
                            onIgnore = { ignoreGroups(listOf(activeSections[i].group)) }
                        )
                    }

                    // AI 降级的组折叠成一行入口：它们是"AI 认为不像重复"，不是"已删除"，
                    // 用户仍可自己展开核对并勾选（最终判决权始终在人手里）。
                    if (degradedSections.isNotEmpty()) {
                        item(key = "deg_head") {
                            Row(
                                Modifier.fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clickable(role = Role.Button) { showDegraded = !showDegraded }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    (if (showDegraded) "▾ " else "▸ ") +
                                        "AI 认为这 ${degradedSections.size} 组不像重复",
                                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    if (showDegraded) "收起" else "展开看看",
                                    fontSize = 12.sp, color = Primary
                                )
                            }
                        }
                        if (showDegraded) {
                            items(
                                count = degradedSections.size,
                                key = { i -> "d_" + degradedSections[i].group.ids.first() }
                            ) { i ->
                                DuplicateGroupCard(
                                    section = degradedSections[i],
                                    checkedIds = checkedIds,
                                    greyed = true,
                                    onToggle = { toggle(it) },
                                    onToggleAll = { on ->
                                        degradedSections[i].group.txs.forEach { tx ->
                                            if (on != (tx.id in checkedIds)) toggle(tx.id)
                                        }
                                    },
                                    onEdit = onEdit,
                                    onIgnore = { ignoreGroups(listOf(degradedSections[i].group)) }
                                )
                            }
                        }
                    }

                    item(key = "tail") {
                        Text(
                            "提示：确认是重复后再删；删错了可以在底部提示条点「撤销」找回来。",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.outline,
                            lineHeight = 16.sp,
                            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
                        )
                    }
                }
            }
        }

        // ---- 底部操作栏：有勾选才出现（空勾选时整条不渲染，避免"点了没反应"的空按钮）----
        if (selected.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("已选 ${selected.size} 笔", fontSize = 13.sp, modifier = Modifier.weight(1f))
                    // 「保留全部」= 把已勾选账单所在的组标记为「不是重复」并持久忽略：
                    // 原来只清空勾选，用户下次进来同样的组又出现，以为处理没生效（v1.22 线上问题）。
                    Box(
                        Modifier
                            .defaultMinSize(minWidth = 76.dp, minHeight = 48.dp)
                            .clickable(role = Role.Button) {
                                val targetGroups = localGroups.filter { g ->
                                    g.txs.any { it.id in selected }
                                }
                                ignoreGroups(targetGroups)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("不是重复", fontSize = 13.sp, color = Primary)
                    }
                    Box(
                        Modifier
                            .defaultMinSize(minWidth = 76.dp, minHeight = 48.dp)
                            .clickable(role = Role.Button) { confirmDelete = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("删除选中", fontSize = 13.sp, color = Red)
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        ConfirmDeleteDialog(
            title = "删除选中的 ${selectedTxs.size} 笔账单？",
            message = "如果这其实是两笔真实消费（比如同一天买了两杯同价咖啡），请点「取消」——" +
                "这里只提示可疑，不替你判决。删除后可在提示条一键撤销。",
            onConfirm = { deleteSelected() },
            onDismiss = { confirmDelete = false }
        )
    }
}

/* ---------------- 页面内部模型 ---------------- */

/** AI 复核状态（三段式：未复核 / 进行中 / 完成 / 失败降级） */
private enum class AiReviewState { Idle, Running, Done, Failed }

/** 一组本地候选 + 能对上的 AI 结论（null = 未复核或 AI 没判到这组） */
private data class DupSection(val group: DuplicateGroup, val verdict: AiDupVerdict?)

/** 服务端只拿 tsText 判断先后，不参与任何统计口径 */
private val DUP_TS_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/** 一次最多展示/复核 20 组：再多也不是"逐条确认"而是"批量扫雷"了 */
private const val MAX_GROUPS = 20

/**
 * 单次送 AI 复核的候选条数上限，与服务端 AiService.DUP_SCAN_MAX_CANDS 保持一致（40）。
 * 两边对不齐的后果：服务端静默截断，客户端却按"全部复核过"展示，最后几组永远等不到结论。
 */
private const val AI_MAX_CANDS = 40

/**
 * 单组卡片：判据文案 + 每笔 Checkbox/TxRow + 组级全选。
 *
 * 为什么不复用首页的 TxRow 默认交互：这里的行是"证据展示"，点行本身不带动作
 * （勾选只能点 Checkbox），要看内容或改内容走右侧铅笔按钮 → [onEdit]。
 * 这样"勾选"和"编辑"两个动作不会互相误触。
 */
@Composable
private fun DuplicateGroupCard(
    section: DupSection,
    checkedIds: Set<String>,
    greyed: Boolean,
    onToggle: (String) -> Unit,
    onToggleAll: (Boolean) -> Unit,
    onEdit: (String) -> Unit,
    onIgnore: () -> Unit
) {
    val group = section.group
    val allChecked = group.txs.isNotEmpty() && group.txs.all { it.id in checkedIds }
    val sum = round2(group.txs.sumOf { it.amount })

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
    ) {
        Column(Modifier.padding(vertical = 6.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        (if (greyed) "已降级 · " else "") + group.reason,
                        fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        color = if (greyed) MaterialTheme.colorScheme.onSurfaceVariant else Amber
                    )
                    Text(
                        "${group.txs.size} 笔 · 合计 ¥${fmtAmount(sum)}",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                // 「不是重复」：用户判定这组是两次真实消费时的出口。
                // 必须持久化（只忽略这一组 id 组合、不删账），否则下次进来又出现＝处理没生效。
                Box(
                    Modifier
                        .defaultMinSize(minWidth = 64.dp, minHeight = 48.dp)
                        .clickable(role = Role.Button) { onIgnore() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("不是重复", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // 一组一次勾完：重复对一眼就能认出"这两笔是同一笔"，逐笔点两下太慢
                Box(
                    Modifier
                        .defaultMinSize(minWidth = 56.dp, minHeight = 48.dp)
                        .clickable(role = Role.Button) { onToggleAll(!allChecked) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (allChecked) "取消" else "全选",
                        fontSize = 12.sp, color = Primary
                    )
                }
            }

            // AI 结论只做展示、不改判据（本地 reason 始终是主口径）
            section.verdict?.let { v ->
                val text = when {
                    v.isDuplicate ->
                        "AI 复核：像同一笔被记了两次" + (if (v.reason.isNotBlank()) "（${v.reason}）" else "")
                    v.reason.isNotBlank() -> "AI 认为不像重复：${v.reason}"
                    else -> "AI 认为不像重复"
                }
                Text(
                    text,
                    fontSize = 12.sp,
                    color = if (v.isDuplicate) Amber else MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
                )
            }

            group.txs.forEach { tx ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // M3 Checkbox 自带 48dp 触摸区，这里再包一层是给整行定高，避免行高随复选框跳
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        Checkbox(
                            checked = tx.id in checkedIds,
                            onCheckedChange = { onToggle(tx.id) }
                        )
                    }
                    // 只读行：TxRow 的 enabled=false 不再注册点击（U4 的"假按钮"修法）
                    Box(Modifier.weight(1f)) {
                        TxRow(tx, enabled = false)
                    }
                    IconButton(onClick = { onEdit(tx.id) }) {
                        Icon(
                            Icons.Filled.Edit, "查看或修改这笔",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
