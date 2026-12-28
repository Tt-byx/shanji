package com.shanji.app.ui

import com.shanji.app.data.Ledgers

import com.shanji.app.data.FrequentItem
import com.shanji.app.data.FrequentItems
import com.shanji.app.data.MealHabits

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.TextButton
import com.shanji.app.data.duration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.shanji.app.data.AiClient
import com.shanji.app.data.AppStore
import com.shanji.app.data.Categories
import com.shanji.app.data.SyncManager
import com.shanji.app.data.Tx
import com.shanji.app.data.TxStore
import com.shanji.app.data.UndoEntry
import com.shanji.app.data.UndoStore
import com.shanji.app.data.alignCategoryToType
import com.shanji.app.data.fmtAmount
import com.shanji.app.data.fmtInput
import com.shanji.app.data.newTx
import com.shanji.app.data.parseInputMoney
import com.shanji.app.data.round2
import com.shanji.app.data.toLocalDateTime
import com.shanji.app.ui.common.ButtonLabel
import com.shanji.app.ui.common.ChipFlow
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.material.icons.filled.AutoAwesome
import com.shanji.app.ui.common.IosFormSheet
import com.shanji.app.ui.common.IosGroup
import com.shanji.app.ui.common.IosDivider
import com.shanji.app.ui.common.IosRow
import com.shanji.app.ui.common.IosSectionHeader
import com.shanji.app.ui.common.IosSegmented
import com.shanji.app.ui.common.IosTextButton
import com.shanji.app.ui.common.IosAlert
import com.shanji.app.ui.common.IosDatePickerOverlay
import com.shanji.app.ui.common.IosWheel
import com.shanji.app.ui.common.bringIntoViewOnFocus
import com.shanji.app.ui.common.PillChip
import com.shanji.app.ui.theme.ChipGray
import com.shanji.app.ui.theme.Red
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.abs

