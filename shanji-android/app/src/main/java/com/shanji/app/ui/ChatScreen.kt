package com.shanji.app.ui

import com.shanji.app.data.MealHabits
import androidx.compose.material.icons.outlined.Schedule

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import com.shanji.app.data.budgetProposal
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import com.shanji.app.ui.common.IosAlert
import com.shanji.app.ui.common.IosDivider
import com.shanji.app.ui.common.IosFormSheetOverlay
import com.shanji.app.ui.common.IosGroup
import com.shanji.app.ui.common.IosRow
import com.shanji.app.ui.common.IosSectionHeader
import com.shanji.app.ui.common.IosTextFieldRow
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AiTools
import com.shanji.app.data.AppStore
import com.shanji.app.data.BudgetApply
import com.shanji.app.data.Categories
import com.shanji.app.data.ChatStore
import com.shanji.app.data.ChatStreamManager
import com.shanji.app.data.Ledger
import com.shanji.app.data.fmtAmount
import com.shanji.app.data.toLocalDateTime
import com.shanji.app.data.net.AiAction
import com.shanji.app.data.net.AiChatMsg
import com.shanji.app.data.net.AiChatReq
import com.shanji.app.ui.common.IosPageTitle
import com.shanji.app.ui.common.AiBadge
import com.shanji.app.ui.common.AiFailBanner
import com.shanji.app.ui.common.ChipFlow
import com.shanji.app.ui.theme.Primary
import com.shanji.app.ui.theme.PrimaryDeep
import com.shanji.app.ui.theme.Red
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import java.time.YearMonth

private data class ChatItem(
    val id: String,
    val role: String,       // user | assistant | error（T-5：失败态，渲染成一行提示 + 重试）
    val text: String,
    val streaming: Boolean = false  // 生成中：尾部显示闪烁光标 ▍
)

/**
 * v1.34：改账/删账待确认项已迁到 [com.shanji.app.data.PendingConfirm] 并落 SharedPreferences，
 * 这里保留短别名，页面内代码不用到处写全限定名。
 */
private typealias TxPatch = com.shanji.app.data.PendingTxPatch
private typealias PendingDelete = com.shanji.app.data.PendingTxDelete


/** DeepSeek 偶发把换行转成字面 &#10;（可能跨 chunk），显示/入库前统一还原 */
private fun cleanText(s: String): String =
    s.replace("&#10;", "\n").replace("&amp;", "&")

/**
 * v1.31 #13：审计写入用**不随页面销毁取消**的 scope。
 * ChatScreen 的 rememberCoroutineScope 在切 Tab 时会被取消，确认/落库后立刻切走就可能丢审计。
 */
private val auditIo = kotlinx.coroutines.CoroutineScope(
    kotlinx.coroutines.SupervisorJob() + Dispatchers.IO
)

/**
 * v1.39：工具二轮 follow-up 用**进程级** scope，不再用页面 scope。
 * 原来 runFollowUp 里是 `scope.launch`（rememberCoroutineScope）：用户「改完账立刻切 Tab」时
 * 页面销毁 → 协程被取消 → 动作已经执行了，AI 的结论却永远不来；而动作行早被 consumeAct 消费，
 * 也不会补发，界面上就是「做了但没人说话」。
 * 用 Main.immediate 而不是 IO：二轮里要写 Compose 状态（items / startPending / toolRound），
 * 这些必须在主线程做；DB 调用本来就已经各自 withContext(Dispatchers.IO)。
 */
private val followUpScope = kotlinx.coroutines.CoroutineScope(
    kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate
)

/** [系统] 开头是查账回传的内部消息：只进 AI 上下文，不上屏 */
private fun visible(msgs: List<com.shanji.app.data.db.ChatMessageEntity>): List<com.shanji.app.data.db.ChatMessageEntity> =
    msgs.filterNot { it.role == "user" && it.content.startsWith("[系统]") }

/**
 * A-12：发给模型的历史粗上限——最多最近 20 条（ChatStore.WINDOW 之外再兜一层，防上游改动撑爆提示词）。
 * 置顶的长期记忆摘要行（role=system）不占配额、也不被挤掉，只裁中间的对话消息。
 */
private fun capMemory(mem: List<Pair<String, String>>): List<Pair<String, String>> = when {
    mem.size <= 20 -> mem
    mem.first().first == "system" -> listOf(mem.first()) + mem.drop(1).takeLast(19)
    else -> mem.takeLast(20)
}

/** 两个商户名是否同一商户（与服务端 nameMatches 同口径：精确或互为包含，短于 2 字不比包含，防「茶」误配） */
private fun sameMerchant(a: String, b: String): Boolean {
    val x = a.trim().lowercase()
    val y = b.trim().lowercase()
    if (x.isEmpty() || y.isEmpty()) return false
    if (x == y) return true
    return x.length >= 2 && y.length >= 2 && (x.contains(y) || y.contains(x))
}

// ===== 流式段落批次揭示：安全切割点（绝不腰斩代码块/表格）=====

private const val REVEAL_MIN = 120 // 批次最小字符数（避免碎批；短回复由流结束 flush 兜底）
private val RE_HEAD = Regex("""^#{1,6}\s+.*$""")
private val RE_BULLET = Regex("""^[-*+]\s+.*$""")
private val RE_ORDERED = Regex("""^\d+[.)]\s+.*$""")

private fun lineStartAt(text: String, pos: Int): Int =
    if (pos <= 0) 0 else text.lastIndexOf('\n', pos - 1) + 1

/** [pos] 所在位置是否处于未闭合的 ``` 围栏内（按行首围栏标记计数） */
private fun fenceOpenAt(text: String, pos: Int): Boolean {
    var depth = 0
    var p = 0
    val limit = lineStartAt(text, pos)
    while (p < limit) {
        val e = text.indexOf('\n', p).let { if (it == -1 || it > limit) limit else it }
        if (text.substring(p, e).trimStart().startsWith("```")) depth++
        if (e >= limit) break
        p = e + 1
    }
    return depth % 2 == 1
}

/** 行类型（空行0/围栏1/标题2/分割线3/引用4/无序5/有序6/表格7/段落8） */
private fun lineKind(t: String): Int = when {
    t.isEmpty() -> 0
    t.startsWith("```") -> 1
    t.startsWith("|") -> 7
    t.startsWith(">") -> 4
    RE_BULLET.matches(t) -> 5
    RE_ORDERED.matches(t) -> 6
    RE_HEAD.matches(t) -> 2
    t == "---" || t == "***" || t == "___" -> 3
    else -> 8
}

/** cur 行是否相对 prev 行开启新解析块（同类延续的列表/引用/表格/段落不切） */
private fun isBlockBoundary(prev: Int, cur: Int): Boolean {
    if (cur == 0 || prev < 0) return false
    if (prev == 0) return true // 空行后 → 新块
    if (prev == cur && cur in intArrayOf(4, 5, 6, 7, 8)) return false
    return true
}

/** 句末位置：返回 [from,end) 内第一个句末标点（含后随右引号）之后的下标；无 → -1 */
private fun sentenceEndIn(text: String, from: Int, end: Int): Int {
    var i = from
    while (i < end) {
        val c = text[i]
        val cjk = c == '。' || c == '！' || c == '？' || c == '…' || c == '‼'
        val ascii = c == '.' || c == '!' || c == '?'
        if (cjk || ascii) {
            if (ascii) {
                val nx = if (i + 1 < end) text[i + 1] else '\n'
                if (!nx.isWhitespace() && nx != '"' && nx != '\'' && nx != '”' && nx != '’') { i++; continue }
            }
            var j = i + 1
            while (j < end && (text[j] == '"' || text[j] == '\'' || text[j] == '”' || text[j] == '’' ||
                        text[j] == '）' || text[j] == ')' || text[j] == '』' || text[j] == '」')) j++
            return j
        }
        i++
    }
    return -1
}

/** 句末切割的行内构造平衡检查：不切开 `code`、**bold**、[link](...) */
private fun inlineBalanced(text: String, from: Int, cut: Int): Boolean {
    if (cut <= from) return true
    val seg = text.substring(from, cut)
    if (seg.count { it == '`' } % 2 != 0) return false
    if (seg.count { it == '*' } % 2 != 0) return false
    if (seg.split("**").size % 2 == 0) return false // "**" 出现奇数次
    val lb = seg.lastIndexOf('[')
    if (lb >= 0) {
        val close = seg.indexOf(']', lb)
        if (close < 0) return false           // [ 未闭合
        if (close == seg.length - 1 || seg[close + 1] != '(') return false // ] 后无 ( → 链接跨切点
        if (seg.indexOf(')', close) < 0) return false // (url 未闭合
    }
    return true
}

/**
 * 流式批次切割点：从 [from]（行首或句末）起找第一个安全边界。
 * 规则：绝不切开 ``` 围栏与表格（整块揭示）；优先块边界（空行/构造行），句末兜底；
 * 批次不小于 [REVEAL_MIN]；流结束时无边界则 flush 全量。null = 暂无边界（继续攒批）。
 */
private fun nextRevealCut(text: String, from: Int, streamDone: Boolean): Int? {
    val n = text.length
    if (from >= n) return null
    fun eol(p: Int): Int { val i = text.indexOf('\n', p); return if (i == -1) n else i }

    // A. 围栏内 → 只等闭合行（闭合后跳过尾随空行切到内容行首）
    if (fenceOpenAt(text, from)) {
        var p = lineStartAt(text, from)
        while (p < n) {
            val e = eol(p)
            if (text.substring(p, e).trimStart().startsWith("```")) {
                var q = e + 1
                while (q < n && text.substring(q, eol(q)).trim().isEmpty()) q = eol(q) + 1
                return if (q > from && q < n) q else if (streamDone) n else null
            }
            p = e + 1
        }
        return if (streamDone) n else null
    }

    // B. 表格行中 → 等表格结束（跳到表格外第一个内容行）
    val lsFrom = lineStartAt(text, from)
    if (text.substring(lsFrom, eol(lsFrom)).trimStart().startsWith("|")) {
        var p = lsFrom
        while (p < n && text.substring(p, eol(p)).trimStart().startsWith("|")) p = eol(p) + 1
        val q = run {
            var i = p
            while (i < n && text.substring(i, eol(i)).trim().isEmpty()) i = eol(i) + 1
            i
        }
        return if (q > from && q < n) q else if (streamDone) n else null
    }

    // C. 逐行扫描：围栏/表格整块跳过；块边界优先，句末兜底
    var fromLs = lsFrom
    var fence = fenceOpenAt(text, fromLs)
    if (text.substring(fromLs, eol(fromLs)).trimStart().startsWith("```")) fence = !fence
    var prevKind = lineKind(text.substring(fromLs, eol(fromLs)).trim())
    var blockCut = -1
    var sentCut = -1

    // from 所在行剩余部分的句末（仅普通段落行）
    val fe = eol(fromLs)
    if (prevKind == 8 && fe > from) {
        val s0 = sentenceEndIn(text, from, fe)
        if (s0 in (from + REVEAL_MIN)..fe && inlineBalanced(text, from, s0)) sentCut = s0
    }

    var p = fe + 1
    while (p < n && (blockCut < 0 || sentCut < 0)) {
        val e = eol(p)
        val t = text.substring(p, e).trim()
        val kind = lineKind(t)

        if (fence) {
            if (kind == 1) { fence = false; prevKind = 1 }
            p = e + 1
            continue
        }
        if (kind == 1) { // 围栏开栏行：其行首是安全边界（代码块整体留给下一批）
            if (p > from && blockCut < 0 && isBlockBoundary(prevKind, kind) && p - from >= REVEAL_MIN) {
                blockCut = p
                if (blockCut - from <= 400) return blockCut
            }
            fence = true
            prevKind = kind
            p = e + 1
            continue
        }
        if (kind == 7) { // 表格块：跳到表格外
            var q = p
            while (q < n && text.substring(q, eol(q)).trimStart().startsWith("|")) q = eol(q) + 1
            if (q >= n) { p = n; continue }
            if (q > from && blockCut < 0 && isBlockBoundary(prevKind, 7) && q - from >= REVEAL_MIN) {
                blockCut = q
                if (blockCut - from <= 400) return blockCut
            }
            p = q
            prevKind = 7
            continue
        }

        // 普通/标题/列表/引用/分割线行
        if (p > from && blockCut < 0 && kind != 0 && isBlockBoundary(prevKind, kind) && p - from >= REVEAL_MIN) {
            blockCut = p
            if (blockCut - from <= 400) return blockCut
        }
        // 句末候选（仅段落行）
        if (kind == 8 && sentCut < 0) {
            val scanFrom = maxOf(p, from)
            val s = sentenceEndIn(text, scanFrom, e)
            if (s >= 0 && s - from >= REVEAL_MIN && inlineBalanced(text, from, s)) sentCut = s
        }
        prevKind = kind
        p = e + 1
    }

    if (blockCut >= 0 && blockCut - from <= 400) return blockCut
    if (sentCut >= 0) return sentCut
    if (blockCut >= 0) return blockCut
    return if (streamDone) n else null
}

/** 滚到底（即时）：先等 items 变更完成布局，再定位末项并把高于视口的底边补进来 */
private suspend fun LazyListState.scrollToBottom() {
    delay(32) // 等两帧：items 变更 → 重组 → 布局，避免用到陈旧 totalItemsCount
    val total = layoutInfo.totalItemsCount
    if (total == 0) return
    scrollToItem(total - 1)
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return
    if (com.shanji.app.BuildConfig.DEBUG) android.util.Log.d(
        "SHANJI",
        "scrollToBottom target=${total - 1} nowLastIdx=${last.index} " +
            "lastEnd=${last.offset + last.size} viewportEnd=${info.viewportEndOffset}"
    )
    val excess = (last.offset + last.size) - info.viewportEndOffset
    if (excess > 0) scrollBy(excess.toFloat())
}

