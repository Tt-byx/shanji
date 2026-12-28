package com.shanji.app.ui

import com.shanji.app.data.Ledgers

import android.content.Context
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.shanji.app.ui.common.IosAlert
import com.shanji.app.ui.common.IosBackTitle
import com.shanji.app.ui.common.IosCheckmark
import com.shanji.app.ui.common.IosFormSheetOverlay
import com.shanji.app.ui.common.IosGroup
import com.shanji.app.ui.common.IosSectionHeader
import com.shanji.app.ui.common.IosTextButton
import com.shanji.app.ui.common.IosToggle
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AiCallException
import com.shanji.app.data.AiClient
import com.shanji.app.data.AppStore
import com.shanji.app.data.Categories
import com.shanji.app.data.CategoryLearner
import com.shanji.app.data.SuggestionStore
import com.shanji.app.data.Tx
import com.shanji.app.data.UndoEntry
import com.shanji.app.data.UndoStore
import com.shanji.app.data.fmtAmount
import com.shanji.app.data.net.AiClassifyItem
import com.shanji.app.data.normalizeCatKey
import com.shanji.app.ui.theme.Amber
import com.shanji.app.ui.common.ButtonLabel
import com.shanji.app.ui.theme.Primary
import com.shanji.app.ui.theme.Red
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/** 本页范围：最近多少天内的支出账单（跨月，能覆盖 CSV/分享导入后遗留的历史误分类） */
private const val RECENT_DAYS = 60L

/**
 * 每批最多送多少笔：与服务端 AiService.CLASSIFY_MAX_ITEMS(30) 同口径。
 *
 * 为什么必须在客户端分批、而不是"提示一次最多 30 笔、只送前 30 笔"：
 * 服务端超限是**静默只处理前 30 笔**（不报错、只打日志），用户选了 60 笔只会拿到前 30 笔的建议，
 * 后 30 笔永远等不到结果，看起来就是"AI 漏了一半账单"。所以这里主动 chunk 分批调，
 * 每批 index 从 0 重新编号，最后按 txId 合并成一份建议列表。
 */
private const val MAX_BATCH = 30

/** UndoStore 里本页快照的 kind（见 data/UndoStore.kt 注释约定） */
private const val KIND_BULK_CATEGORY = "bulkCategory"

/**
 * 一条 AI 分类建议。
 *
 * 用 txId 做身份、不存下标：服务端只回 index，下标在分批/合并之后就失效了，
 * 而 txId 是账本里的稳定主键，审核、分组写回、撤销都靠它。
 */
private data class ClassifySuggestion(
    val txId: String,
    /** 快照字段：审阅期间账本回流（Room observeAll）不该让卡片内容跳动 */
    val merchant: String,
    val amount: Double,
    /** 出建议时的分类，只用于展示"当前「餐饮」→「购物」" */
    val oldCategory: String,
    /** 当前采纳的分类，用户可以在分类选择里改 */
    val suggested: String,
    /**
     * AI 最初的建议（N3 留痕用）。
     * 必须和 [suggested] 分开存：用户改分类时只覆盖 suggested，
     * 留痕要记的是"AI 说 X、用户最终选 Y"，两者相同则 accepted=true。
     */
    val aiSuggested: String,
    /** 默认采纳：AI 建议是"建议"不是"判决"，但默认值应该顺着用户的目的（他就是来归类的） */
    val accepted: Boolean = true
)

/**
 * 批量归类的撤销 payload 格式（手写、无依赖、人可读）：
 *
 * ```
 * tx_a1b2c3d4|dining
 * tx_e5f6a7b8|other
 * ```
 *
 * 每行 `<账单id>|<原分类key>`，行间 '\n' 分隔。
 *
 * 为什么不用 [UndoStore.encodeIds]：撤销语义是"把分类改回应用前的值"，
 * 只存 id 就把原值丢了，撤销只能全改成 other——等于用另一次破坏去"修复"上一次改写。
 * 为什么手写而不是 kotlinx.serialization：账单 id 是 `tx_` + 8 位十六进制、分类是固定 key，
 * 两者都不含 `|` 和换行，不需要任何转义；格式一眼能看懂，排查撤销问题不用再解一层 JSON。
 */