/**
 * 记账表单（新增 + 编辑共用）。
 * editing == null 为新增；否则编辑现有账单（含删除入口）。
 * presetAmount / presetDateTime：AI 识别预填（仅新增时生效）。
 * presetFromTx：一键重复上一笔（调研 4.3 / 档二#6）——拿历史账单当模板预填，仅新增时生效。
 * source: manual=手动记账；share=分享截图进来
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
fun RecordSheet(
    editing: Tx?,
    onDismiss: () -> Unit,
    source: String = "manual",
    presetMerchant: String = "",
    presetAmount: Double? = null,
    presetDateTime: LocalDateTime? = null,
    presetCategory: String = "",
    initialType: String = "expense",
    // 追加在末尾：既有调用点（HomeScreen / MainActivity / 分享页）都不需要改，参数顺序不动
    presetFromTx: Tx? = null,
    /** B-3：AI 建议的来源（parse/vision/classify/chat）；null = 按老规则推断 */
    aiSource: String? = null,
    /** v1.27.3：AI 当时判定的收支方向（expense/income）；null = 没有 AI 方向可对照，不记方向留痕 */
    aiSuggestedType: String? = null,
    /**
     * D2（v1.30）：这条预填来自哪次 tool_call（add_tx）。
     * 保存 → 审计行 accepted；直接关掉 → rejected。不传则纯手动记账，不碰审计。
     */
    auditCallId: String = "",
    onRecorded: (Tx) -> Unit = {}
) {
    val quickEntry = editing == null && source == "manual" && presetFromTx == null &&
        presetAmount == null && presetMerchant.isBlank() && aiSource == null && auditCallId.isBlank()
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val scroll = rememberScrollState()
    var lastSaved by remember { mutableStateOf<UndoEntry?>(null) }
    val store = AppStore.store
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    // 档零#2：金额框打开即聚焦（数字键盘直接可用，省 2~3 次触控）
    val amountFocus = remember { FocusRequester() }
    val merchantFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (editing == null && (!quickEntry || initialType == "transfer")) {
            kotlinx.coroutines.delay(350) // 等弹层入场动画，避免焦点被动画打断
            runCatching { amountFocus.requestFocus() }
        }
    }

    // 自然语言记账：一句话 → AI 解析 → 回填下方字段（不直接入库）
    var nlText by remember { mutableStateOf("") }
    var nlParsing by remember { mutableStateOf(false) }
    var nlError by remember { mutableStateOf<String?>(null) }

    // ===== 起手值 =====
    // 起手类型：编辑沿用账单原类型；"重复上一笔"用模板类型；其余用调用方给的 initialType。
    // adjust 只由账户对账生成、不进记账弹层——万一当模板传进来也按支出起手，
    // 否则类型选择器三格全不亮，用户会卡在一个看不见的选中项上。
    val startType = editing?.type
        ?: presetFromTx?.type?.takeIf { it != "adjust" }
        ?: initialType
    // 是否带着 AI/截图预填进来的（区别于用户手点"记一笔"）
    // 用来区分"A-01 兜底"与"手动默认值"两种场景，见下面的分类兜底
    val hasAiPreset = presetFromTx == null && (presetAmount != null || presetMerchant.isNotBlank())
    // 起手分类：编辑值 > 上一笔模板 > AI/截图预填（中文标签也转 key）> 兜底
    val startCategory = editing?.category
        ?: presetFromTx?.category
        // D8：预填不再「认不出就丢弃」——key/中文标签都转换（餐饮→dining），认不出才回退
        ?: com.shanji.app.data.normalizeCatKey(presetCategory)
        // v1.22：兜底分两种，原来一刀切成 other 是过度修正——
        // · AI/截图预填但没给出可用分类 → other（A-01：别把整本账钉成"餐饮"，且 catConfirmed
        //   本来就是 false，不会写进规则库污染学习）；
        // · 纯手动新记一笔（没有预填）→ dining。餐饮是最高频分类，原来也默认它；
        //   改成 other 的副作用是"用户不点分类直接保存 → 账全进其他"，反而制造更多待归类。
        ?: when {
            hasAiPreset -> "other"
            startType == "income" -> "in_salary"
            else -> Ledgers.category(ctx)
        }

    var type by remember { mutableStateOf(startType) }
    var amountText by remember {
        mutableStateOf(
            // 金额输入框一律用 fmtInput（无千分位）回填，见 Ledger.fmtInput 的说明：
            // 旧代码用 fmtAmount 带逗号，AI 解析出 ¥8,000 时保存按钮会直接变灰
            editing?.let { fmtInput(it.amount) }
                // 模板优先于截图/AI 预填：用户显式点了"跟上次一样"，意图比识别结果更强
                ?: presetFromTx?.amount?.takeIf { it > 0 }?.let { fmtInput(it) }
                ?: presetAmount?.takeIf { it > 0 }?.let { fmtInput(it) }
                ?: ""
        )
    }
    var merchant by remember {
        mutableStateOf(editing?.merchant ?: presetFromTx?.merchant ?: presetMerchant)
    }
    var category by remember {
        // A19：分类必须落在当前类型的分类集里——预填的「餐饮」跟着收入起手时要收口到 in_other，
        // 否则收入统计里会冒出一个"餐饮"
        mutableStateOf(alignCategoryToType(startType, startCategory))
    }
    // A-01：分类是否有可信来源（用户点选 / AI 识别或解析给出 / 规则带出 / 上一笔模板）。
    // false = 只是兜底的 other → 保存时**不写规则库**，否则一条脏规则会反过来压掉 AI 的正确判断（越用越差）。
    var catConfirmed by remember {
        mutableStateOf(
            editing != null || presetFromTx != null ||
                com.shanji.app.data.normalizeCatKey(presetCategory) != null
        )
    }
    // N3 留痕：AI 这次给出的分类建议（用户最后可能改掉，所以必须单独留一份）。
    // 来源只有两条路：AI/截图预填带进来的分类，或下方「一句话记账」解析出的分类；
    // 本地规则兜底、重复上一笔、纯手动都不算 AI 建议 → 保持 null，保存时不记。
    var aiSuggestedCategory by remember {
        mutableStateOf<String?>(
            if (hasAiPreset) com.shanji.app.data.normalizeCatKey(presetCategory) else null
        )
    }
    // v1.27.3 方向留痕：AI 一句话解析/对话卡片给出的 expense|income，保存后与最终 type 对照。
    // 与分类留痕分开存（fieldName=direction），因为方向错会把整月收支算反。
    var aiSuggestedTypeState by remember { mutableStateOf<String?>(aiSuggestedType) }
    var note by remember { mutableStateOf(editing?.note?.removePrefix("备注：") ?: "") }
    var dateTime by remember {
        mutableStateOf(
            // 模板只借字段、不借时间——"重复上一笔"记的是现在这一笔的花销，不是把上次那笔再记一遍
            editing?.let { toLocalDateTime(it.ts) }
                ?: presetDateTime
                ?: LocalDateTime.now()
        )
    }
    // A9 手续费：只有转账要填。编辑时带出原值；模板不复制它（手续费是那次操作的附加成本，不是模板的一部分）
    var feeText by remember {
        mutableStateOf(editing?.fee?.takeIf { it > 0 }?.let { fmtInput(it) } ?: "")
    }
    // 「复制上一笔」的回执：一行轻提示比 Toast 轻，不挡键盘和表单

    // 档零#7：手工记账也走规则预测（见下方 LaunchedEffect），这里只声明交互状态

    val habits = remember(AppStore.version.value) { MealHabits(store.txs) }
    val mealGuess = if (type == "expense" && category == "dining" &&
        merchant.isNotBlank() && note.length <= 92) habits.predict(merchant, note, dateTime.hour) else null
    var mealChoice by remember(mealGuess, merchant, dateTime.hour) { mutableStateOf<String?>(null) }
    val meal = mealGuess?.let { mealChoice ?: it }
    var showTimePicker by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // 保存进行中闸门：写库是异步的，弹层在回调前不关，连点两下会落成两笔一模一样的账
    var saving by remember { mutableStateOf(false) }
    // 删除是不可逆操作，且入口和标题并排容易误触 → 二次确认
    var confirmDelete by remember { mutableStateOf(false) }
    // 档零#7：用户手动点过分类后，不再让智能预选覆盖他的选择。
    // 上一笔模板带出的分类同样算"已定"——否则输入商户后预测会把它盖成别的分类。
    var catTouched by remember { mutableStateOf(editing != null || presetFromTx != null) }
    val accountList = com.shanji.app.data.AppStore.accounts.list
    // 档零#7：记住上次账户——新开一笔沿用最近一次用过的账户（仍需在列表里才生效）
    val prefs = ctx.getSharedPreferences(com.shanji.app.data.Ledgers.key(ctx, "shanji_flags"), android.content.Context.MODE_PRIVATE)
    var accountId by remember {
        mutableStateOf(
            editing?.accountId
                // 模板带的账户（同样要求还在列表里——那个账户可能已经被删了）
                ?: presetFromTx?.accountId?.takeIf { id -> accountList.any { it.id == id } }
                ?: prefs.getString("last_account_id", null)
                    ?.takeIf { id -> accountList.any { it.id == id } }
                ?: com.shanji.app.data.AppStore.accounts.defaultId()
        )
    }
    var toAccountId by remember {
        mutableStateOf(
            editing?.toAccountId?.takeIf { it.isNotEmpty() }
                ?: presetFromTx?.toAccountId?.takeIf { it.isNotEmpty() }
                ?: accountList.firstOrNull { it.id != accountId }?.id ?: ""
        )
    }

    // 档零#7：手工记账也走规则预测——输入商户/金额时按「商户+金额区间+时段+账户」带出分类。
    // 只在用户没手动点过分类时生效；AI 一句话解析路径本来就会先查规则，这里补的是纯手工路径。
    // 两个 key 的取舍（v1.21 确认现状正确）：
    // - dateTime.hour 在签名里：改日期（昨天/前天）但不动时段 → 不重算；改时段才重算。
    // - type 故意**不放进** key：支出↔收入切换不该触发一次重算，否则刚对齐好的 in_* 分类
    //   会被支出规则盖掉。只在 body 里守「支出才有可预测的规则库」。
    androidx.compose.runtime.LaunchedEffect(merchant, amountText, dateTime.hour, accountId, catTouched) {
        if (editing != null || catTouched || type != "expense" || merchant.isBlank()) return@LaunchedEffect
        val amt = parseInputMoney(amountText) ?: 0.0
        val cat = com.shanji.app.data.CategoryLearner.predict(
            ctx, merchant, amount = amt, hour = dateTime.hour, accountId = accountId
        )
        if (cat != null && Categories.all.any { it.key == cat }) { category = cat; catConfirmed = true }
    }

    /**
     * 切换账单类型（A19）：分类集跟着类型走。
     * 支出↔收入切换时，原分类多半不属于目标分类集（dining 混进收入会污染收入统计），
     * 用 [alignCategoryToType] 收口到 in_other / other。
     *
     * 两个状态位要保住语义：
     * - catTouched 保持原值：用户没真的点过分类，手动点过的选择不该被这次切换"洗白"；
     * - catConfirmed 在**发生纠正时**置 false：纠正后的值不是用户确认的——
     *   不这么做的话，保存时会把「商户 → in_other」这条系统兜底当成用户规则写进规则库（A-01 的脏规则）。
     * 转账不选分类，切过去时不纠正（保存时 finalCat 直接给 other）。
     */
    fun switchType(next: String) {
        if (next == type) return
        type = next
        if (next == "transfer") return
        val aligned = alignCategoryToType(next, category)
        if (aligned != category) {
            category = aligned
            catConfirmed = false
        }
    }

    /**
     * 一键重复上一笔（调研 4.3 / 档二#6）：每天同一杯咖啡、同一份早饭是最高频的场景，
     * 手打商户和金额是纯浪费。取**最近一笔真实收支**回填表单，时间保持"现在"。
     * 排除 transfer / adjust：转账要另一个账户、对账差额根本不是花销，都不该被当成模板。
     */
    fun copyLastTx() {
        val last = store.txs
            .filter { it.type != "transfer" && it.type != "adjust" }
            .maxByOrNull { it.ts }
        if (last == null) {
                return
        }
        // 过滤后只剩 expense / income，非 income 一律按支出处理
        val t = if (last.type == "income") "income" else "expense"
        type = t
        amountText = fmtInput(last.amount)
        merchant = last.merchant
        category = alignCategoryToType(t, last.category)
        // 账户还在才沿用（那条账户可能已经被删了）
        last.accountId.takeIf { id -> accountList.any { it.id == id } }?.let { accountId = it }
        // 时间不复制：记的是"这次"花销；手续费也不复制（不是这笔的附加成本）
        dateTime = LocalDateTime.now()
        feeText = ""
        error = null
        // 商户+分类都是现成的 → 守住智能预选，别让预测把模板分类盖掉（与 presetFromTx 同一理由）
        catTouched = true
        catConfirmed = true
    }

    // 商店版直接用本机规则，个人版在联网分析失败时也可走这条路径。
    fun fillFromLocal(text: String, aiFailure: String? = null) {
        val local = com.shanji.app.data.LocalParser.parse(text)
        if (local == null) {
            nlError = aiFailure ?: "请写上数字金额，例如「午餐 18 元」"
            return
        }
        amountText = fmtInput(local.amount)
        resolveAiDateTime(local.date?.toString().orEmpty(), local.time?.toString().orEmpty(), dateTime)
            ?.let { dateTime = it }
        merchant = local.merchant
        type = local.type
        val learned = if (type == "expense") {
            com.shanji.app.data.CategoryLearner.predict(ctx, merchant, local.amount, dateTime.hour, accountId)
        } else null
        category = alignCategoryToType(type, learned ?: local.category)
        // 不用规则推断反过来训练自身，也不将本机解析计入 AI 采纳。
        catConfirmed = false
        aiSuggestedCategory = null
        aiSuggestedTypeState = null
        nlError = if (Ledgers.offline) null else "AI 不可用，已用本地规则填入，请核对金额和分类"
        if (Ledgers.offline) {
            nlText = ""
            focusManager.clearFocus()
            scope.launch { scroll.animateScrollTo(0) }
        }
    }

    /** 一句话记账只回填字段，保存前可继续修改。 */
    fun doParse(raw: String) {
        val text = raw.trim()
        if (text.isEmpty() || nlParsing) return
        if (Ledgers.offline) {
            fillFromLocal(text)
            return
        }
        nlParsing = true; nlError = null
        scope.launch {
            // 已学到的规则一起发给 AI：商户+金额+时段 → 分类，越用越准
            val rules = com.shanji.app.data.CategoryLearner.aiRules(ctx)
            runCatching { AiClient.parse(ctx, text, rules = rules) }
                .onSuccess { p ->
                    amountText = fmtInput(p.amount)
                    // 时间回填（v1.21）：AI 说了日期/时刻才改。必须放在分类预测之前——
                    // CategoryLearner 的时段规则读的是 dateTime.hour，先落时间才能按正确的时段猜分类。
                    // 这句话没提时间时 p.date/p.time 都是空串，函数返回 null，用户原来的选择原样保留。
                    val aiTime = resolveAiDateTime(p.date, p.time, dateTime)
                    if (aiTime != null) dateTime = aiTime
                    if (p.merchant.isNotBlank()) merchant = p.merchant
                    // A19：先落类型——收入/支出分类集不同，类型是"这个分类合不合法"的判断依据
                    if (p.type == "income") type = "income"
                    // 学过的规则优先于 AI 建议（规则库只学支出）；没命中再用 AI 分类
                    val learned = p.merchant.takeIf { it.isNotBlank() }?.let {
                        com.shanji.app.data.CategoryLearner.predict(ctx, it, p.amount, dateTime.hour, accountId)
                    }
                    // AI 分类先归一到 key（中文标签也可能来，G11），再要求它属于当前类型的分类集：
                    // 收入下只认 in_*、支出下只认普通 key，串台的直接丢掉（退回到规则/原值）
                    val aiCat = com.shanji.app.data.normalizeCatKey(p.category)
                        ?.takeIf { Categories.isIncomeKey(it) == (type == "income") }
                    // 收入类型下不拿支出规则去压 AI 给的收入分类，否则「工资」会被 learned 挤成 in_other
                    val picked = if (type == "income") aiCat else (learned ?: aiCat)
                    // v1.27.3：AI 这次判的方向（服务端默认 expense，收入会显式给 income）
                    aiSuggestedTypeState = p.type.takeIf { it == "expense" || it == "income" }
                    // N3 留痕：记 **AI 原始建议**（aiCat），不是被本地规则覆盖后的 picked——
                    // 否则"AI 说餐饮、用户自己的规则把它改成购物"会被记成 AI 采纳，准确率虚高。
                    aiSuggestedCategory = aiCat
                    // 无论走哪条路径落地都按类型对齐，避免收入账单挂着支出分类
                    category = alignCategoryToType(type, picked ?: category)
                    // AI/规则给了分类 = 可信来源，允许写规则库；纯兜底的 other 不写（A-01）
                    if (picked != null) catConfirmed = true
                    if (p.note.isNotBlank()) note = p.note
                    nlText = ""; nlParsing = false
                }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    fillFromLocal(text, e.message)
                    nlParsing = false
                }
        }
    }

    var voiceBusy by remember { mutableStateOf(false) }

    /** D2：把「用户到底记没记」回写到审计行（失败静默，审计不能拦记账） */
    fun settleAudit(accepted: Boolean) {
        if (auditCallId.isBlank()) return
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching {
                com.shanji.app.data.db.AppDatabase.getInstance(ctx).toolCallDao()
                    .decideByCallId(auditCallId, if (accepted) "accepted" else "rejected")
                // v1.31 #10：审计决定变化 → 角标事件刷新
                com.shanji.app.data.TodoBadge.bump()
            }
        }
    }

    /** 保存（新增 / 编辑共用；校验 → 写库 → 学习 → 撤销快照） */
    fun saveTx(again: Boolean = false) {
        if (saving) return
        val amount = parseInputMoney(amountText)
        // A9：手续费只在转账里有意义——从转账改回支出时，旧输入不能漏进库；
        // 输入允许出现第三位小数，这里先收口到分（newTx 也会 round，editing.copy 不会）
        val fee = if (type == "transfer") round2(parseInputMoney(feeText) ?: 0.0) else 0.0
        // 校验顺序固定：金额 → 商户 → 转入账户空 → 转入=转出
        when {
            amount == null || !amount.isFinite() || amount <= 0 || round2(amount) != amount -> error = "请输入大于零且最多两位小数的金额"
            type != "transfer" && merchant.isBlank() && !quickEntry -> error = "请填写商户或事项"
            // A13：转入账户为空必须拦。Ledger 只按 accountId 扣钱、没有入账端，
            // 空值一路放行就是"钱凭空消失"（原来只校验了转出==转入）
            type == "transfer" && toAccountId.isBlank() -> error = "请选择转入账户"
            type == "transfer" && accountId == toAccountId -> error = "转出和转入账户不能相同"
            else -> {
                val ts = dateTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                val finalMerchant = if (type == "transfer") "转账"
                    else merchant.ifBlank { Categories.of(alignCategoryToType(type, category)).label }
                // A19：分类与类型对齐后再入库/学习（收入必须 in_*，否则统计里会冒出支出分类）
                val finalCat = if (type == "transfer") "other" else alignCategoryToType(type, category)
                // 超支提醒：计算记账前的已花额（用保存前的账面算，越线判断才准）
                val ym = java.time.YearMonth.of(dateTime.year, dateTime.monthValue)
                val oldTotal = com.shanji.app.data.BudgetCalc.spentTotal(store.txs, ym)
                val oldCat = com.shanji.app.data.BudgetCalc.spentOf(store.txs, ym, finalCat)
                val addAmt = if (type == "expense") amount else 0.0
                // 档零#7：记住本次账户，下次新开一笔默认带出
                prefs.edit().putString("last_account_id", accountId).apply()
                // Editing an older expense must not add an inferred tag without a selection.
                val finalNote = if (meal == null || editing != null && mealChoice == null) note
                    else (note.trim() + " " + if (meal == MealHabits.SKIP) meal else "#$meal").trim()
                val txToSave = if (editing == null) {
                    newTx(
                        type, amount, finalMerchant, finalCat,
                        finalNote,
                        ts, source,
                        accountId = accountId,
                        toAccountId = if (type == "transfer") toAccountId else "",
                        fee = fee
                    )
                } else {
                    editing.copy(
                        type = type, amount = amount, merchant = finalMerchant,
                        category = finalCat, note = finalNote, ts = ts,
                        accountId = accountId,
                        toAccountId = if (type == "transfer") toAccountId else "",
                        fee = fee
                    )
                }

                /**
                 * v1.31 N2：只有**真正写进库**之后才做善后（学习/留痕/审计 accepted/撤销提示）。
                 * 原来 store.add/update 是异步 fire-and-forget，代码先报"已记 ¥x"再交给协程写，
                 * 锁定月被拦下时用户看到成功、库里却没有这笔。
                 */
                fun afterSaved(savedTx: com.shanji.app.data.Tx) {
                    // 学习：记住这次的 商户+金额区间+时段+账户 → 分类（下次自动带出）。
                    // A-01：分类只是兜底 other（截图没识别出、用户也没点选）时不写规则库，
                    // 否则这条脏规则会永久压掉下次 AI 的正确判断。
                    if (type != "transfer" && catConfirmed && merchant.isNotBlank()) {
                        com.shanji.app.data.CategoryLearner.learn(
                            ctx, finalMerchant, finalCat,
                            amount = amount, hour = dateTime.hour, accountId = accountId
                        )
                    }
                    // N3 留痕：AI/截图给过分类建议的新增账单，保存后记一条（建议 → 最终）。
                    if (editing == null && type != "transfer" && !aiSuggestedCategory.isNullOrBlank()) {
                        com.shanji.app.data.SuggestionStore.recordAsync(
                            ctx, finalMerchant, amount, aiSuggestedCategory!!, finalCat,
                            source = aiSource ?: if (source == "share") "vision" else "parse",
                            txId = savedTx.id
                        )
                    }
                    // v1.27.3 方向留痕：每一次 AI 给过方向的保存都记一行（分母要含判对的）
                    aiSuggestedTypeState?.let { aiType ->
                        if (editing == null && type != "transfer") {
                            com.shanji.app.data.SuggestionStore.recordAsync(
                                ctx, finalMerchant, amount, aiType, type,
                                source = aiSource ?: if (source == "share") "vision" else "parse",
                                txId = savedTx.id,
                                fieldName = "direction"
                            )
                        }
                    }
                    // 刚越过预算 → Toast 提醒
                    val totalBudget = com.shanji.app.data.AppStore.budgets.total()
                    if (addAmt > 0 && ym == java.time.YearMonth.now()) {
                        val catBudget = com.shanji.app.data.AppStore.budgets.ofCategory(finalCat)
                        if (com.shanji.app.data.BudgetCalc.justCrossed(oldCat, oldCat + addAmt, catBudget)) {
                            android.widget.Toast.makeText(
                                ctx, "⚠ 已超出「${com.shanji.app.data.Categories.of(finalCat).label}」预算",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        } else if (com.shanji.app.data.BudgetCalc.justCrossed(oldTotal, oldTotal + addAmt, totalBudget)) {
                            android.widget.Toast.makeText(
                                ctx, "⚠ 已超出本月总预算", android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                    onRecorded(savedTx)
                    settleAudit(accepted = true)
                    if (!again) onDismiss()
                    // 档零#3：保存后必须有反馈 + 可撤销（落盘 5 分钟）。
                    val label = if (editing == null) "已记 ¥${fmtAmount(amount)} · ${finalMerchant}"
                    else "已保存修改 · ${finalMerchant}"
                    val entry = UndoEntry(
                        kind = if (editing == null) "txAdd" else "txEdit",
                        label = label,
                        // editing 非空 = 编辑 → 存旧快照；为空 = 新增 → 存刚存的那笔
                        payload = UndoStore.encodeTxs(listOf(editing ?: savedTx)),
                        at = System.currentTimeMillis(),
                        // D2 收尾（v1.31）：带上 AI 工具调用 id —— 保存后点撤销时审计要写 undone
                        toolCallId = auditCallId
                    )
                    UndoStore.put(ctx, entry)
                    if (again) {
                        if (dateTime.toLocalDate() == LocalDate.now()) dateTime = LocalDateTime.now()
                        lastSaved = entry
                        amountText = ""
                        merchant = ""
                        note = ""
                        feeText = ""
                        nlText = ""
                        nlError = null
                        aiSuggestedCategory = null
                        aiSuggestedTypeState = null
                        error = null
                        showTimePicker = false
                        saving = false
                        focusManager.clearFocus()
                        scope.launch { scroll.scrollTo(0) }
                        return
                    }
                    AppSnack.show(
                        ctx, label, actionLabel = "撤销",
                        onAction = { replayUndo(ctx, store, entry) }
                    )
                }

                val onWritten: (Boolean) -> Unit = { ok ->
                    if (ok) afterSaved(txToSave)
                    else {
                        // 锁定月被拦：弹层还开着，闸门必须放开，否则「保存」永久变灰
                        error = "未能保存，请检查月结状态或稍后重试"
                        saving = false
                    }
                }
                saving = true
                if (editing == null) store.add(txToSave, onWritten)
                else store.update(txToSave, onDone = onWritten)
            }
        }
    }

    IosFormSheet(
        title = if (editing == null) "记一笔" else "编辑账单",
        onDismiss = {
            // D2：没走保存就直接关掉 = 用户放弃了这次 AI 预填 → 审计 rejected，
            // 否则 add_tx 的 pending 行会永远挂着，待办角标清不掉。
            settleAudit(accepted = false)
            onDismiss()
        },
        trailingText = if (saving) "保存中…" else "保存",
        trailingEnabled = !saving && !voiceBusy && !nlParsing && parseInputMoney(amountText)?.let { it > 0 } == true,
        onTrailing = { if (!saving) saveTx() }
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .verticalScroll(scroll)
        ) {
            /* 金额 —— 表单唯一的主角，其余元素全部退到灰阶 */
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(22.dp))
                    .padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                IosSegmented(
                    options = listOf("支出", "收入", "转账"),
                    selectedIndex = when (type) {
                        "income" -> 1
                        "transfer" -> 2
                        else -> 0
                    },
                    modifier = Modifier.padding(bottom = 12.dp).width(300.dp)
                ) { idx -> switchType(listOf("expense", "income", "transfer")[idx]) }
                val currencyGray = MaterialTheme.colorScheme.onSurfaceVariant
                val currencyVisual = remember(currencyGray) {
                    androidx.compose.ui.text.input.VisualTransformation { text ->
                        if (text.text.isEmpty()) {
                            return@VisualTransformation androidx.compose.ui.text.input.TransformedText(
                                androidx.compose.ui.text.AnnotatedString(""),
                                androidx.compose.ui.text.input.OffsetMapping.Identity
                            )
                        }
                        androidx.compose.ui.text.input.TransformedText(
                            androidx.compose.ui.text.buildAnnotatedString {
                                withStyle(
                                    androidx.compose.ui.text.SpanStyle(
                                        color = currencyGray,
                                        fontSize = 28.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                ) { append("¥ ") }
                                append(text.text)
                            },
                            object : androidx.compose.ui.text.input.OffsetMapping {
                                override fun originalToTransformed(offset: Int) = offset + 2
                                override fun transformedToOriginal(offset: Int) =
                                    (offset - 2).coerceAtLeast(0)
                            }
                        )
                    }
                }
                Box(Modifier.fillMaxWidth().heightIn(min = 68.dp), contentAlignment = Alignment.Center) {
                    BasicTextField(
                        value = amountText,
                        onValueChange = { v ->
                            if (validAmountInput(v)) {
                                amountText = v
                                error = null
                            }
                        },
                        textStyle = TextStyle(
                            fontSize = when { amountText.length > 8 -> 24.sp; amountText.length > 5 -> 34.sp; else -> 46.sp },
                            lineHeight = 56.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next
                        ),
                        keyboardActions = KeyboardActions(onNext = { merchantFocus.requestFocus() }),
                        singleLine = true,
                        visualTransformation = currencyVisual,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 40.dp).focusRequester(amountFocus).bringIntoViewOnFocus(),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.Center) {
                                if (amountText.isEmpty()) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "¥", fontSize = 28.sp, fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            "0.00", fontSize = 52.sp, fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
                                        )
                                    }
                                }
                                inner()
                            }
                        }
                    )
                    if (amountText.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                amountText = ""
                                error = null
                                if (!quickEntry || type == "transfer") amountFocus.requestFocus()
                            },
                            modifier = Modifier.align(Alignment.CenterEnd)
                        ) {
                            Icon(Icons.Filled.Close, "清空金额", tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            // 校验错误紧贴金额区：原来渲染在「备注/智能记账/删除」之后的最底部，
            // 用户填完金额直接点保存，提示在可视区外 → 界面零变化，只会反复点
            error?.let {
                Text(
                    it, fontSize = 13.sp, color = Red,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                )
            }

            // v1.32 P2：预消费即时反馈。填金额时就告诉你"这笔记完还剩多少 / 会不会超支"，
            // 不等保存后才弹超支 Toast。只建议不代劳：不拦保存、不改金额，决定权仍在用户。
            if (type == "expense") {
                val hintYm = java.time.YearMonth.of(dateTime.year, dateTime.monthValue)
                // 编辑已有账单时，原金额已在"已花"里，先剔掉再算，否则会重复扣一次
                val baseline = remember(AppStore.version.value, editing?.id) {
                    store.txs.filter { it.id != editing?.id }
                }
                val currentMonth = hintYm == java.time.YearMonth.now()
                val snapshot = androidx.compose.runtime.key(hintYm, category) {
                    produceState<Pair<Double, Double>?>(initialValue = null) {
                        if (hintYm < java.time.YearMonth.now()) {
                            val cat = category
                            value = AppStore.budgets.amountAt(hintYm, "total", "") to
                                AppStore.budgets.amountAt(hintYm, "category", cat)
                        }
                    }.value
                }
                // v1.33：只在支出跑道分支查未同步笔数——收入/转账没有预算跑道，查了是白跑 IO。
                // produceState 跟随弹层组合生命周期，关闭即取消；查询失败按 0，不影响下面的预算计算。
                val unsynced by produceState(initialValue = 0) {
                    if (!Ledgers.offline) value = SyncManager.pendingDirty(ctx)
                }
                BudgetRunway(
                    monthLabel = if (currentMonth) "本月" else "${hintYm.monthValue}月",
                    totalBudget = if (currentMonth) AppStore.budgets.total() else snapshot?.first ?: 0.0,
                    totalSpent = com.shanji.app.data.BudgetCalc.spentTotal(baseline, hintYm),
                    catLabel = Categories.of(category).label,
                    catBudget = if (currentMonth) AppStore.budgets.ofCategory(category) else snapshot?.second ?: 0.0,
                    catSpent = com.shanji.app.data.BudgetCalc.spentOf(baseline, hintYm, category),
                    amount = parseInputMoney(amountText) ?: 0.0,
                    unsynced = unsynced
                )
            }

            /* 商户 / 事项 */
            if (type != "transfer") {
                IosGroup {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BasicTextField(
                            value = merchant,
                            onValueChange = { merchant = it.take(30) },
                            singleLine = true,
                            textStyle = TextStyle(
                                fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurface
                            ),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { keyboard?.hide() }),
                            modifier = Modifier.weight(1f).focusRequester(merchantFocus).bringIntoViewOnFocus(),
                            decorationBox = { inner ->
                                Box {
                                    if (merchant.isEmpty()) {
                                        Text(
                                            if (quickEntry) "商户选填，默认用${Categories.of(category).label}" else "商户 / 事项", fontSize = 17.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                        )
                                    }
                                    inner()
                                }
                            }
                        )
                    }
                }
            }

            if (quickEntry && type != "transfer" && !saving && !nlParsing && !voiceBusy) {
                val version = AppStore.version.value
                val ranked = androidx.compose.runtime.key(version, type, dateTime) {
                    produceState<List<FrequentItem>>(emptyList()) {
                        val history = store.txs.toList()
                        val direction = type
                        val at = dateTime
                        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                            FrequentItems.rank(history, direction, at)
                        }
                    }.value
                }
                val choices = remember(ranked, merchant, catTouched, category) {
                    FrequentItems.suggest(ranked, merchant, category.takeIf { catTouched })
                }
                if (choices.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("常用", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        choices.forEach { item ->
                            PillChip(item.name, selected = false) {
                                merchant = item.name
                                if (!catTouched) {
                                    category = item.category
                                    catConfirmed = true
                                }
                                focusManager.clearFocus()
                            }
                        }
                    }
                }
            }

            if (type == "expense" && editing == null) {
                val price = parseInputMoney(amountText) ?: 0.0
                val past = remember(AppStore.version.value, merchant, category, dateTime) {
                    if (merchant.isBlank()) null else com.shanji.app.data.previousPrice(store.txs, merchant, category,
                        dateTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
                }
                val pay = LocalPersonal.current?.book?.pay
                val labor = if (pay != null && price > 0) pay.duration(price) else null
                if (past != null || labor != null || source == "share") {
                    var examining by remember { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(listOfNotNull(past?.let { "上次实付 ¥" + fmtAmount(it) }, labor).joinToString("  ·  "),
                            Modifier.weight(1f), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (source == "share") TextButton({ examining = true }) { Text("买前分析") }
                    }
                    if (examining) ShoppingSheet(store.txs, { examining = false }, merchant, price)
                }
                if (category == "shopping" && merchant.trim().length >= 2) ShoppingReminder(store.txs, merchant, price)
            }
            if (meal != null) MealChoice(meal, mealChoice == null, editing != null) { mealChoice = it }

            /* 分类 */
            if (type != "transfer") {
                Spacer(Modifier.height(10.dp))
                IosCategoryGrid(
                    categories = Categories.forType(type),
                    selectedKey = category,
                    onSelect = { key ->
                        category = key; catTouched = true; catConfirmed = true
                        if (quickEntry) focusManager.clearFocus()
                    }
                )
            }

            Spacer(Modifier.height(10.dp))
            if (quickEntry && type != "transfer") {
                QuickPad(
                    enabled = !saving && !nlParsing && !voiceBusy,
                    canSave = (parseInputMoney(amountText) ?: 0.0) > 0,
                    onKey = { key ->
                        focusManager.clearFocus()
                        amountText = applyAmountKey(amountText, key)
                        error = null
                    },
                    onSave = { again -> saveTx(again) }
                )
                lastSaved?.let { entry ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(entry.label, modifier = Modifier.weight(1f), fontSize = 13.sp)
                        IosTextButton("撤销") {
                            lastSaved = null
                            replayUndo(ctx, store, entry)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            /* 日期与时间：内联滚轮，不再叠一层 sheet */
            IosGroup {
                IosRow(
                    title = "时间",
                    value = datetimeLabel(dateTime),
                    chevron = true,
                    onClick = { showTimePicker = !showTimePicker }
                )
                if (showTimePicker) {
                    IosDivider()
                    InlineDatePicker(dateTime = dateTime, onChange = { dateTime = it })
                }
            }

            /* 账户 */
            Spacer(Modifier.height(8.dp))
            IosGroup {
                if (type == "transfer") {
                    AccountRow("转出账户", accountList, accountId) { accountId = it }
                    IosDivider()
                    AccountRow("转入账户", accountList, toAccountId) { toAccountId = it }
                    IosDivider()
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "手续费", style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f)
                        )
                        Text("¥", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(4.dp))
                        BasicTextField(
                            value = feeText,
                            onValueChange = { v -> feeText = v.filter { it.isDigit() || it == '.' }.take(9) },
                            singleLine = true,
                            textStyle = TextStyle(
                                fontSize = 17.sp, textAlign = TextAlign.End,
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(onDone = { keyboard?.hide() }),
                            modifier = Modifier.width(90.dp).bringIntoViewOnFocus(),
                            decorationBox = { inner ->
                                Box {
                                    if (feeText.isEmpty()) {
                                        Text(
                                            "0.00", fontSize = 17.sp, textAlign = TextAlign.End,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    inner()
                                }
                            }
                        )
                    }
                } else {
                    AccountRow(if (type == "income") "入账账户" else "付款账户", accountList, accountId) {
                        accountId = it
                    }
                }
            }

            /* 备注 */
            IosSectionHeader("备注")
            IosGroup {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BasicTextField(
                        value = note,
                        onValueChange = { note = it.take(100) },
                        singleLine = true,
                        textStyle = TextStyle(
                            fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurface
                        ),
                        modifier = Modifier.weight(1f).bringIntoViewOnFocus(),
                        decorationBox = { inner ->
                            Box {
                                if (note.isEmpty()) {
                                    Text(
                                        "添加备注", fontSize = 17.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                    )
                                }
                                inner()
                            }
                        }
                    )
                }
            }

            /* 智能记账：一句话 → 回填字段（新增时才有意义） */
            if (editing == null) {
                IosSectionHeader(if (Ledgers.offline) "本机解析" else "智能记账")
                IosGroup {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        androidx.compose.material3.Icon(
                            androidx.compose.material.icons.Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        BasicTextField(
                            value = nlText,
                            onValueChange = { nlText = it.take(100); nlError = null },
                            singleLine = true,
                            enabled = !nlParsing && !voiceBusy,
                            textStyle = TextStyle(
                                fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurface
                            ),
                            modifier = Modifier.weight(1f).bringIntoViewOnFocus(),
                            decorationBox = { inner ->
                                Box {
                                    if (nlText.isEmpty()) {
                                        Text(
                                            if (Ledgers.offline) "一句话记账，如午餐 18 元" else "一句话记账", fontSize = 17.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                        )
                                    }
                                    inner()
                                }
                            }
                        )
                        if (nlParsing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else if (nlText.isNotBlank() && !voiceBusy) {
                            IconButton(onClick = { doParse(nlText) }) {
                                androidx.compose.material3.Icon(
                                    Icons.AutoMirrored.Filled.Send, "解析",
                                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        if (!Ledgers.offline) VoiceButton(
                            enabled = !nlParsing,
                            onBusy = { voiceBusy = it },
                            onError = { nlError = it },
                            onResult = { nlText = it; doParse(it) }
                        )
                    }
                }
                nlError?.let {
                    Text(
                        it, fontSize = 13.sp, color = Red,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                    )
                }
            }

            /* 编辑态：删除入口（iOS destructive row） */
            if (editing != null) {
                Spacer(Modifier.height(8.dp))
                IosGroup {
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable { confirmDelete = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "删除这笔账单", fontSize = 17.sp, color = Red
                        )
                    }
                }
            }

            /* 复制上一笔：次要动作放到底部，不抢金额的视觉权重 */
            if (editing == null) {
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp),
                    contentAlignment = Alignment.Center
                ) {
                    IosTextButton("复制上一笔", color = MaterialTheme.colorScheme.primary) { copyLastTx() }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }


    // 删除二次确认：误触「删除」不再直接抹掉账单
    if (confirmDelete && editing != null) {
        IosAlert(
            title = "删除这笔账单？",
            message = "${editing.merchant} ¥${fmtAmount(editing.amount)}",
            confirmText = "删除",
            destructive = true,
            onConfirm = {
                confirmDelete = false
                val target = editing
                store.remove(target.id)
                onDismiss()
                // A7：删除也能撤销——数据层一直是软删墓碑，restore 把 deleted 置回 0。
                // v1.21：同样落盘（kind = txDelete，payload 存被删的那笔），进程被杀后重进仍能撤销。
                val entry = UndoEntry(
                    kind = "txDelete",
                    label = "已删除「${target.merchant} ¥${fmtAmount(target.amount)}」",
                    payload = UndoStore.encodeTxs(listOf(target)),
                    at = System.currentTimeMillis(),
                    toolCallId = auditCallId // D2 收尾：撤销删除同样要回写 undone
                )
                UndoStore.put(ctx, entry)
                AppSnack.show(
                    ctx, entry.label, actionLabel = "撤销",
                    onAction = { replayUndo(ctx, store, entry) }
                )
            },
            onDismiss = { confirmDelete = false }
        )
    }
}

/**
 * v1.32 P2：预消费余额提示（纯展示，不参与校验）。
 *
 * 没有预算就不显示——不能凭空造一个"建议预算"来制造焦虑；
 * 有预算时按"剩余额度 - 本次金额"给即时反馈，超支用红色，但**绝不拦保存**。
 *
 * v1.33：unsynced > 0 表示本地还有未推送云端的账单，跑道只按本机账本算，
 * 因此在提示下方补一行「含 N 笔未同步账单，数字以本机为准」，让用户知道与云端可能不一致。
 */
@Composable
private fun BudgetRunway(
    monthLabel: String,
    totalBudget: Double,
    totalSpent: Double,
    catLabel: String,
    catBudget: Double,
    catSpent: Double,
    amount: Double,
    /** 本地 dirty=1 的账单笔数；默认 0 = 不显示提示（未登录/无未同步时都走这个默认） */
    unsynced: Int = 0
) {
    if (totalBudget <= 0 && catBudget <= 0) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp)) {
        if (totalBudget > 0) BudgetRunwayLine("${monthLabel}总预算", totalBudget - totalSpent, amount)
        if (catBudget > 0) BudgetRunwayLine("${catLabel}预算", catBudget - catSpent, amount)
        // 只加提示、不拦保存、不改金额：数字口径的知情权交给用户，决定权仍在他手里
        if (unsynced > 0) {
            Text(
                "含 $unsynced 笔未同步账单，数字以本机为准",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun BudgetRunwayLine(label: String, before: Double, amount: Double) {
    val after = before - amount
    val text = when {
        amount <= 0 && before < 0 -> "${label}已超支 ¥${fmtAmount(-before)}"
        amount <= 0 -> "${label}还剩 ¥${fmtAmount(before)}"
        after >= 0 -> "这笔记完，${label}还剩 ¥${fmtAmount(after)}"
        else -> "这笔记完，${label}将超支 ¥${fmtAmount(-after)}"
    }
    Text(
        text,
        fontSize = 12.sp,
        color = if (after < 0) Red else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** 仅个人版构建此控件。用户点语音时才检查权限，先说明服务及数据去向。 */
@Composable
private fun VoiceButton(
    enabled: Boolean,
    onBusy: (Boolean) -> Unit,
    onError: (String) -> Unit,
    onResult: (String) -> Unit
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var listening by remember { mutableStateOf(false) }
    var processing by remember { mutableStateOf(false) }
    var explain by remember { mutableStateOf(false) }
    val voice = remember(ctx) { VoiceInput(ctx) }
    voice.onStateChange = { listening = it; onBusy(it || processing) }
    voice.onProcessingChange = { processing = it; onBusy(it || listening) }
    voice.onFail = onError
    voice.onResult = onResult
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { voice.stop() }
    DisposableEffect(voice) { onDispose { voice.stop() } }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) voice.start() else onError("未开启麦克风，可继续打字记账")
    }
    IconButton(
        enabled = enabled && !processing,
        onClick = {
            when {
                listening -> voice.stop()
                !voice.available() -> onError("这台设备没有语音识别服务，可继续打字记账")
                androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED -> voice.start()
                else -> explain = true
            }
        }
    ) {
        androidx.compose.material3.Icon(
            if (listening) Icons.Filled.Mic else Icons.Filled.MicOff,
            contentDescription = if (processing) "识别中" else if (listening) "停止录音" else "语音记账",
            tint = if (listening) Red else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
    if (explain) IosAlert(
        title = "用麦克风记账？",
        message = "系统语音服务会听取你说的内容，可能联网识别。闪记会将识别文字和常用分类规则发往服务器，由 AI 填写账单。你也可以继续打字记账。",
        confirmText = "继续授权",
        dismissText = "暂不开启",
        onConfirm = {
            explain = false
            permission.launch(android.Manifest.permission.RECORD_AUDIO)
        },
        onDismiss = { explain = false }
    )
}

/**
 * 把 AI 解析出的 date/time 落到记账弹层的时间上（v1.21：AI 能识别时间）。
 *
 * 契约来自服务端 `ParseResult.date/time`，两个都是**空串表示"这句话没提"**，不是 null：
 * - 都为空格 → 返回 null，调用方必须保留用户当前选择（**绝不改成"现在"**，那会把账记到错日子）
 * - 只有 date → 用这个日期 + 沿用当前时分（用户没提几点，说明他不在意具体时刻）
 * - 只有 time → 表示"今天那个点"，日期取今天
 * - 都有 → 组合
 *
 * 服务端已经校验过一遍，这里再校验一次：客户端不能假设服务端永远是对的
 * （老版本服务端、中间代理改写、字段被截断都可能让脏值进来）。
 * date 非空但解析不出来或超出 [今天-2年, 明天] → 整条丢弃（连 time 一起丢），
 * 因为"日期是错的、时刻是对的"这种半对状态比全错更难让用户发现。
 */
internal fun resolveAiDateTime(date: String, time: String, current: LocalDateTime): LocalDateTime? {
    val d0 = date.trim()
    val t0 = time.trim()
    if (d0.isEmpty() && t0.isEmpty()) return null

    val today = LocalDate.now()
    val parsedDate: LocalDate?
    if (d0.isEmpty()) {
        parsedDate = null
    } else {
        parsedDate = runCatching { LocalDate.parse(d0) }.getOrNull()
            // 未来放宽到 1 个月（预交下月房租/年费是正常记账），与服务端 normalizeParseDate 一致
            ?.takeIf { !it.isBefore(today.minusDays(730)) && !it.isAfter(today.plusDays(31)) }
        if (parsedDate == null) return null   // 日期脏 → 整条丢弃，不做"半对"的落库
    }

    val parsedTime = Regex("^(\\d{1,2}):(\\d{2})$").find(t0)?.let { m ->
        val h = m.groupValues[1].toIntOrNull()
        val mi = m.groupValues[2].toIntOrNull()
        if (h != null && mi != null && h <= 23 && mi <= 59) h to mi else null
    }

    // 只给了日期且日期合法：沿用当前时分；只给了时刻：用今天
    val day = parsedDate ?: today
    val hour = parsedTime?.first ?: current.hour
    val minute = parsedTime?.second ?: current.minute
    return day.atTime(hour, minute)
}

/**
 * 撤销快照重放（v1.21 落盘撤销的唯一执行入口）。
 *
 * 幂等：先过 [UndoStore.markRestored]，同一条快照只放行一次——Snackbar 的撤销按钮可能被连点，
 * 进程恢复后同一份快照也可能被重放；撤销是"把数据改回去"，多放一次就是"改回去又改回来"，
 * 用户会看到账目莫名变化。markRestored 返回 false 时这里不写任何数据。
 *
 * payload 存的就是"要写回的那份数据"（见 RecordSheet 保存/删除处注释）：
 * txAdd → 删掉刚存的那笔；txEdit → 写回旧值；txDelete → restore 墓碑。
 * 从 payload 反解而不靠内存闭包捕获，是为了让快照自洽——启动时 peek 出来重放也能用。
 *
 * internal 而非 private：MainActivity 启动时 [UndoStore.peek] 出上一条快照后要重放，
 * 重放规则只该有一份，避免两处实现慢慢走偏。
 */
internal fun replayUndo(ctx: android.content.Context, store: TxStore, entry: UndoEntry) {
    if (!UndoStore.markRestored(ctx, entry)) return
    // v1.29：撤销 = 用户否掉了这次工具执行 → 审计行标 undone（可追溯要覆盖"翻案"这一步）
    if (entry.toolCallId.isNotBlank()) {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching {
                com.shanji.app.data.db.AppDatabase.getInstance(ctx)
                    .toolCallDao().decideByCallId(entry.toolCallId, "undone")
                com.shanji.app.data.TodoBadge.bump()
            }
        }
    }
    val target = UndoStore.decodeTxs(entry.payload).firstOrNull() ?: return
    when (entry.kind) {
        "txAdd" -> store.remove(target.id)
        "txEdit" -> store.update(target)
        "txDelete" -> store.restore(target.id)
    }
}

/** 时间行的展示文案：今天/昨天/前天 只显示相对日，其余显示月日 */
private fun datetimeLabel(dt: LocalDateTime): String {
    val today = LocalDate.now()
    val day = when (dt.toLocalDate()) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        today.minusDays(2) -> "前天"
        else -> "${dt.monthValue}月${dt.dayOfMonth}日"
    }
    return "%s %02d:%02d".format(day, dt.hour, dt.minute)
}

/**
 * 分类图标与明细页共用，选中时反转前景和底色。
 */
@Composable
private fun IosCategoryGrid(
    categories: List<com.shanji.app.data.Cat>,
    selectedKey: String,
    onSelect: (String) -> Unit
) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        categories.chunked(4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { cat ->
                    val selected = cat.key == selectedKey
                    val color = MaterialTheme.colorScheme.primary
                    Box(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (selected) color
                                else MaterialTheme.colorScheme.surface,
                                RoundedCornerShape(10.dp)
                            )
                            .then(
                                if (selected) Modifier.border(
                                    1.5.dp, color, RoundedCornerShape(10.dp)
                                ) else Modifier
                            )
                            .clickable(role = androidx.compose.ui.semantics.Role.RadioButton) {
                                onSelect(cat.key)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(transactionIcon(if (cat.key.startsWith("in_")) "income" else "expense", cat.key),
                                null, tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(cat.label, fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** 内联日期时间选择：快捷日期 + 双列滚轮，随手指实时生效（取消整页即可放弃） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InlineDatePicker(
    dateTime: LocalDateTime,
    onChange: (LocalDateTime) -> Unit
) {
    var showDatePicker by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    val quick = listOf("今天" to today, "昨天" to today.minusDays(1), "前天" to today.minusDays(2))
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            quick.forEach { (label, date) ->
                PillChip(label, dateTime.toLocalDate() == date) {
                    onChange(date.atTime(dateTime.hour, dateTime.minute))
                }
            }
            val otherSelected = quick.none { it.second == dateTime.toLocalDate() }
            PillChip(
                if (otherSelected) "${dateTime.monthValue}月${dateTime.dayOfMonth}日" else "其他日期",
                otherSelected
            ) { showDatePicker = true }
        }
        Spacer(Modifier.height(2.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IosWheel(
                values = (0..23).map { "%02d".format(it) },
                initialIndex = dateTime.hour,
                modifier = Modifier.weight(1f)
            ) { h -> onChange(dateTime.withHour(h)) }
            Text(
                ":", fontSize = 24.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
            IosWheel(
                values = (0..59).map { "%02d".format(it) },
                initialIndex = dateTime.minute,
                modifier = Modifier.weight(1f)
            ) { m -> onChange(dateTime.withMinute(m)) }
        }
        if (showDatePicker) {
            // iOS 年月日三列滚轮；只改「日期」，时分沿用当前 dateTime（与原来的更新方式一致）
            IosDatePickerOverlay(
                title = "选择日期",
                date = dateTime.toLocalDate(),
                onPick = { d -> onChange(d.atTime(dateTime.hour, dateTime.minute)) },
                onDismiss = { showDatePicker = false }
            )
        }
    }
}

/** 账户行：点开后在组内展开账户列表（不弹第二个 sheet） */
@Composable
private fun AccountRow(
    label: String,
    accounts: List<com.shanji.app.data.Account>,
    selectedId: String,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = accounts.firstOrNull { it.id == selectedId }
    IosRow(
        title = label,
        value = selected?.name ?: "",
        chevron = true,
        onClick = { expanded = !expanded }
    )
    if (expanded) {
        accounts.forEach { acc ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp)
                    .clickable {
                        onSelect(acc.id)
                        expanded = false
                    }
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    acc.name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (acc.id == selectedId) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.weight(1f))
                if (acc.id == selectedId) {
                    Text("✓", fontSize = 17.sp, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

private val amountPattern = Regex("[0-9]{0,10}([.][0-9]{0,2})?")
internal fun validAmountInput(value: String) = amountPattern.matches(value)

internal fun applyAmountKey(current: String, key: String): String {
    if (key == "delete") return current.dropLast(1)
    val next = when {
        key == "." && current.isEmpty() -> "0."
        current == "0" && key != "." -> key
        else -> current + key
    }
    return if (validAmountInput(next)) next else current
}

@Composable
private fun QuickPad(enabled: Boolean, canSave: Boolean, onKey: (String) -> Unit, onSave: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(3f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(listOf("1","2","3"), listOf("4","5","6"), listOf("7","8","9"), listOf(".","0","delete")).forEach { keys ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    keys.forEach { digit ->
                        Box(Modifier.weight(1f).height(49.dp).clip(RoundedCornerShape(12.dp))
                            .background(colors.surface)
                            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button) { onKey(digit) },
                            contentAlignment = Alignment.Center) {
                            if (digit == "delete") Icon(Icons.AutoMirrored.Outlined.Backspace, "退格", Modifier.size(21.dp))
                            else Text(digit, fontSize = 23.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(true, false).forEach { again ->
                val active = enabled && canSave
                Box(Modifier.fillMaxWidth().height(104.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (again) colors.surface else colors.primary)
                    .clickable(enabled = active, role = androidx.compose.ui.semantics.Role.Button) { onSave(again) },
                    contentAlignment = Alignment.Center) {
                    Text(if (again) "再记一笔" else "保存", fontWeight = FontWeight.SemiBold,
                        fontSize = if (again) 14.sp else 17.sp,
                        color = (if (again) colors.onSurface else colors.onPrimary).copy(alpha = if (active) 1f else 0.52f))
                }
            }
        }
    }
}