/** 滚到底（平滑）：发送消息 / 点「回到底部」用 */
private suspend fun LazyListState.animateScrollToBottom() {
    delay(32)
    val total = layoutInfo.totalItemsCount
    if (total == 0) return
    animateScrollToItem(total - 1)
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return
    val excess = (last.offset + last.size) - info.viewportEndOffset
    if (excess > 0) animateScrollBy(excess.toFloat())
}

/** 对话里 AI 要记的一笔（C-1：一次可能多笔，必须逐笔让用户确认） */
data class AiTxDraft(
    val amount: Double,
    val merchant: String,
    val category: String,
    val type: String,
    /** D2（v1.30）：预填记账对应的 tool_call id；用户保存→accepted、关掉→rejected */
    val callId: String = ""
)

/**
 * C-6：发给模型的上下文硬上限（字符数）。
 * 长对话里「最近 20 笔 + 6 个月 + 12 条习惯」能把提示词顶到上万字符，
 * 既拖慢首字、也容易撞上游的请求体上限（撞了就是 400，用户只看到「没查成」）。
 * 固定段先拼，剩下的预算才给动态笔数，最后兜底截断到整行。
 */
private const val MAX_CONTEXT_CHARS = 6000

/**
 * v1.25 多步循环上限：模型自己决定下一步做什么，但最多再跑 3 轮工具调用（防死循环）。
 * 每轮都会带 tool 结果回灌，模型可以「查完再查 / 查完再算 / 算完再记」。
 */
private const val MAX_TOOL_ROUNDS = 3