private fun encodeBulkUndo(pairs: List<Pair<String, String>>): String =
    pairs.joinToString("\n") { (id, cat) -> "$id|$cat" }

/** 解析失败/坏行直接跳过：快照坏了就当"没得撤"，绝不能在 Snackbar 回调里抛异常把 App 弄崩 */
private fun decodeBulkUndo(raw: String): List<Pair<String, String>> =
    raw.lineSequence()
        .mapNotNull { line ->
            val i = line.indexOf('|')
            if (i <= 0 || i == line.length - 1) null
            else line.substring(0, i) to line.substring(i + 1)
        }
        .toList()

/**
 * 写回 CategoryLearner 的专用协程域。
 *
 * 不能挂在页面的 rememberCoroutineScope 上：应用后调用方通常立刻 popBackStack，
 * 页面级协程随组合销毁被取消，"AI 建议写回学习规则"这件本该持久生效的事就被"返回"这个动作吃掉了，
 * 下次 AI 还在猜同一批商户。与 AppSnack 内部 scope 同一思路：跨页面存活的副作用不绑 UI 生命周期。
 */
private val learnScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * 批量归类建议页（调研文档 ②，v1.21 档二）。
 *
 * 为什么要单开一页、而不是塞进首页多选：一次拿 30 笔 AI 建议是"批处理"语义，
 * 结果必须逐条否决/改分类，跟"记一笔"完全不是一个交互模型；
 * 而如果把这批账单丢进 AI 对话让模型一次判，对话上下文会被直接顶爆（调研文档明确结论）。
 *
 * 交互分三段：
 * ① 选范围：默认列出最近 60 天支出账单，**默认勾选「其他」分类**的（这类最需要归类）；
 * ② 求建议：按每批 ≤30 笔分批调 [AiClient.classifyBatch]，带上本机学到的规则摘要；
 * ③ 审阅+应用：逐条保持/否决/改分类，应用时**按目标分类分组**、一组一条 UPDATE。
 *
 * 三个关键坑（调研文档点名）：
 * - 服务端只回 `index`、不回账单 id → index 是**本批内**的位置下标，必须按它回指 `chunk[index]`；
 * - AI 建议必须写回 [CategoryLearner]，不写回 AI 就永远是"第一次见这些商户"，不会变聪明；
 * - 撤销要还原**原分类**，所以 UndoStore.payload 存 id→原分类映射（格式见 [encodeBulkUndo]）。
 *
 * @param onApplied 本次已提交 n 笔分类写入。注意 Room 是**异步回流**（写库在 IO 协程，UI 靠
 *  observeAll 刷新），拿到回调时 txs 里的分类可能还没变——调用方只该用它弹提示/返回，
 *  不要立刻回读 txs 断言"已经改了"，否则会误判成失败。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BulkClassifyScreen(onBack: () -> Unit, onApplied: (Int) -> Unit) {
    val ctx = LocalContext.current
    // 跨页面存活的副作用（Snackbar 撤销回调、写学习规则）一律用 applicationContext：
    // 回调可能在 Activity 已重建之后才被点，拿旧 Activity 引用既漏内存也没必要。
    val appCtx = ctx.applicationContext
    // 页面级协程：返回上一页 = 取消正在跑的 AI 请求（用户主动放弃，不需要"取消确认"）
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    // 数据版本做 key 重算候选：账本回流（改一笔分类/新增账单）后候选与默认勾选都要跟着变。
    // 顺带用 version==0 判断"Room 还没回流第一帧"——启动瞬间进页时 txs 还是空的，
    // 这时不能显示"没有可归类的账单"，那是在骗用户。
    val dataVersion = AppStore.version.value
    val candidates = remember(dataVersion) {
        val from = System.currentTimeMillis() - RECENT_DAYS * 24L * 60L * 60L * 1000L
        AppStore.store.txs
            .filter { it.type == "expense" && it.ts >= from }
            .sortedByDescending { it.ts }   // 最近的在上，跟首页明细一致
    }

    // 勾选状态用"覆盖表"而不是"已选集合"：默认规则是"分类 = other 就勾上"，
    // 用覆盖表就不用等账单加载完再初始化选中集合（那样启动瞬间的空列表会把默认勾选固化成空），
    // 并且用户点过的那几笔才留记录，其余任何时候都按当前分类实时算。
    val pickedOverrides = remember { mutableStateMapOf<String, Boolean>() }
    fun isPicked(tx: Tx): Boolean = pickedOverrides[tx.id] ?: (tx.category == "other")

    val pickedTxs = candidates.filter { isPicked(it) }

    // 审阅阶段状态：AI 建议列表本身可变（逐条否决 / 改分类）
    val recs = remember { mutableStateListOf<ClassifySuggestion>() }
    var loading by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var noteMsg by remember { mutableStateOf<String?>(null) }
    var pickerTxId by remember { mutableStateOf<String?>(null) }   // 正在改分类的那一笔
    var confirming by remember { mutableStateOf(false) }           // 应用前二次确认

    val reviewing = recs.isNotEmpty()
    val kept = recs.filter { it.accepted }                          // 采纳的建议（含用户改过分类的）

    // 系统返回：与页头返回键同语义；有弹窗时让弹窗先吃掉返回（不然会连带退出整页）
    BackHandler(enabled = pickerTxId == null && !confirming) { onBack() }

    /**
     * 请求 AI 建议。
     *
     * 失败一定落到 [errorMsg]（红条 + 重试），绝不让界面停在"点了没反应"的状态：
     * 用户按了按钮，就必须要有个结果——要么建议，要么一句人话的原因。
     */
    fun fetchSuggestions() {
        if (loading || pickedTxs.isEmpty()) return
        val chosen = pickedTxs.toList()   // 快照：请求期间账本可能回流，别让请求内容半路变化
        loading = true
        progressText = ""
        errorMsg = null
        noteMsg = null
        recs.clear()
        scope.launch {
            if (Ledgers.offline) {
                try {
                    val suggestions = withContext(Dispatchers.Default) {
                        chosen.mapNotNull { tx ->
                            ensureActive()
                            val hour = Instant.ofEpochMilli(tx.ts).atZone(ZoneId.systemDefault()).hour
                            val learned = CategoryLearner.predict(appCtx, tx.merchant, tx.amount, hour, tx.accountId)
                            // 只有「其他」才用商户关键词补全，避免覆盖已归类的历史账单。
                            val category = learned ?: if (tx.category == "other" && tx.merchant.isNotBlank()) {
                                com.shanji.app.data.LocalParser.parse("${tx.merchant} ${tx.amount}元")?.category
                            } else null
                            val key = category?.let(::normalizeCatKey)?.takeIf {
                                it != "other" && it != tx.category && !Categories.isIncomeKey(it)
                            } ?: return@mapNotNull null
                            ClassifySuggestion(tx.id, tx.merchant, tx.amount, tx.category, key, aiSuggested = "")
                        }
                    }
                    if (suggestions.isEmpty()) noteMsg = "按本机习惯和商户关键词，暂时没有需要调整的分类。"
                    else recs.addAll(suggestions)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    errorMsg = "未能读取本机分类规则，请重试"
                } finally {
                    loading = false
                }
                return@launch
            }
            // 本机规则摘要（与 /parse 同格式）：让 AI 优先遵循用户已经养成的习惯
            val rules = runCatching { CategoryLearner.aiRules(appCtx) }.getOrDefault(emptyList())
            val batches = chosen.chunked(MAX_BATCH)
            val got = mutableListOf<ClassifySuggestion>()
            var failure: String? = null
            try {
                batches.forEachIndexed { bi, chunk ->
                    // 分批进度必须可见：4 批串行调 AI 要好几秒，只转圈会让用户以为卡死
                    progressText = if (batches.size <= 1) {
                        "正在分析 ${chunk.size} 笔账单…"
                    } else {
                        val from = bi * MAX_BATCH + 1
                        val to = bi * MAX_BATCH + chunk.size
                        "正在分析第 ${bi + 1}/${batches.size} 批（第 $from-$to 笔）…"
                    }
                    val items = chunk.mapIndexed { i, tx ->
                        // index 用**本批内**的位置下标（0..29）：服务端原样回传，业务 id 不出端
                        AiClassifyItem(
                            index = i,
                            merchant = tx.merchant,
                            amount = tx.amount,
                            accountId = tx.accountId
                        )
                    }
                    val resp = AiClient.classifyBatch(ctx, items, rules)
                    resp.forEach { r ->
                        // 按 index 回指本批账单（服务端已校验过，这里再兜一层防越界/负数）
                        val tx = chunk.getOrNull(r.index) ?: return@forEach
                        // 白名单二次收口：本页只做支出批量归类，收入分类 key 一律不收
                        val key = normalizeCatKey(r.category)
                            ?.takeIf { !Categories.isIncomeKey(it) }
                            ?: return@forEach
                        // AI 判"不用改"的不进审阅列表：否则用户要为几十条"本来就是对的"逐条点不采纳
                        if (key == tx.category) return@forEach
                        got += ClassifySuggestion(
                            txId = tx.id,
                            merchant = tx.merchant,
                            amount = tx.amount,
                            oldCategory = tx.category,
                            suggested = key,
                            // 原始建议单独留一份：用户后面改分类只会覆盖 suggested，不影响这里
                            aiSuggested = key
                        )
                    }
                }
            } catch (e: CancellationException) {
                // 用户返回上一页 → 协程取消，这是正常放弃而不是失败，别往已销毁的界面塞提示
                throw e
            } catch (e: AiCallException) {
                // 先分「AI 正忙」和「具体错误」：忙是服务端信号量满/上游限流，过一会儿重试往往就好，
                // 直接说"正忙"比抛一句 HTTP 429 有用；其它错误（断网/超时/参数）照实转述。
                failure = if (e.isBusy) {
                    "AI 正忙，稍后再试"
                } else {
                    e.message?.takeIf { it.isNotBlank() } ?: "AI 分析失败，请稍后重试"
                }
            } catch (e: Exception) {
                failure = e.message?.takeIf { it.isNotBlank() } ?: "AI 分析失败，请稍后重试"
            } finally {
                loading = false
                progressText = ""
            }

            // 部分批次成功也把结果给用户：第 2 批失败就把第 1 批白扔，等于让一次限流毁掉整轮工作
            if (got.isEmpty()) {
                errorMsg = failure
                if (failure == null) {
                    // 服务端对没把握的条目宁可不回（提示词里明确要求"不要猜"）→ 空结果不是错误
                    noteMsg = "AI 没给出需要调整的分类——选中的账单可能已经归好类了（拿不准的它不会硬猜）"
                }
            } else {
                recs.addAll(got.distinctBy { it.txId })
                if (failure != null) errorMsg = "$failure（已保留前 ${recs.size} 笔的建议）"
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)   // 建议到手给一次触觉反馈
            }
        }
    }

    /**
     * 应用当前采纳的建议。
     *
     * 顺序有讲究：**先落盘撤销快照，再改库**。反过来的话，进程在两次写之间被杀掉就只剩"分类改了、没法撤"。
     */
    fun applyNow() {
        val keep = recs.filter { it.accepted }
        if (keep.isEmpty()) return
        confirming = false

        // 原分类按"应用这一刻"回读：出了建议之后账本可能已经回流（别处改过分类、同步拉下新值），
        // 撤销要还原的是用户点下去那一瞬间的真实值，不是出建议那一刻的快照。
        val live = AppStore.store.txs.associateBy { it.id }
        val undoPairs = keep.mapNotNull { s -> live[s.txId]?.let { s.txId to it.category } }

        UndoStore.put(
            appCtx,
            UndoEntry(
                kind = KIND_BULK_CATEGORY,
                label = "批量归类 ${keep.size} 笔",
                payload = encodeBulkUndo(undoPairs),
                at = System.currentTimeMillis()
            )
        )

        // 按目标分类分组，一组一条 UPDATE：逐笔 update 会触发 N 次 Room 回流，
        // 选 30 笔时列表会一节一节地闪（HomeScreen 的批量入口同口径）。分组后最多 8 次写。
        keep.groupBy { it.suggested }.forEach { (cat, group) ->
            AppStore.store.setCategory(group.map { it.txId }, cat)
        }

        // 建议写回学习器（调研原话："不写回 CategoryLearner 就不会变聪明"）：
        // 记下 商户+金额+时段+账户 → 分类，下次 predict/aiRules 就能直接命中，不用再问 AI。
        // 放 IO：learn 每次都要读-改-写整份规则表（≤300 条 JSON），30 笔串在主线程够掉几帧；
        // 崩了也不该带走 App（IO 协程里的异常没人接）→ runCatching 兜住，学习失败只是"下次不够聪明"。
        learnScope.launch {
            runCatching {
                keep.forEach { s ->
                    val tx = live[s.txId] ?: return@forEach
                    val hour = Instant.ofEpochMilli(tx.ts).atZone(ZoneId.systemDefault()).hour
                    CategoryLearner.learn(
                        appCtx, tx.merchant, s.suggested,
                        amount = tx.amount, hour = hour, accountId = tx.accountId
                    )
                }
            }
        }

        // N3 留痕：把「AI 建议 → 用户最终选择」写进 ai_suggestion 表（只做统计，不参与归类）。
        // 用 learnScope 而不是页面 scope：applyNow 之后调用方立刻 popBackStack，页面 scope 会被取消，
        // 留痕写库必须跨页面存活——与上面写学习规则的理由完全相同。
        // 只记有 AI 建议的条目（本页 recs 全部来自 AI 回复）；用户改过分类的也照记，
        // accepted 由 SuggestionStore 按 aiSuggested == finalValue 自动算出。
        if (!Ledgers.offline) learnScope.launch {
            keep.forEach { s ->
                if (s.aiSuggested.isNotBlank()) {
                    SuggestionStore.record(
                        appCtx, s.merchant, s.amount, s.aiSuggested, s.suggested,
                        source = "classify", txId = s.txId
                    )
                }
            }
        }

        val n = keep.size
        // 清掉本页状态：分类已经变了，覆盖表里的"默认勾选"和这轮建议都不再成立；
        // 调用方若选择留在本页，看到的是新一轮干净的选范围界面。
        recs.clear()
        pickedOverrides.clear()
        errorMsg = null
        noteMsg = null
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)

        // onApplied 的语义：已提交 n 笔写入（异步回流，见 KDoc）。调用方据此弹提示/返回。
        onApplied(n)
        AppSnack.show(ctx, "已归类 $n 笔", "撤销") { undoBulkCategory(appCtx) }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp)
    ) {
        // ---------------- 页头 ----------------
        IosBackTitle("批量归类", onBack) {
            // 审阅阶段发现选错了 → 回到选范围（不丢账本数据，只是重新请求）
            if (reviewing) {
                IosTextButton("重新选") {
                    recs.clear(); pickerTxId = null; confirming = false
                    errorMsg = null; noteMsg = null
                }
            }
        }

        if (reviewing) {
            // ---------------- 审阅汇总 ----------------
            Text(
                "${recs.size} 笔建议，已选中 ${kept.size} 笔",
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold
            )
        } else {
            // ---------------- 选范围汇总 ----------------
            Text("已选 ${pickedTxs.size} 笔", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Row(
                Modifier.fillMaxWidth().padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "最近 $RECENT_DAYS 天支出共 ${candidates.size} 笔，默认勾选「其他」分类的",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 17.sp, modifier = Modifier.weight(1f)
                )
                // 60 天账单可能上百笔，全靠手点不现实；「全选/清空」都按 48dp 触控区做
                TextButton(
                    onClick = { candidates.forEach { pickedOverrides[it.id] = true } },
                    enabled = candidates.isNotEmpty(),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("全选", fontSize = 12.sp) }
                TextButton(
                    onClick = { candidates.forEach { pickedOverrides[it.id] = false } },
                    enabled = pickedTxs.isNotEmpty(),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("清空", fontSize = 12.sp) }
            }
        }

        // 全选都是非 other 分类时才提示：这时 AI 多半只会说"本来就是对的"，白花一次调用
        if (!Ledgers.offline && !reviewing && pickedTxs.isNotEmpty() && pickedTxs.none { it.category == "other" }) {
            BulkHintCard("建议只勾选「其他」分类的账单，AI 效果最好", Amber)
        }

        // 失败/部分失败：红条 + 重试，绝不让用户对着没反应的界面
        // （审阅阶段不给重试：重试会整轮重算，把用户已改的分类/否决冲掉，那时只当信息展示）
        errorMsg?.let { msg ->
            BulkHintCard(
                text = msg,
                color = MaterialTheme.colorScheme.error,
                actionLabel = if (!reviewing && pickedTxs.isNotEmpty() && !loading) "重试" else null,
                onAction = { fetchSuggestions() }
            )
        }
        // 中性提示（AI 没给出需要改的 / 部分失败后的补充说明）
        noteMsg?.let { BulkHintCard(it, Primary) }

        // ---------------- 列表区 ----------------
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 4.dp)) {
            when {
                // Room 还没回流第一帧：给"读取中"，不要给一句错误的空态
                dataVersion == 0 -> BulkCenterBlock("正在读取账单…", "")
                loading -> Column(
                    Modifier.fillMaxWidth().padding(top = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp, color = Primary)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        progressText.ifEmpty { "正在分析…" },
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "分析中可以返回上一页取消",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.outline
                    )
                }

                candidates.isEmpty() -> BulkCenterBlock(
                    "最近 $RECENT_DAYS 天没有可归类的支出账单",
                    "本页只处理支出账单，收入 / 转账 / 对账不参与批量归类。"
                )

                !reviewing -> LazyColumn(Modifier.fillMaxSize()) {
                    items(candidates, key = { it.id }) { tx ->
                        PickRow(tx = tx, picked = isPicked(tx)) {
                            pickedOverrides[tx.id] = !isPicked(tx)
                        }
                    }
                    // 懒加载 item 里只能有一个根节点，多节点会叠在同一位置 → 用 Column 收口
                    item {
                        Column {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                if (Ledgers.offline) "参考本机的分类习惯和商户关键词，确认后才改。"
                                else "AI 会参考你本机已学到的分类规则给建议，逐条确认后才改。",
                                fontSize = 11.sp, color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }
                    }
                }

                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(recs, key = { it.txId }) { s ->
                        SuggestionRow(
                            s = s,
                            onToggleAccept = {
                                val i = recs.indexOfFirst { it.txId == s.txId }
                                if (i >= 0) recs[i] = recs[i].copy(accepted = !recs[i].accepted)
                            },
                            onChangeCat = { pickerTxId = s.txId }
                        )
                    }
                    item { Spacer(Modifier.height(8.dp)) }
                }
            }
        }

        // ---------------- 底部主按钮（唯一主动作，恒定贴底） ----------------
        Spacer(Modifier.height(8.dp))
        if (reviewing) {
            Button(
                onClick = { confirming = true },
                enabled = kept.isNotEmpty(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    // 默认 disabled 色在浅底上几乎看不出禁用，显式换成灰底灰字，别让用户以为按钮坏了
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            ) {
                ButtonLabel(if (kept.isEmpty()) "没有可应用的（都关了采纳）" else "应用 ${kept.size} 笔")
            }
        } else {
            // 没勾任何账单时按钮置灰，但不能让用户猜「为什么点不动」→ 在按钮上方给一句原因
            if (pickedTxs.isEmpty() && candidates.isNotEmpty() && !loading) {
                Text(
                    "先勾选要归类的账单（「其他」分类已默认勾选）",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
                )
            }
            Button(
                onClick = { fetchSuggestions() },
                enabled = pickedTxs.isNotEmpty() && !loading,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        Modifier.size(16.dp), strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    if (loading) "分析中…" else if (Ledgers.offline) "查看本机分类建议" else "让 AI 建议分类",
                    fontSize = 16.sp, fontWeight = FontWeight.Medium
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }

    // ---------------- 分类选择弹窗（只能选支出分类） ----------------
    val picker = pickerTxId?.let { id -> recs.firstOrNull { it.txId == id } }
    if (picker != null) {
        IosFormSheetOverlay(
            title = "改成哪个分类",
            onDismiss = { pickerTxId = null }
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                IosSectionHeader("${picker.merchant} ¥${fmtAmount(picker.amount)}")
                IosGroup {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Categories.all.forEach { c ->
                                PickerChip(
                                    label = c.label,
                                    color = Color(c.color),
                                    selected = c.key == picker.suggested
                                ) {
                                    // 只改这一条的待写分类，不立刻写库
                                    val i = recs.indexOfFirst { it.txId == picker.txId }
                                    if (i >= 0) recs[i] = recs[i].copy(suggested = c.key)
                                    pickerTxId = null
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // ---------------- 应用前二次确认（诚实说明撤销的边界） ----------------
    if (confirming) {
        val dist = kept.groupBy { it.suggested }
            .entries.joinToString(" · ") { (cat, list) -> "${Categories.of(cat).label} ${list.size}" }
        IosAlert(
            title = "应用 ${kept.size} 笔分类？",
            message = dist,
            confirmText = "应用",
            onConfirm = { applyNow() },
            onDismiss = { confirming = false }
        )
    }
}

/**
 * 撤销一次批量归类：把每笔分类改回 payload 里记的原值。
 *
 * 三个必须有：
 * ① 只认 kind —— 用户在这之后又记了一笔，UndoStore 里已经是别的快照，撤销不能误伤别的操作；
 * ② [UndoStore.markRestored] 幂等 —— Snackbar 撤销回调可能连点，Activity 重建后也可能重放，
 *    同一条快照只允许执行一次（重放就是"改回去又改回来"，账目会莫名变化）；
 * ③ 分组写回 —— 和"应用"一样按分类分组，一组一条 UPDATE，不逐笔 update。
 *
 * 注意：写进 CategoryLearner 的规则**不回滚**（payload 只存分类，规则是另一份数据）——
 * 这一点已在应用前的确认弹窗里对用户说明，不在撤销时再补一句（那时用户只会看到"撤销成功"）。
 */
private fun undoBulkCategory(appCtx: Context) {
    val entry = UndoStore.peek(appCtx) ?: return          // 不存在或已过 5 分钟
    if (entry.kind != KIND_BULK_CATEGORY) return
    if (!UndoStore.markRestored(appCtx, entry)) return    // 已执行过，直接忽略
    val pairs = decodeBulkUndo(entry.payload)
    if (pairs.isEmpty()) return
    pairs.groupBy({ it.second }, { it.first }).forEach { (cat, ids) ->
        AppStore.store.setCategory(ids, cat)
    }
    AppSnack.show(appCtx, "已撤销批量归类（${pairs.size} 笔恢复原分类）")
}

/* ---------------- 本页私有小组件（都按 48dp 最小触控区做） ---------------- */

/** 可勾选的一行候选账单：整行可点（checkbox 只做视觉），点文字也能选中 */
@Composable
private fun PickRow(tx: Tx, picked: Boolean, onToggle: () -> Unit) {
    val cat = Categories.of(tx.category)
    Row(
        Modifier.fillMaxWidth()
            // toggleable 而不是 clickable：TalkBack 能读出"已选中/未选中"，语义比纯点击准
            .toggleable(value = picked, role = Role.Checkbox, onValueChange = { onToggle() })
            .background(
                if (picked) Primary.copy(alpha = 0.06f) else Color.Transparent,
                RoundedCornerShape(12.dp)
            )
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 勾选标记只画状态：点击全部交给整行 toggleable（role 也在行上），
        // 所以这里 onClick = null，保持"点框/点行"只有一条路径，和原来 onCheckedChange = null 等价。
        IosCheckmark(checked = picked)
        Box(
            // Cat.color 是 Long（见 Model.kt），要包成 Color 才能 copy(alpha)
            Modifier.size(38.dp).background(Color(cat.color).copy(alpha = 0.16f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                cat.label.take(1), fontSize = 15.sp,
                color = Color(cat.color), fontWeight = FontWeight.Medium
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                tx.merchant, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                "${cat.label} · ${AppStore.accounts.nameOf(tx.accountId)} · ${bulkDayLabel(tx.ts)}",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            "-¥${fmtAmount(tx.amount)}",
            fontSize = 14.sp, fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/** 一条待审阅的建议：商户/金额 + 当前分类 → 建议分类（可点改）+ 采纳开关 */
@Composable
private fun SuggestionRow(
    s: ClassifySuggestion,
    onToggleAccept: () -> Unit,
    onChangeCat: () -> Unit
) {
    val oldCat = Categories.of(s.oldCategory)
    val newCat = Categories.of(s.suggested)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    s.merchant, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "-¥${fmtAmount(s.amount)}",
                    fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "当前「${oldCat.label}」→ ",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SuggestionChip(newCat.label, Color(newCat.color), onChangeCat)
            }
        }
        Spacer(Modifier.width(8.dp))
        // 「采纳」开关：默认开。关掉 = 这一笔不采纳（顶部"N 笔建议"不减，只有在应用时不计入），
        // 这样用户改主意随时能开回来，不会像"删除行"那样一去不回。
        Column(
            modifier = Modifier.heightIn(min = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // 这一行是「开关在上、状态文字在下」的竖排，不是标签+开关整行，所以用独立 IosToggle 而不是 IosSwitchRow
            IosToggle(
                checked = s.accepted,
                onChange = { onToggleAccept() }
            )
            Text(
                if (s.accepted) "采纳" else "不采纳",
                fontSize = 11.sp,
                color = if (s.accepted) MaterialTheme.colorScheme.onSurfaceVariant else Red
            )
        }
    }
}

/** 建议分类高亮 chip（可点 → 打开分类选择） */
@Composable
private fun SuggestionChip(label: String, color: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 48.dp)   // 视觉是小 chip，触控区按 48dp 抬
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = color,
            modifier = Modifier
                .background(color.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

/** 分类选择弹窗里的 chip：选中 = 实心分类色 */
@Composable
private fun PickerChip(label: String, color: Color, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .background(
                    if (selected) color else MaterialTheme.colorScheme.surfaceVariant,
                    RoundedCornerShape(999.dp)
                )
                .padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}

/** 顶部提示条（错误红 / 中性蓝 / 提醒橙）；可带一个文字动作（如「重试」） */
@Composable
private fun BulkHintCard(
    text: String,
    color: Color,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp)
            // 用主色 10% 透明底而不是固定浅色底：深色主题下浅色底会变成一块刺眼的亮斑
            .background(color.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
            .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text, fontSize = 12.sp, color = color, lineHeight = 17.sp,
            modifier = Modifier.weight(1f).padding(vertical = 4.dp)
        )
        if (actionLabel != null && onAction != null) {
            Box(
                Modifier.heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClick = onAction)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(actionLabel, fontSize = 12.sp, color = color, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/** 居中空态/加载态文本块 */
@Composable
private fun BulkCenterBlock(title: String, subtitle: String) {
    Column(
        Modifier.fillMaxWidth().padding(top = 48.dp, start = 4.dp, end = 4.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Text(title, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
        if (subtitle.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                subtitle, fontSize = 12.sp, lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 列表里的日期标签（60 天跨月，带月份更清楚）；用系统时区，与记账时间戳同源 */
private fun bulkDayLabel(ts: Long): String {
    val d = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault())
    return "${d.monthValue}月${d.dayOfMonth}日"
}