/**
 * AI 问账本 tab：DeepSeek 风格 —— 欢迎态居中大标题+建议 chips，
 * 后台流式（ChatStreamManager 全局管理，切会话/最小化不断流）+ 本地记忆 + 会话管理，
 * 吸底滚动（贴底跟随、用户上翻不打断、「回到底部」悬浮按钮）。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    // C-4：当前浏览月份（用户可能在看历史月）。只是上下文锚点，不决定「今天」是哪天
    viewYm: java.time.YearMonth,
    onAddTx: (List<AiTxDraft>) -> Unit,
    onEditTx: (id: String) -> Unit = {},
    // v1.22：Agent 待办入口（待办数 > 0 时页头显示「待办 N」）
    todoCount: Int = 0,
    onOpenTodo: () -> Unit = {},
    /** v1.29 技能运行：外部递进来的提示词，会话就绪后自动发出一次 */
    autoPrompt: String? = null,
    onAutoPromptConsumed: () -> Unit = {},
    /** v1.36 技能运行记录：外部指定要打开的会话（技能固定会话），一次性消费 */
    initialConvId: String? = null,
    initialConvTitle: String = "技能",
    onInitialConvConsumed: () -> Unit = {},
    /** v1.31 #8/#9：把当前会话 id 报给宿主，待确认项按会话隔离 */
    onConversationChanged: (String?) -> Unit = {}
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val items = remember { mutableStateListOf<ChatItem>() }
    var convId by remember { mutableStateOf<String?>(null) }
    // v1.36：会话消息首次加载完成的 id。自动发送必须等它 —— 否则 send() 先加进内存的
    // 用户气泡会被加载协程的 items.clear() 抹掉（技能一键运行踩到过）。
    var loadedConvId by remember { mutableStateOf<String?>(null) }
    var draft by androidx.compose.runtime.saveable.rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue())
    }
    val composer = remember { FocusRequester() }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    var proposedBudget by remember { mutableStateOf<com.shanji.app.data.BudgetProposal?>(null) }
    proposedBudget?.let { ProposalDialog(it) { proposedBudget = null } }
    var startPending by remember { mutableStateOf(false) } // POST /chat/task 进行中
    // v1.25：本轮已跑了几次工具调用（0 = 首轮还没执行工具）。超过 MAX_TOOL_ROUNDS 就收束成纯对话轮。
    var toolRound by remember { mutableStateOf(0) }
    var showHistory by remember { mutableStateOf(false) }   // 历史抽屉：挂载标志（含退场动画期）
    var drawerOpen by remember { mutableStateOf(false) }    // 抽屉动画目标态
    var renameTarget by remember { mutableStateOf<com.shanji.app.data.db.ConversationEntity?>(null) }
    // U3：删除会话/消息先确认，误触不再直接丢整段对话
    var confirmDelConv by remember { mutableStateOf<com.shanji.app.data.db.ConversationEntity?>(null) }
    var confirmDelMsg by remember { mutableStateOf<ChatItem?>(null) }
    // A-04/B-3：AI 改账/删账必须先弹确认再落库（写操作不能只凭模型一句话执行）。
    // v1.34：队列本身在 PendingConfirm（SharedPreferences 落盘），这里直接引用全局状态，
    // 切 Tab 后 ChatScreen 被销毁重建、甚至进程被杀，待确认项都还在。
    val pendingTxUpdates = com.shanji.app.data.PendingConfirm.txUpdates
    val pendingTxDeletes = com.shanji.app.data.PendingConfirm.txDeletes
    // D5（v1.30）：预算确认项投递到全局投递箱，由 MainActivity 渲染弹层（这里渲染不出来）
    var renameText by remember { mutableStateOf("") }
    // 长按气泡 → 底部操作表（复制 / 删除）
    var sheetTarget by remember { mutableStateOf<ChatItem?>(null) }
    // 溯源/卡片「看明细」→ 底部弹层（category/month/keyword 过滤，null = 关闭）
    var traceQuery by remember { mutableStateOf<Map<String, String>?>(null) }
    val haptics = LocalHapticFeedback.current
    val clipboard = LocalClipboardManager.current
    // reduced-motion：开发者选项「动画时长缩放=关闭」≈ 系统级减弱动态效果
    val reducedMotion = remember(ctx) {
        runCatching {
            android.provider.Settings.Global.getFloat(
                ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f
            ) == 0f || android.provider.Settings.Global.getFloat(
                ctx.contentResolver, android.provider.Settings.Global.TRANSITION_ANIMATION_SCALE, 1f
            ) == 0f
        }.getOrDefault(false)
    }
    val persona = remember {
        ctx.getSharedPreferences("shanji_prefs", android.content.Context.MODE_PRIVATE)
            .getString("ai_persona", null)
    }
    val listState = rememberLazyListState()
    // 流式段落批次揭示：bubbleId → 批次切割点列表（各批文本互不合并，旧批永不重排 → 零跳动）。
    // 放在页面级（而非气泡内 remember），滚动/重组导致 item 重建也不丢进度。
    val batchCuts = remember { androidx.compose.runtime.snapshots.SnapshotStateMap<String, List<Int>>() }
    // 已定稿批次数（淡入完成）；最后一段 [settled, cuts.size) 为淡入中
    val batchSettled = remember { androidx.compose.runtime.snapshots.SnapshotStateMap<String, Int>() }
    // 已删除消息 id：防止流快照把长按删除的消息重新加回列表
    val deletedIds = remember { mutableSetOf<String>() }
    // UI#13：用户点了「停止」的消息 id。ChatStreamManager 没有取消能力（见 stopStreaming），
    // 所以只是本地下闸：这些任务后续的 delta / 终态不再写回气泡，气泡冻结在停止那一刻
    val stoppedIds = remember { mutableStateListOf<String>() }
    // 停止后的一行轻提示；发新消息 / 切会话即清
    var showStoppedHint by remember { mutableStateOf(false) }

    // ===== 吸底滚动状态（规则1：贴底判定 = 末项底边距视口底边 ≤ 阈值）=====
    val density = LocalDensity.current
    val bottomThresholdPx = with(density) { 72.dp.toPx() } // 规则建议 50~80px
    val dragThresholdPx = with(density) { 48.dp.toPx() }   // 抽屉手势阈值（48dp）
    var isAtBottom by remember { mutableStateOf(true) }

    // 快照订阅（规则2：流管理器与视图解耦，UI 只是订阅者之一）
    val snapshots by ChatStreamManager.snapshots.collectAsState()
    // UI#13：用户已「停止」的消息不再算忙 —— 否则服务端任务跑完前输入框一直禁用，停了个寂寞
    val busy = startPending || snapshots.values.any {
        it.conversationId == convId && it.status == ChatStreamManager.Status.STREAMING &&
            it.messageId !in stoppedIds
    }
    // v1.22.1：只有「真的有回复在流」时才需要 100ms 贴底跟随。原来轮询常开，
    // 键盘弹出/收起时仍在每 100ms 读一次 LazyList 的 layoutInfo，会和输入法动画抢主线程
    // （真机表现为键盘一动就一顿一顿）。空闲时直接退出，发消息时随 hasStreaming 自动重启。
    val hasStreaming = snapshots.values.any { it.status == ChatStreamManager.Status.STREAMING }

    /**
     * UI#13：停止当前会话正在生成的回复。
     *
     * ChatStreamManager 里没有 cancel/stop 一类的公开方法，而且它的设计前提是
     * 「生成任务归属服务端，客户端断开不取消生成」——它只负责读流 + 幂等落库，
     * 没有对外中断入口；本次又不允许改它，所以这里退化成纯 UI 下闸：
     * - 把当前会话所有流式任务的 messageId 记进 [stoppedIds]，之后快照里的 delta / 终态
     *   一律不再写回气泡，气泡冻结在按下「停止」的那一刻；
     * - 服务端任务仍会跑完，ChatStreamManager 还会把完整回复落进 Room，
     *   所以下次切回该会话从数据库读到的仍是完整内容（这一层本地拦不住，只能保证当前界面不乱跳）；
     * - 用户主动停的不算失败：不写 role="error"、不给错误文案，只给一行「已停止」轻提示。
     */
    fun stopStreaming() {
        val ids = snapshots.values.filter {
            it.conversationId == convId && it.status == ChatStreamManager.Status.STREAMING
        }.map { it.messageId }
        if (ids.isEmpty()) return
        ids.forEach { id -> if (id !in stoppedIds) stoppedIds.add(id) }
        showStoppedHint = true
    }

    /** 规则1：当前是否贴底。最后一项可见且其底边距视口底边 ≤ 阈值（含内容不足一屏） */
    fun atBottomNow(): Boolean {
        val info = listState.layoutInfo
        val last = info.visibleItemsInfo.lastOrNull() ?: return true
        if (last.index != info.totalItemsCount - 1) return false
        return (last.offset + last.size) - info.viewportEndOffset <= bottomThresholdPx
    }

    // 规则1+6：只在「滚动停止」瞬间评估贴底（防抖：内容增长不触发滚动 → 不会把
    // 跟随中的用户误判为上翻；也不逐帧计算）。用户拖拽/惯性结束都会走到这里。
    LaunchedEffect(listState) {
        var wasScrolling = false
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (wasScrolling && !scrolling) isAtBottom = atBottomNow()
            wasScrolling = scrolling
        }
    }

    // 规则2/3/6：贴底跟随轮询（100ms 节流，不逐帧强制 layout；贴底才跟随，
    // 用户上翻后 isAtBottom=false 即停，手势/动画进行中绝不打断）
    LaunchedEffect(listState, hasStreaming) {
        // 空闲（没有流式回复）时不需要跟随：键盘开合、滚动历史都不该触发强制贴底
        if (!hasStreaming) return@LaunchedEffect
        while (true) {
            delay(100)
            if (!isAtBottom || items.isEmpty()) continue
            if (listState.isScrollInProgress) continue
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            val needScroll = last == null || last.index < info.totalItemsCount - 1 ||
                (last.offset + last.size) > info.viewportEndOffset + 1
            if (needScroll) listState.scrollToBottom()
        }
    }

    /**
     * 近 6 个月 + 最近 N 笔 + 预算/周期状态（给 AI 的数字必须来自本机，禁止编造）。
     * C-4：补上「用户目标」与「当前浏览月份」——用户翻到历史月再说「这个月」时，模型才有得可依。
     * C-6：整段受 [MAX_CONTEXT_CHARS] 约束：固定段先拼，剩下的预算才给「最近 N 笔」，
     *       习惯规则在体积超标时降档，最后兜底截断到整行——防长对话把请求顶爆。
     */
    fun monthContext(viewYm: java.time.YearMonth): String {
        val txs = AppStore.store.txs
        val now = YearMonth.now()
        val meals = MealHabits(txs)
        val sb = StringBuilder()
        // ===== 固定段：先拼不随对话增长的锚点信息 =====
        // A-06：日期锚点/账户/今日与本月已花——缺了它 AI 答不了「昨天花了多少」「我微信花了多少」；
        // 数值全部取自本机 Ledger/AppStore 真实数据，不让模型自己编
        val today = java.time.LocalDate.now()
        val weekCn = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")[today.dayOfWeek.value - 1]
        val todaySpend = txs.filter {
            it.type == "expense" && toLocalDateTime(it.ts).toLocalDate() == today
        }.sumOf { it.amount }
        sb.append("[今天] $today $weekCn · 今日已花¥${fmtAmount(todaySpend)}")
            .append(" · 本月已花¥${fmtAmount(Ledger.monthSummary(txs, now).expense)}\n")

        // v1.29 预消费拦截（调研 §三 机会 6）：把「当前节奏 + 还能花多少」注入上下文。
        // 模型才能回答「照这样花月底会超吗」「这个月还能花多少」——这类数不该让用户自己算。
        run {
            val monthExpense = Ledger.monthSummary(txs, now).expense
            if (monthExpense > 0) {
                val fc = com.shanji.app.data.SpendForecast.of(now, monthExpense, AppStore.budgets.total(), today, AppStore.recurring.list.toList())
                sb.append("[节奏] ").append(com.shanji.app.data.SpendForecast.aiLine(fc)).append('\n')
            }
        }
        val accounts = AppStore.accounts.list
        if (accounts.isNotEmpty()) {
            // 账户余额与账户页同源（Ledger.accountBalance），AI 报的数就是用户看到的数
            sb.append("[账户] ").append(accounts.joinToString("、") {
                "${it.name}¥${fmtAmount(Ledger.accountBalance(it, txs))}"
            }).append('\n')
        }
        sb.append("[近6个月]\n")
        for (i in 5 downTo 0) {
            val ym = now.minusMonths(i.toLong())
            val s = Ledger.monthSummary(txs, ym)
            sb.append("${ym}: 支出¥${fmtAmount(s.expense)} 收入¥${fmtAmount(s.income)}\n")
        }
        val cats = Ledger.categoryBreakdown(Ledger.monthTx(txs, now)).take(5)
        if (cats.isNotEmpty()) {
            sb.append("本月分类：")
                .append(cats.joinToString("、") { "${it.cat.label}¥${fmtAmount(it.amount)}" }).append('\n')
        }
        val budgets = AppStore.budgets
        if (budgets.list.isNotEmpty()) {
            sb.append("[预算] 总预算¥${fmtAmount(budgets.total())}")
            budgets.list.filter { it.scope == "category" }.forEach {
                sb.append(" ${Categories.of(it.category).label}¥${fmtAmount(it.amount)}")
            }
            val used = Ledger.monthSummary(txs, now).expense
            sb.append("，本月已花¥${fmtAmount(used)}\n")
        }
        val recurring = AppStore.recurring.list.filter { it.enabled }
        if (recurring.isNotEmpty()) {
            sb.append("[周期账单] ").append(recurring.joinToString("；") {
                "每月${it.dayOfMonth}号 ${it.merchant}¥${fmtAmount(it.amount)}"
            }).append('\n')
        }
        // C-4：用户目标（设置页填的长期目标；没填则整行省略，别让模型对着空值瞎猜）
        val goal = ctx.getSharedPreferences("shanji_prefs", android.content.Context.MODE_PRIVATE)
            .getString("ai_user_goal", "")?.trim().orEmpty()
        if (goal.isNotEmpty()) {
            sb.append("[用户目标] ").append(goal).append('\n')
        }
        // v1.26 目标实体：给模型可计算的目标进度与每月需存额
        val goalObjs = AppStore.goals.list.filter { !it.done }
        if (goalObjs.isNotEmpty()) {
            sb.append("[目标]").append('\n')
            goalObjs.forEach { g ->
                sb.append("- ").append(com.shanji.app.data.GoalMath.aiLine(g, com.shanji.app.data.GoalMath.progress(g, txs))).append('\n')
            }
        }
        // C-4：当前浏览月份。用户可能在看历史月，模型不能一律按「今天所在月」当「这个月」
        sb.append("[当前浏览] 页面=AI 对话 · 月份=$viewYm")
            .append("（用户可能在看历史月；他说\"这个月\"时按这个月份回答，并说明是几月）\n")

        // ===== 动态段 1：最近 N 笔 =====
        // C-6：每笔账单行约 55 字符（日期 + 商户 + 分类 + 金额 + id），先给习惯段与收尾留 900 字符余量；
        // 剩余预算算能塞几笔，再夹到 4~20 之间——太少模型定位不到账单，太多又会顶爆请求。
        val n = ((MAX_CONTEXT_CHARS - sb.length - 900) / 55).coerceIn(4, 20)
        val recent = txs.sortedByDescending { it.ts }.take(n)
        if (recent.isNotEmpty()) {
            sb.append("[最近${recent.size}笔]\n")
            recent.forEach { t ->
                val d = toLocalDateTime(t.ts)
                val sign = if (t.type == "expense") "-" else if (t.type == "income") "+" else "±"
                // B-3/A-04：带上账单 id，模型才拿得到 tx_update/tx_delete 的定位参数（客户端会再校验存在性）
                sb.append("${d.monthValue}-${d.dayOfMonth} ${t.merchant} ${meals.label(t).orEmpty()} ")
                    .append("${Categories.of(t.category).label} $sign¥${fmtAmount(t.amount)} id=${t.id}\n")
            }
        }

        // ===== 动态段 2：本机学到的分类习惯 =====
        // A-16：本机学到的分类规则也喂给对话（原来只有 /parse 带 rules，
        // 同一个 AI 在「记账解析」和「对话」两条路径上会给出两种分类）。
        // 体积受控：aiRules 自己只发命中 ≥2 次的、最多 12 条（默认 limit），不要放开成无穷。
        val habits = com.shanji.app.data.CategoryLearner.aiRules(ctx)
        // C-6：默认 12 条；前面已经长得离谱（>4200）时只发 6 条，别把最后一点配额全吃在习惯上
        val keptHabits = if (sb.length > 4200) habits.take(6) else habits
        if (keptHabits.isNotEmpty()) {
            sb.append("[用户习惯]（用户已养成的分类规则，命中时优先遵循，不要改成别的分类）\n")
            keptHabits.forEach { sb.append("- ").append(it).append('\n') }
        }

        // C-6 兜底：仍超硬上限 → 截到上限并回退到最后一个换行，避免把半行/半句话截断（模型最怕残句）
        if (sb.length > MAX_CONTEXT_CHARS) {
            val cut = sb.lastIndexOf("\n", MAX_CONTEXT_CHARS - 1)
            sb.setLength(if (cut > 0) cut + 1 else MAX_CONTEXT_CHARS)
        }
        return sb.toString()
    }

    /**
     * 把本轮工具执行结果回灌给 AI 出下一轮。
     *
     * v1.24 之前是 allowAct=false 硬禁再出动作（「模型说一次、你执行一次」）。
     * v1.25 改成：[round] < [MAX_TOOL_ROUNDS] 时继续带 tools 且 allowAct=true，
     * 模型可以自己决定再查一次/换口径查/到此为止直接回答——这是 Agent 与问答的分界线。
     * 到上限后退回纯对话轮（不带 tools），保证一定收敛。
     */
    fun runFollowUp(resultText: String, cid: String, round: Int) {
        val more = round < MAX_TOOL_ROUNDS
        startPending = true // 同步置位：上一轮 DONE 到下一轮任务创建之间 busy 不出现空窗
        // v1.39：进程级 scope（见 [followUpScope]）——用户切 Tab / 页面销毁也要把这一轮跑完
        followUpScope.launch {
            // 上一轮回复已由 ChatStreamManager 以 messageId 幂等落库，这里只补工具结果
            withContext(Dispatchers.IO) { ChatStore.append(ctx, cid, "user", "[系统] $resultText") }
            val mem = withContext(Dispatchers.IO) { ChatStore.buildMemory(ctx, cid) }
            // v1.32 P2：被自动/手动关掉的工具不再下发
            val disabledTools = withContext(Dispatchers.IO) {
                com.shanji.app.data.ToolHealth.disabled(ctx)
            }
            val req = AiChatReq(
                capMemory(mem).map { AiChatMsg(it.first, it.second) },
                monthContext(viewYm), persona,
                if (more) AiTools.requestTools(disabledTools, meals = mem.takeLast(4).any { MealHabits.explicit(it.second) != null }) else null
            )
            runCatching { ChatStreamManager.start(ctx, cid, req, allowAct = more) }
                .onSuccess {
                    startPending = false
                    if (more) toolRound = round
                }
                .onFailure {
                    startPending = false
                    android.util.Log.w("SHANJI", "round2 start fail: ${it.javaClass.simpleName}")
                    val msg = it.message ?: "没查成，稍后再试"
                    // T-5：本地发起失败同样走统一失败态（role=error → 气泡位置给一行提示 + 重试）；
                    // 落库也用 "error"（ChatStore 约定：失败消息只给 UI 看，不进模型上下文）
                    // v1.39：页面可能已切走/销毁，会话不匹配就只落库、不往当前界面投屏（避免串会话）
                    withContext(Dispatchers.IO) { ChatStore.append(ctx, cid, "error", msg) }
                    if (cid == convId) items.add(ChatItem("e${System.nanoTime()}", "error", msg))
                }
        }
    }

    /**
     * queryTx：本地查账，返回回传给 AI 的结果文本。
     * A-08：原来这里自己调 runFollowUp（一个动作发一轮二次请求），多个动作就会连发好几轮；
     * 现在只算结果并返回，由 handleAct 汇总成一条 follow-up，只发一轮。
     */
    fun queryTxResult(params: Map<String, kotlinx.serialization.json.JsonElement>): String {
        val keyword = params["keyword"]?.toString()?.trim('"') ?: ""
        val cat = params["category"]?.toString()?.trim('"') ?: ""
        val month = params["month"]?.toString()?.trim('"') ?: YearMonth.now().toString()
        val ym = runCatching { YearMonth.parse(month) }.getOrDefault(YearMonth.now())
        val habits = MealHabits(AppStore.store.txs)
        val hits = AppStore.store.txs.filter { t ->
            val inMonth = YearMonth.from(
                java.time.Instant.ofEpochMilli(t.ts).atZone(java.time.ZoneId.systemDefault())
            ) == ym
            val matchKw = habits.matches(t, keyword)
            val matchCat = cat.isBlank() || t.category == cat
            t.type == "expense" && inMonth && matchKw && matchCat
        }
        val total = hits.sumOf { if (it.type == "expense") it.amount else 0.0 }
        // 带 id：模型拿到查询结果后才能给 tx_update/tx_delete 出定位参数（B-3/A-04）
        val detail = hits.take(10).joinToString("；") { "${it.merchant}¥${fmtAmount(it.amount)} id=${it.id}" }
        return "查询结果：${hits.size} 笔，支出合计¥${fmtAmount(total)}" +
            (if (detail.isNotEmpty()) "。明细：$detail" else "")
    }

    /** trend 动作：近 N 月（可选分类）支出序列，返回结果文本（A-08：不自己发二轮） */
    fun trendResult(params: Map<String, kotlinx.serialization.json.JsonElement>): String {
        val months = params["months"]?.toString()?.trim('"')?.toIntOrNull() ?: 6
        val cat = params["category"]?.toString()?.trim('"') ?: ""
        val now = YearMonth.now()
        val series = (months - 1 downTo 0).map { i ->
            val ym = now.minusMonths(i.toLong())
            val sum = Ledger.monthTx(AppStore.store.txs, ym)
                .filter { it.type == "expense" && (cat.isEmpty() || it.category == cat) }
                .sumOf { it.amount }
            "$ym ¥${fmtAmount(sum)}"
        }
        return "近${months}个月支出趋势：" + series.joinToString("，")
    }

    /**
     * budget_set 动作：直接写预算库，返回（回传 AI 的结果文本 + 撤销动作）。
     * A-21：执行前记旧值，提示条一键撤销。
     * C-1：一次可能设多项预算——撤销动作不在这里自己弹，交给 handleAct 汇总：
     *      多项时合并成一条「已设置 N 项预算」+ 一个撤销（倒序回放），只有一项时沿用原文案。
     * A-08：只执行 + 返回文本，不再自己发二轮（由 handleAct 汇总成一条 follow-up）。
     */
    /**
     * D5（v1.30）：预算参数先解析再执行。
     *
     * 原来 parse 和落库绑在一起，导致"建议"档里预算也是免确认直接写库——
     * set_budget 能把预算改成任意值，超支提醒跟着失真，这条必须走确认。
     */
    fun parseBudget(params: Map<String, kotlinx.serialization.json.JsonElement>): Triple<String, String, Double>? {
        val amount = params["amount"]?.toString()?.trim('"')?.toDoubleOrNull() ?: 0.0
        if (amount <= 0 || amount > 10_000_000) return null
        val scope = params["scope"]?.toString()?.trim('"') ?: "total"
        val cat = params["category"]?.toString()?.trim('"') ?: ""
        if (scope == "category") {
            // G11：AI 可能传中文/未知分类，非法 key 会存出「其他」预算并撞通知 id → 拒绝
            val catKey = com.shanji.app.data.normalizeCatKey(cat) ?: return null
            return Triple("category", catKey, com.shanji.app.data.round2(amount))
        }
        return Triple("total", "", com.shanji.app.data.round2(amount))
    }

    /** 预算口径与落库统一在数据层（BudgetApply），这里只做转发，避免两处各算一套 */
    fun budgetLabel(scope: String, catKey: String): String = BudgetApply.label(scope, catKey)

    fun applyBudget(scope: String, catKey: String, amount: Double): Pair<String, (() -> Unit)?> =
        BudgetApply.set(scope, catKey, amount)

    fun budgetSetResult(params: Map<String, kotlinx.serialization.json.JsonElement>): Pair<String, (() -> Unit)?> {
        val p = parseBudget(params) ?: return "预算设置失败：金额或分类无效" to null
        return applyBudget(p.first, p.second, p.third)
    }

    /**
     * subscribe 动作：账单摘要交服务端 AI 判断订阅（F7），AI 不可用降级本地规则。
     * A-07：识别结果直接入库（先查重），对话里给确定文案的回执 + 撤销提示条——
     * 原来结果用完就丢，用户还得去固定支出页再花一次 AI。
     * A-08：扫描是真异步（秒级到十几秒），结果通过 [onDone] 回填「本轮唯一的那条 follow-up」；
     * 已经用本地气泡给出确定性回执（入库成功）时回传空串，别让 AI 再复述一遍。
     */
    /**
     * v1.29：撤销工具执行 → 审计行改成 undone。
     *
     * 定义在 composable 级而不是 handleAct 里：runSubscribe（异步扫描）的撤销回调也要用。
     * 失败静默——审计写不进去，绝不能反过来拦住用户撤销。
     */
    fun settleAudit(callId: String, decision: String) {
        if (callId.isBlank()) return
        // v1.31 #13：不用 page scope——确认后用户立刻切 Tab，rememberCoroutineScope 会被取消，
        // 审计回写就丢了。PendingConfirm 用的是进程级 scope，且会 bump 角标（#10）。
        com.shanji.app.data.PendingConfirm.settle(callId, decision)
    }

    fun markUndone(callId: String) = settleAudit(callId, "undone")

    fun runSubscribe(cid: String, actId: String = "", onDone: (String) -> Unit) {
        // U12：识别要真调 AI（秒级到十几秒），期间给「想一下」指示，别让界面像卡死
        startPending = true
        scope.launch {
            val scan = withContext(Dispatchers.IO) {
                com.shanji.app.data.SubscriptionDetector.scan(
                    ctx,
                    AppStore.store.txs,
                    AppStore.recurring.list.map { it.merchant },
                    AppStore.accounts.defaultId()
                )
            }
            val suffix = if (scan.usedAi) "" else "（AI 识别不可用，已改用本地规则）"
            // 查重：识别基于扫描时刻的已有列表，入库前再按商户名核一遍；批次内部同名也只留第一条
            val fresh = mutableListOf<com.shanji.app.data.Recurring>()
            for (item in scan.items) {
                val dup = AppStore.recurring.list.any { sameMerchant(it.merchant, item.merchant) } ||
                    fresh.any { sameMerchant(it.merchant, item.merchant) }
                if (!dup) fresh.add(item)
            }
            if (fresh.isEmpty()) {
                // 没有可入库的：交给 AI 用一句话说明（没有发现 / 已存在）
                settleAudit(actId, "accepted")
                onDone(
                    if (scan.items.isEmpty()) {
                        com.shanji.app.data.SubscriptionDetector.summarize(scan.items) + suffix
                    } else {
                        "识别到的固定支出都已在列表里，没有新增" + suffix
                    }
                )
                return@launch
            }
            // 直接入库 + 可撤销（选顺滑方案：不打断对话，误加了提示条一键撤）
            AppStore.recurring.addAll(fresh)
            val receipt = "已加入固定支出：" + fresh.joinToString("；") { r ->
                "${r.merchant} ¥${fmtAmount(r.amount)}" + if (r.cycle == "yearly") "/年" else "/月"
            } + suffix
            val rid = "s${System.nanoTime()}"
            // 扫描要十几秒，期间用户可能已经切走：只落库、不往当前会话投屏（否则会串页）
            if (cid == convId) {
                items.add(ChatItem(rid, "assistant", receipt))
                isAtBottom = true
            }
            withContext(Dispatchers.IO) { ChatStore.append(ctx, cid, "assistant", receipt) }
            settleAudit(actId, "accepted")
            AppSnack.show(ctx, "已加入固定支出 ${fresh.size} 项", "撤销") {
                fresh.forEach { AppStore.recurring.remove(it.id) }
                markUndone(actId)
            }
            onDone("") // 回执已在本地气泡给出，二轮不用 AI 再说一遍
        }
    }

    /**
     * 处理动作行（#ACT# 里的 actions）。cid = 动作所属会话（不依赖当前选中会话）
     *
     * A-08：原来每个动作各调一次 runXxxThenReply，而每个 runXxxThenReply 内部都发一轮二次请求，
     * 所以一条动作行里带 queryTx + budget_set 时，用户会看到 2~3 条内容重复的 AI 回答。
     * 现在：各动作照旧各自执行，但执行结果先攒进 [results]，最后拼成**一条** [动作结果] follow-up，
     * 整轮只发一轮二次请求。
     * 需要用户确认的动作（addTx 预填、tx_update、tx_delete）不塞进 follow-up：
     * 它们等用户在弹框里点确认后才落库/改库，AI 提前复述只会和确认结果打架，也容易说成「已修改」。
     * C-1：一条动作行里可能带**多笔**同类动作（「记两笔」「改两笔」），原来 firstOrNull 只执行第一笔，
     * 用户以为都改了、其实只改了一笔。现在全部按 fn 过滤后逐条执行：
     * - addTx 汇总成一个 List 交给记账页逐笔确认，无效金额只统计条数并提示；
     * - queryTx/trend/budget_set 按顺序执行，结果依次并进同一条 follow-up；
     * - tx_update/tx_delete 进待确认队列，逐笔弹框；
     * - budget_set 的撤销动作攒起来统一弹：多项合成一条「已设置 N 项预算」，单项沿用原文案。
     */
    fun handleAct(actJson: String, cid: String) {
        // v1.25：act 可能是 tool_calls（工具模式）或 actions（老 #ACT#），统一解析成同一份动作
        val parsed = AiTools.parseAct(actJson)
        if (parsed.isEmpty()) return

        // v1.22：AI 权限分级（auto / suggest / preview / disabled），与 AI 记忆页同一把开关
        val policy = runCatching {
            ctx.getSharedPreferences("shanji_prefs", android.content.Context.MODE_PRIVATE)
                .getString("ai_perm_policy", "suggest")
        }.getOrNull() ?: "suggest"
        if (policy == "disabled") {
            startPending = false
            return
        }

        // v1.25 地基 D：每次工具调用落一行审计（丢日志不能影响对话本身，所以 runCatching）
        fun audit(
            a: AiAction,
            result: String,
            amount: Double = 0.0,
            undo: String = "",
            decision: String = "auto"
        ) {
            val now = System.currentTimeMillis()
            val raw = AiTools.rawJson(a.params)
            auditIo.launch {
                runCatching {
                    com.shanji.app.data.db.AppDatabase.getInstance(ctx).toolCallDao().insert(
                        com.shanji.app.data.db.ToolCallEntity(
                            toolCallId = a.id,
                            conversationId = cid,
                            toolName = com.shanji.app.data.AiTools.wireName(a.fn),
                            rawArgs = raw,
                            execArgs = raw, // 客户端的收口发生在执行里，两者目前一致
                            resultSummary = result.take(200),
                            affectedAmount = amount,
                            undoHandle = undo,
                            userDecision = decision,
                            at = now,
                            ym = YearMonth.now().toString()
                        )
                    )
                    // v1.31 #10：新 pending 出现/决定变化都要让角标重算
                    com.shanji.app.data.TodoBadge.bump()
                }
            }
        }

        // 本轮动作结果（按执行顺序攒）。最后只拼一条消息 → 只发一轮
        val results = mutableListOf<String>()
        var pendingAsync = 0      // 还没回来的异步动作数（subscribe 扫描要几秒~十几秒）
        var asyncUsed = false     // 本轮是否出现过异步动作（决定要不要清「想一下」）
        fun flush() {
            if (pendingAsync > 0) return // 还有异步动作没回来：等它并进来再一起发
            if (results.isNotEmpty()) {
                val nextRound = toolRound + 1
                val more = nextRound <= MAX_TOOL_ROUNDS
                // 一条消息带全部结果；明确告诉模型动作已执行完
                runFollowUp(
                    "[动作结果] " + results.joinToString("；") +
                        if (more) {
                            "（以上动作已执行完。需要更多数据可以继续调用工具；信息足够了就直接回答用户，不要再输出 #ACT#）"
                        } else {
                            "（以上动作已执行完，请直接回应用户，不要再输出动作）"
                        },
                    cid, nextRound
                )
            } else if (asyncUsed) {
                startPending = false // 只有本地回执（subscribe 直接入库）：不需要二轮，别一直转圈
            }
        }

        // v1.22 权限=预览：只回显将要做什么，不落库
        if (policy == "preview") {
            parsed.forEach { results.add("仅预览：${it.fn} ${AiTools.rawJson(it.params)}") }
            flush()
            return
        }

        // v1.39：**被关掉的工具挡不住 #ACT# 文本协议**——"关掉"只意味着首轮 schema 不再下发，
        // 模型在正文或二轮里仍可能手写 #ACT#（老协议缓存、模型"记性"、或真的换了协议形态）。
        // 关掉是"不该调"，不是"界面上悄悄不动"：命中就跳过执行、落一条 rejected 审计、
        // 并在对话里给一句明确回执（静默会让用户以为它已经执行了）。
        val disabledNow = com.shanji.app.data.ToolHealth.disabled(ctx)
        val blocked = parsed.filter { com.shanji.app.data.AiTools.wireName(it.fn) in disabledNow }
        if (blocked.isNotEmpty()) {
            blocked.forEach { a ->
                val wire = com.shanji.app.data.AiTools.wireName(a.fn)
                val label = com.shanji.app.data.ToolHealth.WRITE_TOOLS
                    .firstOrNull { it.first == wire }?.second ?: wire
                audit(a, "工具已关闭，未执行", decision = "rejected")
                val receipt = "「$label」已被关闭，这次没有执行。可在「AI 记忆 → 工具健康度」里重新打开。"
                items.add(ChatItem("r${System.nanoTime()}", "assistant", receipt))
                // 回执也落库：切走再回来还在，别让"没执行"看起来像没发生过
                auditIo.launch {
                    withContext(Dispatchers.IO) { ChatStore.append(ctx, cid, "assistant", receipt) }
                }
            }
            android.util.Log.w("SHANJI", "act blocked by tool health count=${blocked.size}")
        }
        // 只放行没被关闭的工具，其余照旧按 fn 分派
        val actions = parsed.filter { com.shanji.app.data.AiTools.wireName(it.fn) !in disabledNow }
        if (actions.isEmpty()) {
            startPending = false // 全部被跳过：没有需要等二轮的，别让输入框停在"忙"
            return
        }

        // ===== addTx：C-1 一次可能多笔 =====
        // 只预填记账弹层，用户点保存才落库 → 不进 follow-up（A-08：等用户确认）。
        // 多笔一起交给记账页，由它逐笔弹确认（MainActivity 侧维护待确认队列）
        val addActions = actions.filter { it.fn == "addTx" }
        if (addActions.isNotEmpty()) {
            val drafts = mutableListOf<AiTxDraft>()
            var invalidAmount = 0
            addActions.forEach { a ->
                val amount = a.params["amount"]?.toString()?.trim('"')?.toDoubleOrNull() ?: 0.0
                if (amount <= 0) {
                    invalidAmount++ // 金额无效：跳过这一笔，最后统一提示条数（不静默吞掉）
                    return@forEach
                }
                // U2+D8：type/category 先过收口，脏值不进 RecordSheet 预填
                val (txType, txCat) = com.shanji.app.data.sanitizeAiTx(
                    a.params["type"]?.toString()?.trim('"') ?: "expense",
                    a.params["category"]?.toString()?.trim('"') ?: "other"
                )
                drafts.add(
                    AiTxDraft(
                        amount,
                        a.params["merchant"]?.toString()?.trim('"') ?: "",
                        txCat,
                        txType,
                        a.id
                    )
                )
                audit(a, "预填记账表单：$txCat ¥$amount（等用户保存）", amount, decision = "pending")
            }
            // 合法的一起交出去（一次回调，记账页按队列逐笔确认）；全无效时上面已经提示过条数
            if (drafts.isNotEmpty()) onAddTx(drafts)
            if (invalidAmount > 0) {
                android.widget.Toast.makeText(
                    ctx, "有 $invalidAmount 笔金额无效，没记上", android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
        // 查账/趋势/预算：都是同步算出结果，攒进同一条 follow-up（C-1：同类多条全部执行，按顺序并入）
        actions.filter { it.fn == "queryTx" }.forEach {
            val r = queryTxResult(it.params)
            results.add("queryTx → $r")
            audit(it, r)
        }
        actions.filter { it.fn == "trend" }.forEach {
            val r = trendResult(it.params)
            results.add("trend → $r")
            audit(it, r)
        }
        // C-1：预算可能一次设多项 —— 逐个执行并把撤销动作攒起来，全部执行完再统一弹一条提示条
        val budgetMsgs = mutableListOf<String>()
        val budgetUndos = mutableListOf<() -> Unit>()
        actions.filter { it.fn == "budget_set" }.forEach { b ->
            val parsed = parseBudget(b.params)
            when {
                parsed == null -> {
                    val text = "预算设置失败：金额或分类无效"
                    results.add("budget_set → $text")
                    audit(b, text, decision = "rejected")
                }
                // D5：只有"自动"档才直接落库；建议（默认）/其他档一律等用户确认
                policy != "auto" -> {
                    // D5：投递给 MainActivity 的确认弹层（本页尾部弹层实测不渲染）
                    com.shanji.app.data.PendingConfirm.addBudget(
                        com.shanji.app.data.PendingBudgetConfirm(
                            parsed.first, parsed.second, parsed.third, b.id, cid
                        )
                    )
                    audit(
                        b, "设置预算：${BudgetApply.label(parsed.first, parsed.second)} ¥${fmtAmount(parsed.third)}（等确认）",
                        parsed.third, decision = "pending"
                    )
                    // #15：把"等确认"回灌给模型，否则它不知道预算到底落没落库，可能反复提议
                    results.add(
                        "budget_set → 已向用户发起确认（${BudgetApply.label(parsed.first, parsed.second)} " +
                            "¥${fmtAmount(parsed.third)}），用户确认前尚未生效"
                    )
                }
                else -> {
                    val (text, undo) = applyBudget(parsed.first, parsed.second, parsed.third)
                    results.add("budget_set → $text")
                    audit(b, text, parsed.third, undo = if (undo != null) "budget" else "",
                        decision = if (undo != null) "accepted" else "rejected")
                    if (undo != null) {
                        budgetMsgs.add(text)
                        val actId = b.id
                        budgetUndos.add { undo(); markUndone(actId) }
                    }
                }
            }
        }
        when {
            // 多项：一条提示条 + 一个撤销，撤销时倒序回放（后设的先撤，旧值才不会被中间态覆盖）
            budgetUndos.size > 1 -> AppSnack.show(ctx, "已设置 ${budgetUndos.size} 项预算", "撤销") {
                budgetUndos.asReversed().forEach { it() }
            }
            // 单项：沿用原来的文案（去掉回执里的「（月度循环）」，提示条只说结果）
            budgetUndos.size == 1 -> AppSnack.show(
                ctx,
                budgetMsgs.first().removeSuffix("（月度循环）"),
                "撤销"
            ) { budgetUndos.first()() }
        }
        // subscribe 是挂起扫描：先记 pendingAsync，扫完再并进同一条 follow-up
        if (actions.any { it.fn == "subscribe" }) {
            val subAct = actions.first { it.fn == "subscribe" }
            // D5（v1.31 收尾）：非自动档不是"死路"，而是**真确认**——
            // 投递一条待确认项，弹层点「开始扫描」后才执行（原来只回一句"你说一声"，
            // 用户真说了模型又调同一个工具、又被同一句拒绝，永远扫不了）。
            if (policy != "auto") {
                com.shanji.app.data.PendingConfirm.addSubscribe(
                    com.shanji.app.data.PendingSubscribeConfirm(subAct.id, cid)
                )
                audit(subAct, "识别固定支出：已向用户发起确认（等确认后扫描）", decision = "pending")
                results.add(
                    "subscribe → 已向用户发起确认：扫描会往「固定支出」写数据，用户点确认后才执行，" +
                        "当前尚未执行"
                )
            } else {
            pendingAsync++
            asyncUsed = true
            audit(subAct, "识别固定支出（扫描中）", decision = "pending")
            runSubscribe(cid, subAct.id) { text ->
                if (text.isNotBlank()) results.add("subscribe → $text")
                pendingAsync--
                flush()
            }
            }
        }
        // B-3/A-04：改账/删账——先按 id 找到账单、校验字段，进待确认队列，确认后才落库（C-1：逐笔入队）
        actions.filter { it.fn == "tx_update" }.forEach { upd ->
            val id = upd.params["id"]?.toString()?.trim('"') ?: ""
            val old = id.takeIf { it.isNotBlank() }
                ?.let { key -> AppStore.store.txs.firstOrNull { it.id == key } }
            if (old == null) {
                // id 过期/模型编造：回传 AI 重新定位，不静默失败
                results.add(
                    "tx_update → 修改失败：没定位到账单（id=${id.ifBlank { "无" }}），" +
                        "请说明是哪一笔（商户/金额/日期）"
                )
            } else {
                val cat = upd.params["category"]?.toString()?.trim('"')?.takeIf { it.isNotBlank() }
                val amt = upd.params["amount"]?.toString()?.trim('"')?.toDoubleOrNull()
                val merch = upd.params["merchant"]?.toString()?.trim('"')?.takeIf { it.isNotBlank() }
                val catKey = cat?.let { com.shanji.app.data.normalizeCatKey(it) }
                when {
                    cat != null && catKey == null ->
                        results.add("tx_update → 修改失败：分类「$cat」不认识，账单没有修改")
                    amt != null && (amt <= 0 || amt > 1_000_000) ->
                        results.add("tx_update → 修改失败：金额无效，账单没有修改")
                    cat == null && amt == null && merch == null ->
                        results.add("tx_update → 修改失败：没有要修改的内容")
                    else -> {
                        val patch = TxPatch(
                            old, catKey,
                            amt?.let { com.shanji.app.data.round2(it) },
                            merch?.trim()?.take(30),
                            upd.id,
                            cid
                        )
                        if (policy == "auto") {
                            // v1.22 权限=自动：直接落库（撤销走提示条）
                            // v1.31 N2：审计要等真实写库结果——锁定月被拦时不能记 accepted
                            val autoPatched = old.copy(
                                category = patch.category ?: old.category,
                                amount = patch.amount ?: old.amount,
                                merchant = patch.merchant ?: old.merchant
                            )
                            AppStore.store.update(autoPatched) { applied ->
                                if (applied) {
                                    audit(
                                        upd,
                                        "改账单 ${old.merchant}：分类=${catKey ?: "-"} 金额=${amt ?: "-"}（自动执行）",
                                        amt ?: 0.0, decision = "accepted"
                                    )
                                } else {
                                    audit(
                                        upd,
                                        "改账单 ${old.merchant}：该月已结账，未执行",
                                        amt ?: 0.0, decision = "rejected"
                                    )
                                    results.add("tx_update → 修改失败：${old.merchant} 所在月份已结账")
                                }
                            }
                        } else {
                            // #5：完全相同的重复建议直接并入队首那条，不重复弹两层；
                            // 但两条 tool_call 的 id 都要留着，确认/撤销时一起回写审计。
                            // v1.34：并入/入队与落盘由 PendingConfirm 统一负责。
                            if (com.shanji.app.data.PendingConfirm.addTxUpdate(patch)) {
                                audit(
                                    upd,
                                    "改账单 ${old.merchant}：与已有建议相同，已合并（等确认）",
                                    amt ?: 0.0, decision = "pending"
                                )
                            } else {
                                audit(
                                    upd,
                                    "改账单 ${old.merchant}：分类=${catKey ?: "-"} 金额=${amt ?: "-"}（等确认）",
                                    amt ?: 0.0, decision = "pending"
                                )
                            }
                        }
                    }
                }
            }
        }
        actions.filter { it.fn == "tx_delete" }.forEach { del ->
            val id = del.params["id"]?.toString()?.trim('"') ?: ""
            val old = id.takeIf { it.isNotBlank() }
                ?.let { key -> AppStore.store.txs.firstOrNull { it.id == key } }
            if (old == null) {
                results.add(
                    "tx_delete → 删除失败：没定位到账单（id=${id.ifBlank { "无" }}），" +
                        "请说明是哪一笔（商户/金额/日期）"
                )
            } else {
                if (policy == "auto") {
                    // v1.31 N2：删除同样按真实结果记审计
                    AppStore.store.remove(old.id) { applied ->
                        if (applied) {
                            audit(
                                del,
                                "删账单 ${old.merchant} ¥${fmtAmount(old.amount)}（自动执行）",
                                old.amount, decision = "accepted"
                            )
                        } else {
                            audit(
                                del,
                                "删账单 ${old.merchant}：该月已结账，未执行",
                                old.amount, decision = "rejected"
                            )
                            results.add("tx_delete → 删除失败：${old.merchant} 所在月份已结账")
                        }
                    }
                } else {
                    com.shanji.app.data.PendingConfirm.addTxDelete(PendingDelete(old, del.id, cid)) // 待确认：等用户点确认（不进 follow-up）
                    audit(
                        del,
                        "删账单 ${old.merchant} ¥${fmtAmount(old.amount)}（等确认）",
                        old.amount, decision = "pending"
                    )
                }
            }
        }
        flush()
    }

    /** 卡片按钮：queryTx 直接弹明细（结论落到操作，不再绕 AI 二轮）；budget_set/addTx 本地执行 */
    fun cardAction(btn: com.shanji.app.data.net.AiCardBtn) {
        when (btn.fn) {
            "queryTx" -> traceQuery = btn.params.mapValues { it.value.toString().trim('"') }
            "budget_set" -> {
                proposedBudget = btn.budgetProposal()
                if (proposedBudget == null) android.widget.Toast.makeText(
                    ctx, "无法识别预算分类，请在预算设置中手动填写", android.widget.Toast.LENGTH_SHORT
                ).show()
            }
            "addTx" -> {
                val amount = btn.params["amount"]?.toString()?.trim('"')?.toDoubleOrNull() ?: 0.0
                if (amount > 0) {
                    // U2+D8：type/category 先过收口
                    val (txType, txCat) = com.shanji.app.data.sanitizeAiTx(
                        btn.params["type"]?.toString()?.trim('"') ?: "expense",
                        btn.params["category"]?.toString()?.trim('"') ?: "other"
                    )
                    // C-1：卡片按钮也走 List 入口（单笔就是只含一笔的列表，记账页统一逐笔确认）
                    onAddTx(
                        listOf(
                            AiTxDraft(
                                amount,
                                btn.params["merchant"]?.toString()?.trim('"') ?: "",
                                txCat,
                                txType
                            )
                        )
                    )
                } else {
                    android.widget.Toast.makeText(
                        ctx, "AI 没给金额，这笔没记上", android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    /** 溯源链接 shanji-trace:category=dining&month=2026-11 → 弹出对应账单明细 */
    fun traceLink(url: String) {
        val q = url.substringAfter("shanji-trace:", "")
        val params = q.split("&").mapNotNull { kv ->
            val i = kv.indexOf('=')
            if (i > 0) kv.substring(0, i) to kv.substring(i + 1) else null
        }.toMap()
        if (params.isNotEmpty()) traceQuery = params
    }

    // ===== 历史抽屉（覆盖层，left/right 位移，禁 transform）=====
    var drawerJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    /** 打开抽屉：挂载后下一帧再翻目标态产生滑入动画 */
    fun openDrawer() {
        focus.clearFocus()
        drawerJob?.cancel()
        drawerJob = scope.launch {
            showHistory = true
            delay(32) // 等首帧以 -width 初始位挂载
            drawerOpen = true
        }
    }

    /** 关闭抽屉：先滑出，动画结束再卸载（与 openDrawer 互斥，防止半开半关竞态） */
    fun closeDrawer() {
        focus.clearFocus()
        drawerJob?.cancel()
        drawerJob = scope.launch {
            drawerOpen = false
            if (!reducedMotion) delay(285)
            showHistory = false
        }
    }

    /** 切换会话：只改 convId，加载与订阅由 LaunchedEffect(convId) 统一处理 */
    fun openConversation(id: String) {
        if (id == convId) { closeDrawer(); return }
        convId = id
        closeDrawer()
    }

    var creating by remember { mutableStateOf(false) }
    fun startConversation() {
        if (creating) return
        if (convId != null && loadedConvId == convId && items.isEmpty() && !busy) {
            closeDrawer()
            return
        }
        creating = true
        scope.launch {
            try {
                openConversation(ChatStore.openBlank(ctx).id)
            } finally {
                creating = false
            }
        }
    }

    // 返回键：先关抽屉（重命名对话框是独立窗口，系统返回先关它），绝不直接退出 App
    BackHandler(enabled = showHistory) { closeDrawer() }

    var quickTool by remember { mutableStateOf("") }
    var planned by remember { mutableStateOf("" to 0.0) }
    when (quickTool) {
        "购买分析" -> ShoppingSheet(AppStore.store.txs, { quickTool = "" }, planned.first, planned.second)
        "生活实验室" -> TrialSheet(AppStore.store.txs) { quickTool = "" }
        "今天吃什么" -> TodaySheet(AppStore.store.txs, { quickTool = "" })
    }

    fun send() {
        val q = draft.text.trim()
        if (q.isEmpty() || busy) return
        val shortcut = com.shanji.app.data.localShortcut(q)
        if (shortcut != null && !startPending) {
            focus.clearFocus()
            planned = shortcut.name to shortcut.price
            quickTool = shortcut.tool
            draft = TextFieldValue()
            return
        }
        val cid = convId ?: return
        focus.clearFocus()
        draft = TextFieldValue(); startPending = true; toolRound = 0
        showStoppedHint = false // UI#13：开始新一轮，「已停止」提示只属于上一条
        // v1.39 脱敏：原来打 q.take(30)，用户原话进了 logcat（隐私外泄）。只留长度可排障
        if (com.shanji.app.BuildConfig.DEBUG) android.util.Log.d("SHANJI", "send: 发送 qLen=${q.length}")
        items.add(ChatItem("u${System.nanoTime()}", "user", q))
        // 规则5：用户发送 → 强制滚到底（即使此前在上面翻历史）；reduced-motion 跳过平滑
        isAtBottom = true
        scope.launch {
            if (reducedMotion) listState.scrollToBottom()
            else listState.animateScrollToBottom()
        }
        scope.launch {
            withContext(Dispatchers.IO) { ChatStore.append(ctx, cid, "user", q) }
            if (com.shanji.app.BuildConfig.DEBUG) android.util.Log.d("SHANJI", "send: user 已入库")
            // A-11：记忆压缩改成「发出之后后台触发」——压缩要另调一次 AI（秒级），
            // 串在发送主链路上等于让用户白等；这里只投递任务，不 await
            ChatStore.compressAsync(ctx, cid)
            val mem = withContext(Dispatchers.IO) {
                ChatStore.maybeAutoTitle(ctx, cid, q)
                ChatStore.buildMemory(ctx, cid)
            }
            val mealAnswer = com.shanji.app.data.mealAnswer(q, AppStore.store.txs, viewYm)
            if (mealAnswer != null) {
                try {
                    val reply = ChatStore.append(ctx, cid, "assistant", mealAnswer)
                    if (convId == cid && items.none { it.id == reply.id }) {
                        items.add(ChatItem(reply.id, "assistant", mealAnswer))
                        listState.scrollToBottom()
                    }
                } finally {
                    startPending = false
                }
                return@launch
            }
            if (com.shanji.app.BuildConfig.DEBUG) android.util.Log.d("SHANJI", "send: memory 构建完成 msgs=${mem.size}")
            // v1.33：每轮发送前评估一次工具健康度——低采纳自动关，回升自动恢复（阈值 70/75 迟滞）。
            // 只在真有开关动作时提示一次，避免每轮都打扰；观察期结束不打扰（那是后台过渡）。
            val health = withContext(Dispatchers.IO) {
                com.shanji.app.data.ToolHealth.refresh(ctx)
            }
            if (health.hasNews) {
                val news = buildList {
                    if (health.newlyDisabled.isNotEmpty()) {
                        add("已按采纳率自动关闭：" + health.newlyDisabled.joinToString("、"))
                    }
                    if (health.restored.isNotEmpty()) {
                        add("已自动恢复：" + health.restored.joinToString("、") + "（采纳率回升）")
                    }
                }
                android.widget.Toast.makeText(
                    ctx,
                    news.joinToString("；") + "（可在 AI 助手 → 工具健康度里查看）",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
            val disabledTools = withContext(Dispatchers.IO) {
                com.shanji.app.data.ToolHealth.disabled(ctx)
            }
            val toolDefs = AiTools.requestTools(disabledTools, meals = MealHabits.explicit(q) != null)
            // 留一行可核查日志：自动关工具到底关没关，看这里就能确认（验收/排障都用得上）
            if (com.shanji.app.BuildConfig.DEBUG) android.util.Log.d("SHANJI", "AI tools disabled=$disabledTools count=${toolDefs?.size ?: -1}")
            // v1.25：首轮声明工具集 → 模型用 tool_calls 而不是正文 #ACT#（二轮不传，避免动作循环）
            val req = AiChatReq(
                capMemory(mem).map { AiChatMsg(it.first, it.second) },
                monthContext(viewYm), persona, toolDefs
            )
            runCatching { ChatStreamManager.start(ctx, cid, req) }
                .onSuccess { startPending = false } // 气泡与增量由快照同步负责
                .onFailure {
                    startPending = false
                    android.util.Log.w("SHANJI", "send start fail: ${it.javaClass.simpleName}")
                    val msg = it.message ?: "没查成，稍后再试"
                    // T-5：发起就失败（断网/服务挂）同样标 error → 显示统一失败条，可一键重试；
                    // 落库也用 "error"（失败文案不进模型上下文，见 ChatStore.buildMemory）
                    items.add(ChatItem("e${System.nanoTime()}", "error", msg))
                    withContext(Dispatchers.IO) { ChatStore.append(ctx, cid, "error", msg) }
                }
        }
    }

    // v1.29 技能运行：技能页把提示词递进来，等会话就绪（convId 非空）且不忙时自动发出一次。
    // 只发一次：发完立刻清掉外部状态，用户再切页面不会重复触发。
    // v1.39：① busy 也纳入 LaunchedEffect 的 key —— 原来 busy 时直接 return，而 key 之后不再变化，
    //        这条提示词就永远发不出去，还会一直挂在 autoPrompt 里污染下一次切会话的自动发送；
    //        busy 变 false 时 effect 会重跑，于是真的能发出去。
    //        ② 再加一道 30s 兜底：等不到就提示并清掉待发提示词，不让它无限期挂着。
    // 用 rememberUpdatedState 读最新值：协程里 delay 之后读到的必须是当前状态，不是启动瞬间的捕获值。
    val autoPromptReady by rememberUpdatedState(convId != null && loadedConvId == convId)
    val autoPromptBusy by rememberUpdatedState(busy)
    val autoPromptInput by rememberUpdatedState(draft.text)
    LaunchedEffect(autoPrompt, convId, loadedConvId, busy) {
        val p = autoPrompt
        if (p.isNullOrBlank()) return@LaunchedEffect
        if (autoPromptReady && !autoPromptBusy && autoPromptInput.isBlank()) {
            draft = TextFieldValue(p)
            onAutoPromptConsumed()
            send()
            return@LaunchedEffect
        }
        // 还没就绪 / 会话忙 / 输入框有草稿：先不发，等 key 变化让 effect 重跑
        delay(30_000)
        if (!(autoPromptReady && !autoPromptBusy && autoPromptInput.isBlank())) {
            // 30s 仍发不出去：清掉待发状态（否则下次切会话会突然冒出来）+ 明确告知
            onAutoPromptConsumed()
            android.widget.Toast.makeText(
                ctx,
                "会话一直很忙，这条技能没有发出去（可在技能页重新运行）",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    // ===== 初始：恢复未完成任务（规则5：杀进程/断线回来续传），再打开最近会话 =====
    // v1.36：技能页/通知可以指定会话——优先打开指定会话，否则沿用「最近会话」。
    // v1.38：拆成两个 effect。原来只在 LaunchedEffect(Unit) 里读一次 initialConvId，
    // App 已停在 AI 页时点技能通知 → 页面不重建，会话不切；而没被消费的 id 会留到下次
    // 重建时才生效，表现为「切个 Tab 回来突然跳到某个旧会话」。
    LaunchedEffect(Unit) { ChatStreamManager.resumePending(ctx) }
    var firstConversationOpened by remember { mutableStateOf(false) }
    LaunchedEffect(initialConvId) {
        val target = initialConvId
        // 置空 = 刚被消费，不是「要打开最近会话」；只有首次进入才走兜底
        if (target == null && firstConversationOpened) return@LaunchedEffect
        val conv = withContext(Dispatchers.IO) {
            if (target != null) ChatStore.ensureConversation(ctx, target, initialConvTitle)
            else ChatStore.latestOrCreate(ctx)
        }
        convId = conv.id
        firstConversationOpened = true
        if (target != null) onInitialConvConsumed()
    }

    // v1.31 #8/#9：会话 id 交给宿主，待确认项按会话隔离
    LaunchedEffect(convId) { onConversationChanged(convId) }

    // ===== 会话加载 + 订阅该会话的流（规则3：切走即取消订阅，管理器连接与缓冲继续）=====
    LaunchedEffect(convId) {
        val cid = convId ?: return@LaunchedEffect
        batchCuts.clear()   // 新会话：批次揭示进度清零（历史消息按全文初始化，不重播）
        batchSettled.clear()
        // v1.39：已删除消息 id 集合同样随会话清空。原来只增不减，长会话切来切去会一直涨；
        // 它的作用只是「别让还在内存里的流快照把刚删掉的消息加回列表」，属于当前会话的临时态。
        deletedIds.clear()
        // UI#13：停止标记与「已停止」提示只属于上一个会话，切走即清
        stoppedIds.clear()
        showStoppedHint = false
        val msgs = withContext(Dispatchers.IO) { ChatStore.messages(ctx, cid) }
        items.clear()
        visible(msgs).forEach { items.add(ChatItem(it.id, it.role, cleanText(it.content))) }
        // 消息已灌进 items：此刻起才允许外部自动发送（见 autoPrompt 的 loadedConvId 闸门）
        loadedConvId = cid
        isAtBottom = true
        // 打开会话定位到底部（不阻塞订阅：另起子协程）
        launch {
            if (items.isEmpty()) return@launch
            listState.scrollToBottom()
        }
        // 订阅：StateFlow replay 立即渲染已有缓冲（规则4 切回立即显示），之后增量实时追加
        ChatStreamManager.snapshots.collect { map ->
            val tasks = map.values.filter { it.conversationId == cid }.sortedBy { it.order }
            for (t in tasks) {
                if (t.messageId in deletedIds) continue // 已长按删除：不再回加
                // UI#13：用户已停止 → 冻结气泡。服务端任务还在跑、还会落库，
                // 但当前界面不再吃后续 delta / 终态，只把光标停掉、保留已收到的正文
                if (t.messageId in stoppedIds) {
                    val sidx = items.indexOfFirst { it.id == t.messageId }
                    if (sidx >= 0 && items[sidx].streaming) {
                        items[sidx] = items[sidx].copy(streaming = false)
                    }
                    continue
                }
                val streaming = t.status == ChatStreamManager.Status.STREAMING
                val text = cleanText(t.text)
                // T-5：终态 ERROR 的气泡改挂 role=error（渲染成一行提示 + 重试），
                // 不再假装是一条正常回答；流式期间仍是 assistant，等终态到了才切换
                val role = if (t.status == ChatStreamManager.Status.ERROR) "error" else "assistant"
                val idx = items.indexOfFirst { it.id == t.messageId }
                if (idx >= 0) {
                    val cur = items[idx]
                    if (cur.text != text || cur.streaming != streaming || cur.role != role) {
                        items[idx] = cur.copy(text = text, streaming = streaming, role = role)
                    }
                } else if (text.isNotBlank()) {
                    // 不在列表（Room 里没有 =尚未落库的进行中任务）→ 追加气泡。
                    // v1.25：正文为空说明这一轮只是「调工具」（tool_calls 没有正文），
                    // 交给下一轮出答案，绝不能在这里留一个空气泡——多步循环会连出好几个。
                    items.add(ChatItem(t.messageId, role, text, streaming))
                }
            }
            // 首轮动作行：DONE 后一次性消费（幂等），由所属会话执行
            for (t in tasks) {
                if (t.status == ChatStreamManager.Status.DONE && t.act != null) {
                    // UI#13：已停止的消息不再执行/回传动作（用户就是要它停），
                    // 但仍消费掉动作行，否则快照会被 pruneFinished 一直留在内存里
                    if (t.messageId in stoppedIds) {
                        ChatStreamManager.consumeAct(t.messageId)
                        continue
                    }
                    val act = ChatStreamManager.consumeAct(t.messageId)
                    if (act != null) {
                        handleAct(act, cid)
                    }
                }
            }
        }
    }

    val hasMessages = items.isNotEmpty()

    Column(
        Modifier.fillMaxSize()
            .background(if (hasMessages) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.background)
            .imePadding() // 键盘弹出时输入框顶到键盘上方
            // 右滑打开历史抽屉（抽屉挂载时其遮罩在上层，本 Column 不在命中路径，不会误触发）
            .pointerInput(Unit) {
                var totalDx = 0f
                detectHorizontalDragGestures(
                    onDragStart = { totalDx = 0f },
                    onDragEnd = { if (totalDx > dragThresholdPx) openDrawer() },
                    onHorizontalDrag = { _, d -> totalDx += d }
                )
            }
    ) {
        // 页头：Messages 会话栏（左历史 / 中头像+名称 / 右新对话）
        Box(
            Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            IconButton(
                onClick = { openDrawer() },
                modifier = Modifier.align(Alignment.CenterStart)
            ) {
                Icon(Icons.Filled.History, "历史对话", tint = Primary, modifier = Modifier.size(22.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(19.dp))
                Spacer(Modifier.width(7.dp))
                if (hasMessages) {
                    var openTools by remember { mutableStateOf(false) }
                    Box {
                        Row(Modifier.heightIn(min = 44.dp).clickable { openTools = true }, verticalAlignment = Alignment.CenterVertically) {
                            Text("账本助手", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Icon(Icons.Outlined.KeyboardArrowDown, "展开工具", Modifier.size(18.dp))
                        }
                        androidx.compose.material3.DropdownMenu(openTools, { openTools = false },
                            shape = RoundedCornerShape(16.dp), containerColor = MaterialTheme.colorScheme.surface) {
                            listOf("购买分析", "生活实验室", "今天吃什么").forEach { tool ->
                                androidx.compose.material3.DropdownMenuItem(text = { Text(tool) }, onClick = {
                                    openTools = false
                                    planned = "" to 0.0
                                    quickTool = tool
                                })
                            }
                        }
                    }
                } else Text("账本助手", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                // v1.22：有待办时页头给入口（点击进 AI 记忆页的 Agent 待办段）
                if (todoCount > 0) {
                    Text(
                        "待办 $todoCount",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(start = 6.dp)
                            .clickable { onOpenTodo() }
                    )
                }
            }
            IconButton(
                onClick = ::startConversation,
                modifier = Modifier.align(Alignment.CenterEnd)
            ) {
                Icon(Icons.Filled.Add, "新对话", tint = Primary, modifier = Modifier.size(24.dp))
            }
        }

        // 列表区包进 Box：回到底部按钮悬浮其上（规则4）
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (!hasMessages) {
                ChatStart(viewYm, onTool = { tool ->
                    planned = "" to 0.0
                    quickTool = tool
                }, onCategory = { category ->
                    traceQuery = mapOf("month" to viewYm.toString(), "category" to category, "type" to "expense")
                }, onPrompt = { prompt ->
                    if (draft.text.isBlank()) {
                        draft = TextFieldValue(prompt, TextRange(prompt.length))
                        composer.requestFocus()
                    } else {
                        android.widget.Toast.makeText(ctx, "输入框里还有草稿，请先发送或清空", android.widget.Toast.LENGTH_SHORT).show()
                    }
                })
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(items, key = { it.id }) { m ->
                        // T-5：失败消息的重试 = 用它前面最近一条用户提问再发一次。
                        // send 是本页局部函数，可直接调用（会自己清空输入、置忙态、滚到底）
                        val onRetry: (() -> Unit)? = if (m.role == "error") {
                            val self = items.indexOfFirst { it.id == m.id }
                            val prev = if (self <= 0) null else
                                items.take(self).lastOrNull { it.role == "user" }
                            if (prev == null) null else ({ draft = TextFieldValue(prev.text); send() })
                        } else null
                        ChatBubble(
                            m = m,
                            batchCuts = batchCuts,
                            batchSettled = batchSettled,
                            reducedMotion = reducedMotion,
                            onLongPress = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                sheetTarget = m
                            },
                            onCardAction = { cardAction(it) },
                            onTrace = { traceLink(it) },
                            onRetry = onRetry
                        )
                        if (m.role == "assistant" && !m.streaming && m.text.isNotBlank()) {
                            val question = items.takeWhile { it.id != m.id }.lastOrNull { it.role == "user" && !it.text.startsWith("[系统]") }?.text.orEmpty()
                            PinAnswer(question, m.text)
                        }
                    }
                    if (busy && items.lastOrNull()?.text?.isEmpty() != true) {
                        item { TypingIndicator() }
                    }
                }
            }

            // 规则4：不在底部时显示「回到底部」，点击平滑滚到底并隐藏
            if (hasMessages && !isAtBottom) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 14.dp)
                        .clickable {
                            isAtBottom = true
                            scope.launch {
                                // reduced-motion：跳过滚动平滑，直接定位到底部
                                if (reducedMotion) listState.scrollToBottom()
                                else listState.animateScrollToBottom()
                            }
                        }
                ) {
                    Row(
                        Modifier
                            .defaultMinSize(minHeight = 48.dp) // 触摸目标 ≥48dp
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.ArrowDownward, null, tint = Primary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("回到底部", fontSize = 13.sp, color = Primary)
                    }
                }
            }
        }

        if (showStoppedHint) Text("已停止显示，后台仍会完成回复", color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp, modifier = Modifier.padding(horizontal = 18.dp))
        val canSend = draft.text.isNotBlank() && !busy && convId != null && loadedConvId == convId
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)
                .clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(24.dp))
                .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicTextField(
                value = draft,
                onValueChange = { if (it.text.length <= 200 || it.text.length < draft.text.length) draft = it },
                maxLines = 4,
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Primary),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Send),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { if (canSend) send() }),
                textStyle = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, color = MaterialTheme.colorScheme.onSurface),
                modifier = Modifier.weight(1f).focusRequester(composer).padding(vertical = 8.dp),
                decorationBox = { inner ->
                    Box {
                        if (draft.text.isEmpty()) Text("问账本，或说一笔收支", fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        inner()
                    }
                }
            )
            if (draft.text.isNotEmpty()) IconButton(onClick = { draft = TextFieldValue(); focus.clearFocus() }) {
                Icon(Icons.Filled.Close, "清空草稿", Modifier.size(18.dp))
            }
            if (busy && !startPending) {
                IconButton(onClick = { stopStreaming() }) {
                    Icon(Icons.Outlined.StopCircle, "停止显示回复", Modifier.size(32.dp))
                }
            } else IconButton(onClick = { send() }, enabled = canSend) {
                Box(Modifier.size(40.dp).background(if (canSend) Primary else MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.ArrowUpward, "发送", tint = if (canSend) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                }
            }
        }
    }

    // ===== 历史抽屉：覆盖层滑入（left/right 位移，禁 transform；宽 = 87vw 动态上限）=====
    if (showHistory) {
        val drawerWidth = with(LocalConfiguration.current) { (screenWidthDp.dp * 0.87f).coerceAtMost(408.dp) }
        val offsetX by animateDpAsState(
            if (drawerOpen) 0.dp else -drawerWidth,
            if (reducedMotion) snap() else tween(280)
        )
        val scrimAlpha by animateFloatAsState(
            if (drawerOpen) 0.4f else 0f,
            if (reducedMotion) snap() else tween(280)
        )
        Box(
            Modifier.fillMaxSize()
                // 左滑关闭（遮罩层统一手势）
                .pointerInput(Unit) {
                    var totalDx = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { totalDx = 0f },
                        onDragEnd = { if (totalDx < -dragThresholdPx) closeDrawer() },
                        onHorizontalDrag = { _, d -> totalDx += d }
                    )
                }
        ) {
            // 遮罩：点按关闭
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = scrimAlpha))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { closeDrawer() }
            )
            ChatHistory(
                modifier = Modifier.align(Alignment.CenterStart).offset(x = offsetX)
                    .fillMaxHeight().width(drawerWidth),
                activeId = convId,
                onClose = ::closeDrawer,
                onNew = ::startConversation,
                onSelect = ::openConversation,
                onRename = { renameTarget = it; renameText = it.title },
                onDelete = { confirmDelConv = it }
            )
        }
    }

    // ===== 长按气泡 → 操作表 =====
    sheetTarget?.let { target ->
        // Back 键只关操作表，不穿透到 MainActivity 的页面导航（后组合者优先）
        BackHandler { sheetTarget = null }
        IosFormSheetOverlay(
            title = "消息",
            onDismiss = { sheetTarget = null }
        ) {
            Column(Modifier.fillMaxSize()) {
                IosGroup {
                    IosRow("复制") {
                        clipboard.setText(AnnotatedString(target.text))
                        sheetTarget = null
                        android.widget.Toast.makeText(
                            ctx, "已复制", android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                    if (!target.streaming) {
                        IosDivider()
                        IosRow("删除", titleColor = Red) {
                            confirmDelMsg = target
                            sheetTarget = null
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // U3：删除确认（会话/消息共用件）
    confirmDelConv?.let { c ->
        ConfirmDeleteDialog(
            title = "删除会话「${c.title}」？",
            message = "整段对话记录将被删除，不可恢复。",
            onConfirm = {
                confirmDelConv = null
                scope.launch {
                    withContext(Dispatchers.IO) { ChatStore.delete(ctx, c.id) }
                    if (c.id == convId) {
                        val next = withContext(Dispatchers.IO) { ChatStore.latestOrCreate(ctx) }
                        openConversation(next.id)
                    }
                }
            },
            onDismiss = { confirmDelConv = null }
        )
    }
    confirmDelMsg?.let { target ->
        ConfirmDeleteDialog(
            title = "删除这条消息？",
            message = "删除后不可恢复。",
            onConfirm = {
                confirmDelMsg = null
                deletedIds.add(target.id)
                // v1.39：同时把内存快照摘掉。deletedIds 只在本次页面存活期内挡 replay，
                // 而切会话会清空它（防只增不减）；不摘快照的话切走再回来已删消息会被加回列表。
                ChatStreamManager.drop(ctx, target.id)
                items.removeAll { it.id == target.id }
                scope.launch {
                    withContext(Dispatchers.IO) { ChatStore.deleteMessage(ctx, target.id) }
                }
            },
            onDismiss = { confirmDelMsg = null }
        )
    }

    // A-04/B-3 + v1.30 交互 A：改账确认改成**批量一次确认**。
    // 原来两笔改动弹两次窗（调研机会 2 说的「纠正 AI 分类比记账本身还累」就是这么来的），
    // 现在一个弹层列全部改动，一次「全部修改」，撤销时整批回放。
    // v1.31 #8：只显示属于当前会话的待确认项（A 会话排队的改动不会在 B 会话弹出来并落库）
    val patches = pendingTxUpdates.filter { it.convId.isBlank() || it.convId == convId }
    if (patches.isNotEmpty()) {
        fun changesOf(p: TxPatch): String = buildList {
            p.category?.let { add("分类 → ${Categories.of(it).label}") }
            p.amount?.let { add("金额 → ¥${fmtAmount(it)}") }
            p.merchant?.let { add("商户 → $it") }
        }.joinToString("，")
        IosFormSheetOverlay(
            title = if (patches.size == 1) "修改这笔账单？" else "修改这 ${patches.size} 笔账单？",
            onDismiss = {
                patches.forEach { p ->
                    (listOf(p.callId) + p.extraCallIds).forEach { settleAudit(it, "rejected") }
                }
                com.shanji.app.data.PendingConfirm.dropTxUpdates(patches)
            },
            trailingText = if (patches.size == 1) "修改" else "全部修改",
            onTrailing = {
                com.shanji.app.data.PendingConfirm.dropTxUpdates(patches)
                var remaining = patches.size
                var ok = 0
                var blocked = 0
                val undos = mutableListOf<() -> Unit>()
                patches.forEach { p ->
                    // #5：按当前库里的值叠加，而不是每笔都用进队时的同一份旧快照
                    val before = AppStore.store.txs.firstOrNull { it.id == p.tx.id } ?: p.tx
                    val patched = before.copy(
                        category = p.category ?: before.category,
                        amount = p.amount ?: before.amount,
                        merchant = p.merchant ?: before.merchant
                    )
                    AppStore.store.update(patched, notifyLock = false) { applied: Boolean ->
                        if (applied) {
                            ok++
                            (listOf(p.callId) + p.extraCallIds).forEach { settleAudit(it, "accepted") }
                            p.category?.let { newCat ->
                                com.shanji.app.data.SuggestionStore.recordAsync(
                                    ctx, patched.merchant, patched.amount, newCat, patched.category,
                                    source = "chat", txId = patched.id
                                )
                            }
                            undos.add {
                                // #6：字段级撤销，只还原本次 patch 动过的字段
                                val now = AppStore.store.txs.firstOrNull { it.id == p.tx.id }
                                if (now != null) {
                                    AppStore.store.update(
                                        now.copy(
                                            category = if (p.category != null) before.category else now.category,
                                            amount = if (p.amount != null) before.amount else now.amount,
                                            merchant = if (p.merchant != null) before.merchant else now.merchant
                                        )
                                    )
                                    (listOf(p.callId) + p.extraCallIds).forEach { markUndone(it) }
                                }
                            }
                        } else {
                            blocked++
                            (listOf(p.callId) + p.extraCallIds).forEach { settleAudit(it, "rejected") }
                        }
                        remaining--
                        if (remaining == 0) {
                            if (ok > 0) AppSnack.show(
                                ctx,
                                if (ok == 1) "已修改账单" else "已修改 $ok 笔账单",
                                "撤销"
                            ) { undos.asReversed().forEach { it() } }
                            if (blocked > 0) android.widget.Toast.makeText(
                                ctx, "已结账月份的 $blocked 笔没有改动", android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                IosGroup {
                    patches.forEachIndexed { i, p ->
                        IosRow(
                            "${p.tx.merchant} ¥${fmtAmount(p.tx.amount)}",
                            value = changesOf(p)
                        )
                        if (i < patches.lastIndex) IosDivider()
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // 删账确认
    val targets = pendingTxDeletes.filter { it.convId.isBlank() || it.convId == convId }
    if (targets.isNotEmpty()) {
        fun descOf(t: com.shanji.app.data.Tx) =
            "${t.merchant} ¥${fmtAmount(t.amount)}（${Categories.of(t.category).label}）"
        IosFormSheetOverlay(
            title = if (targets.size == 1) "删除这笔账单？" else "删除这 ${targets.size} 笔账单？",
            onDismiss = {
                targets.forEach { settleAudit(it.callId, "rejected") }
                com.shanji.app.data.PendingConfirm.dropTxDeletes(targets)
            },
            trailingText = if (targets.size == 1) "删除" else "全部删除",
            trailingColor = Red,
            onTrailing = {
                com.shanji.app.data.PendingConfirm.dropTxDeletes(targets)
                var remaining = targets.size
                var ok = 0
                var blocked = 0
                val undos = mutableListOf<() -> Unit>()
                targets.forEach { t ->
                    AppStore.store.remove(t.tx.id, notifyLock = false) { applied: Boolean ->
                        if (applied) {
                            ok++
                            settleAudit(t.callId, "accepted")
                            undos.add {
                                AppStore.store.add(t.tx)
                                markUndone(t.callId)
                            }
                        } else {
                            blocked++
                            settleAudit(t.callId, "rejected")
                        }
                        remaining--
                        if (remaining == 0) {
                            if (ok > 0) AppSnack.show(
                                ctx,
                                if (ok == 1) "已删除账单" else "已删除 $ok 笔账单",
                                "撤销"
                            ) { undos.asReversed().forEach { it() } }
                            if (blocked > 0) android.widget.Toast.makeText(
                                ctx, "已结账月份的 $blocked 笔没有删除", android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                IosGroup {
                    targets.forEachIndexed { i, t ->
                        IosRow("${i + 1}. ${descOf(t.tx)}")
                        if (i < targets.lastIndex) IosDivider()
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // v1.31 D5：非自动档的订阅扫描确认弹层。
    // 放这里而不是 MainActivity：订阅扫描要往当前会话里写本地回执，本页确认最顺。
    // 关键修复：确认后真正执行 runSubscribe —— 原来只回一句"你说一声"，用户说了模型再调又被拒，死路。
    val pendingSub = com.shanji.app.data.PendingConfirm.nextSubscribe(convId)
    val subCid = convId
    if (pendingSub != null && subCid != null) {
        IosAlert(
            title = "扫描账单里的订阅？",
            confirmText = "开始扫描",
            onConfirm = {
                com.shanji.app.data.PendingConfirm.dropSubscribe(pendingSub)
                runSubscribe(subCid, pendingSub.callId) { text ->
                    if (text.isNotBlank()) {
                        items.add(ChatItem("s${System.nanoTime()}", "assistant", text))
                        isAtBottom = true
                    }
                }
            },
            onDismiss = {
                com.shanji.app.data.PendingConfirm.dropSubscribe(pendingSub)
                settleAudit(pendingSub.callId, "rejected")
            }
        )
    }


    TraceSheet(
        query = traceQuery,
        onDismiss = { traceQuery = null },
        onEdit = { id -> onEditTx(id) }
    )

    // 重命名
    if (renameTarget != null) {
        IosFormSheetOverlay(
            title = "重命名",
            onDismiss = { renameTarget = null },
            trailingText = "保存",
            onTrailing = {
                renameTarget?.let { t ->
                    scope.launch {
                        withContext(Dispatchers.IO) { ChatStore.rename(ctx, t.id, renameText) }
                    }
                    renameTarget = null
                }
            }
        ) {
            Column(Modifier.fillMaxSize()) {
                IosSectionHeader("名称")
                IosGroup {
                    IosTextFieldRow("名称", renameText, "会话名称") {
                        renameText = it.take(20)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(
    m: ChatItem,
    batchCuts: androidx.compose.runtime.snapshots.SnapshotStateMap<String, List<Int>>,
    batchSettled: androidx.compose.runtime.snapshots.SnapshotStateMap<String, Int>,
    reducedMotion: Boolean,
    onLongPress: () -> Unit,
    onCardAction: (com.shanji.app.data.net.AiCardBtn) -> Unit = {},
    onTrace: (String) -> Unit = {},
    onRetry: (() -> Unit)? = null   // T-5：失败气泡的「重试」，由调用方按「上一条用户提问」算好
) {
    val isUser = m.role == "user"
    // T-5：失败态统一——role=error 一律渲染成一行琥珀提示（可带重试），
    // 不再伪装成正常回答气泡、也不再只是一个转圈到底的空白
    if (m.role == "error") {
        com.shanji.app.ui.common.AiFailBanner(message = m.text, onRetry = onRetry)
        return
    }
    val maxBubble = with(LocalConfiguration.current) { (screenWidthDp * 0.8f).dp }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
        if (isUser) {
            // 用户消息：iMessage 蓝色气泡，右下角收窄成尾巴
            Text(
                m.text,
                fontSize = 17.sp,
                lineHeight = 22.sp,
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .pointerInput(m.id) { detectTapGestures(onLongPress = { onLongPress() }) }
                    .widthIn(max = maxBubble)
                    .background(Primary, RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp))
                    .padding(horizontal = 13.dp, vertical = 8.dp)
            )
        } else {
            // #CARD# 结构化卡片行：从正文剥离，正文走批次揭示，卡片渲染在气泡下方
            val bodyText = m.text.substringBefore("\n#CARD#").substringBefore("#CARD#")
            // T-2 溯源补链：非流式正文渲染前扫一遍金额，能在本机账本里唯一对上（分类, 月份）的才补
            // shanji-trace 链接；账本版本（dataVersion）变了要重算，否则改了账链接还指着旧分类。
            // 流式期间 displayText == bodyText（不补链，避免边生成边变蓝抖动），批次切割逻辑完全不受影响
            val dataVersion = com.shanji.app.data.AppStore.version.value
            val displayText = remember(bodyText, dataVersion, m.streaming) {
                if (m.streaming) com.shanji.app.data.TraceLinks.collapseTrace(bodyText)
                else com.shanji.app.data.TraceLinks.ensure(
                    bodyText, com.shanji.app.data.AppStore.store.txs, java.time.YearMonth.now()
                )
            }
            val card = remember(m.id, m.text) {
                val idx = m.text.indexOf("#CARD#")
                if (idx < 0) null else runCatching {
                    kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                        .decodeFromString<com.shanji.app.data.net.AiCard>(
                            m.text.substring(idx + 6).trim()
                        )
                }.getOrNull()
            }
            // ===== 段落批次揭示：本地播放队列，攒到安全边界整批淡入 =====
            val currentText by rememberUpdatedState(displayText)
            val currentStreaming by rememberUpdatedState(m.streaming)
            // v1.39：批次表初始化从「组合期直接写 SnapshotStateMap」挪到 effect 里。
            // 原来的写法是 composition 里 `if (m.id !in batchCuts) { batchCuts[m.id] = … }`，
            // 属 Compose 反模式：重组期间写状态会让同一帧内反复触发重组，快照写入与布局不同步。
            LaunchedEffect(m.id) {
                if (m.id !in batchCuts) {
                    // 空缓冲新任务 → 从零攒批；已有缓冲（切回/历史）→ 立即全文渲染（规则4）
                    val instant = !(m.streaming && displayText.isEmpty())
                    batchCuts[m.id] = if (instant) listOf(displayText.length) else emptyList()
                    batchSettled[m.id] = if (instant) 1 else 0
                }
            }
            // 终态一律整段渲染：补链后文本长度会变（插入 [金额](shanji-trace:…)），
            // 流式期间攒下的切割点是按旧长度算的，继续沿用会把结尾截掉或错位。
            // 只有 m.streaming 期间才走批次揭示；定稿/历史消息直接一整块。
            // 首帧 effect 还没跑：用与初始化同口径的临时值（有缓冲=整段、空缓冲=空列表），
            // 避免先闪一个光标再跳成全文。
            val cuts = if (m.streaming) {
                batchCuts[m.id] ?: if (displayText.isEmpty()) emptyList() else listOf(displayText.length)
            } else {
                listOf(displayText.length)
            }
            // 批次切割与 MarkdownText 一律用 displayText（流式时它就等于 bodyText，补链只在终态发生）
            val full = displayText

            // 播放驱动：按安全边界逐批揭示；上一批淡入完成才切下一批（有界节奏）
            LaunchedEffect(m.id, m.streaming) {
                if (!m.streaming) return@LaunchedEffect
                while (true) {
                    delay(80)
                    val text = currentText
                    val streaming = currentStreaming
                    val cs = batchCuts[m.id] ?: break
                    val settled = batchSettled[m.id] ?: 0
                    if (cs.size > settled) continue          // 上一批还在淡入
                    val revealed = cs.lastOrNull() ?: 0
                    if (revealed >= text.length) {
                        if (!streaming) break                // 完成且已全部揭示
                        continue                             // 等更多文本
                    }
                    val cut = nextRevealCut(text, revealed, streamDone = !streaming) ?: continue
                    if (cut <= revealed) continue
                    batchCuts[m.id] = cs + cut
                }
            }

            // 闪烁光标（streaming 尾部；reduced-motion 下不闪常显）
            var blink by remember(m.id) { mutableStateOf(true) }
            LaunchedEffect(m.id, m.streaming, reducedMotion) {
                if (!m.streaming || reducedMotion) return@LaunchedEffect
                while (true) { delay(500); blink = !blink }
            }

            Column(
                Modifier
                    .widthIn(max = maxBubble)
                    .background(
                        MaterialTheme.colorScheme.surfaceVariant,
                        RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp)
                    )
                    .pointerInput(m.id) { detectTapGestures(onLongPress = { onLongPress() }) }
                    .padding(horizontal = 13.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (cuts.isEmpty()) {
                    // 预缓冲期：尚无批次 → 独立活动光标
                    if (m.streaming) Text("▍", fontSize = 14.sp, color = Primary)
                } else {
                    var start = 0
                    cuts.forEachIndexed { i, rawEnd ->
                        val s = start.coerceAtMost(full.length)
                        val e = rawEnd.coerceAtMost(full.length)
                        if (e > s) {
                            val seg = full.substring(s, e)
                            val isLast = i == cuts.lastIndex
                            // 尾批光标：trim 尾部换行再接，避免光标自成一块；旧批不持光标 → 不重排
                            val body = seg.dropLastWhile { it == '\n' }
                            val tailNl = seg.length - body.length
                            val cursor = if (isLast && m.streaming && (blink || reducedMotion)) "▍" else ""
                            val cursorPart = when {
                                cursor.isEmpty() -> ""
                                body.endsWith("```") || body.endsWith("|") -> "\n$cursor" // 围栏/表格行后换行，防破坏行结构
                                else -> cursor
                            }
                            val segText = body + cursorPart + "\n".repeat(tailNl)
                            if (body.isBlank() && cursorPart.isNotBlank()) {
                                // 只有光标、没有正文的空批次：不单独渲染气泡，直接标记已出队
                                LaunchedEffect(m.id, i, cuts.size) { batchSettled[m.id] = i + 1 }
                            } else key(i) {
                                // 历史消息与定稿首帧直接可见，避免批次初始化抢先完成后透明度一直停在 0。
                                val alpha = remember(m.id, m.streaming, i) {
                                    Animatable(if (!m.streaming || i < (batchSettled[m.id] ?: 0)) 1f else 0f)
                                }
                                LaunchedEffect(m.id, m.streaming, i) {
                                    if (m.streaming) {
                                        if (reducedMotion || i < (batchSettled[m.id] ?: 0)) alpha.snapTo(1f)
                                        else alpha.animateTo(1f, tween(180))
                                        batchSettled[m.id] = maxOf(batchSettled[m.id] ?: 0, i + 1)
                                    }
                                }
                                MarkdownText(
                                    segText,
                                    Modifier.fillMaxWidth().alpha(alpha.value),
                                    onLink = { onTrace(it) }
                                )
                            }
                        }
                        start = rawEnd
                    }
                }
                // 结构化卡片：标题 + 要点行 + 可点按钮（AI 结论落到操作）
                if (card != null && cuts.isNotEmpty()) {
                    AiCardView(card, onClick = { onCardAction(it) })
                }
            }
        }
    }
}

/** AI 结构化卡片：气泡内白底卡片，标题/要点/操作按钮 */
@Composable
private fun AiCardView(card: com.shanji.app.data.net.AiCard, onClick: (com.shanji.app.data.net.AiCardBtn) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        // v1.22：6dp 让标题和下面的按钮几乎贴在一起（实测标题底到按钮顶只有 6dp），
// 抬到 8dp，并给按钮行再补 4dp —— 视觉上标题与动作按钮之间才有"分段"感
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(card.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        // T-1：AI 生成内容合规标识。只挂在结构化卡片上（普通气泡每条都挂会变成噪音，反而没人看）
        if (card.buttons.any { it.params["origin"]?.toString()?.trim('"') == "mealLocal" }) {
            com.shanji.app.ui.common.AiBadge(label = "本机计算 · 含餐次识别")
        } else com.shanji.app.ui.common.AiBadge()
        card.lines.forEach {
            Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 18.sp)
        }
        InsightActions(card.buttons, onClick)
    }
}

/** 长按操作表单行：48dp 触摸目标 */
@Composable
private fun SheetActionRow(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon, null,
            tint = if (danger) Red else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(14.dp))
        Text(label, fontSize = 15.sp, color = if (danger) Red else MaterialTheme.colorScheme.onSurface)
    }
}

/** iMessage 风格「正在输入」三点气泡 */
@Composable
private fun TypingIndicator() {
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "typing")
    Row(
        Modifier
            .background(
                MaterialTheme.colorScheme.surfaceVariant,
                RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp)
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(3) { i ->
            val alpha by transition.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                    animation = tween(600, delayMillis = i * 150),
                    repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                ),
                label = "dot$i"
            )
            Box(
                Modifier.size(7.dp).background(
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
                    CircleShape
                )
            )
        }
    }
}

@Composable
private fun ChatStart(ym: YearMonth, onTool: (String) -> Unit, onCategory: (String) -> Unit, onPrompt: (String) -> Unit) {
    val version = AppStore.version.value
    val entries = remember(ym, version) { Ledger.monthTx(AppStore.store.txs, ym).filter { it.type == "expense" } }
    val top = remember(entries) { Ledger.categoryBreakdown(entries).firstOrNull() }
    val month = if (ym == YearMonth.now()) "本月" else "${ym.year}年${ym.monthValue}月"
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text("想了解哪笔开销？", fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 34.sp)
        Spacer(Modifier.height(15.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(androidx.compose.ui.graphics.Color(0xff1b1b1e)).padding(18.dp)) {
            val white = androidx.compose.ui.graphics.Color.White
            var masked by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${month}支出  ·  ${entries.size} 笔", fontSize = 13.sp, color = white.copy(alpha = .76f), modifier = Modifier.weight(1f))
                IconButton(onClick = { masked = !masked }, modifier = Modifier.size(32.dp)) {
                    Icon(if (masked) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        if (masked) "显示支出" else "隐藏支出", Modifier.size(20.dp), tint = white.copy(alpha = .8f))
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(if (masked) "••••••" else "¥" + fmtAmount(entries.sumOf { it.amount }), fontSize = 31.sp, fontWeight = FontWeight.Bold, color = white)
            if (top != null) {
                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(white.copy(alpha = .16f)))
                Row(Modifier.fillMaxWidth().clickable { onCategory(top.cat.key) }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(transactionIcon("expense", top.cat.key), null, Modifier.size(18.dp), tint = white)
                    Spacer(Modifier.width(8.dp))
                    Text("${top.cat.label}占比最高 · ${top.pct}%", color = white, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("查明细  ›", color = white, fontSize = 13.sp)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf("购买分析" to Icons.Outlined.ShoppingBag, "生活实验室" to Icons.Outlined.Science).forEach { (label, glyph) ->
                Surface(onClick = { onTool(label) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(17.dp)) {
                    Row(Modifier.heightIn(min = 54.dp).padding(horizontal = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(glyph, null, Modifier.size(19.dp))
                        Spacer(Modifier.width(9.dp))
                        Text(label, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
        Spacer(Modifier.height(22.dp))
        Text("从账本提问", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        val category = top?.cat?.label ?: "餐饮"
        val prompts = listOf(
            Triple(Icons.AutoMirrored.Outlined.ShowChart, "比较月度开销", monthComparisonPrompt(ym)),
            Triple(Icons.Outlined.Search, "查找${category}支出", "帮我找出${month}金额最高的三笔${category}支出。"),
            Triple(Icons.Outlined.PieChart, "制定预算", "参考${month}的收支，给我一份分类预算建议。"),
            Triple(Icons.Outlined.Edit, "一句话记账", "帮我记一笔支出，"),
            Triple(Icons.Outlined.Schedule, "午饭账单", "这个月午饭花了多少钱？")
        )
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.surface)) {
            prompts.forEachIndexed { index, (icon, title, prompt) ->
                if (index > 0) com.shanji.app.ui.common.IosDivider(54.dp)
                Row(Modifier.fillMaxWidth().clickable { onPrompt(prompt) }.heightIn(min = 68.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, Modifier.size(21.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                        Text(if (index == 3) "填入金额和事项，确认后入账" else prompt, fontSize = 12.sp,
                            lineHeight = 17.sp, color = colors.onSurfaceVariant)
                    }
                    Icon(Icons.Outlined.SouthEast, "填入草稿", Modifier.size(17.dp), tint = colors.onSurfaceVariant)
                }
            }
        }
    }
}

internal fun monthComparisonPrompt(ym: YearMonth): String {
    fun label(value: YearMonth) = "${value.year}年${value.monthValue}月"
    return "${label(ym)}和${label(ym.minusMonths(1))}相比，哪些分类的支出变化最大？"
}
