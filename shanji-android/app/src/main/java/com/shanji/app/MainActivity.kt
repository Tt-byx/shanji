package com.shanji.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.shanji.app.data.PrivacyChoice
import com.shanji.app.ui.PrivacyWelcome
import com.shanji.app.ui.PrivacyCenter
import com.shanji.app.ui.nav.PrivacyRoute
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.shanji.app.data.AppStore
import com.shanji.app.data.SkillScheduler
import com.shanji.app.ui.AccountsScreen
import com.shanji.app.ui.AiMemoryScreen
import com.shanji.app.ui.ReconcileScreen
import com.shanji.app.ui.GoalScreen
import com.shanji.app.ui.McpScreen
import com.shanji.app.ui.SkillScreen
import com.shanji.app.ui.MonthlyReviewScreen
import com.shanji.app.ui.SandboxScreen
import com.shanji.app.ui.nav.MonthlyReviewRoute
import com.shanji.app.ui.nav.SandboxRoute
import com.shanji.app.ui.AppSnack
import com.shanji.app.ui.AiTxDraft
import com.shanji.app.ui.BulkClassifyScreen
import com.shanji.app.ui.CalendarScreen
import com.shanji.app.ui.CaptureSettingsScreen
import com.shanji.app.ui.ChatScreen
import com.shanji.app.ui.DuplicateScreen
import com.shanji.app.ui.HomeScreen
import com.shanji.app.ui.LoginScreen
import com.shanji.app.ui.ProfileScreen
import com.shanji.app.ui.RecordSheet
import com.shanji.app.ui.RecurringScreen
import com.shanji.app.ui.SearchScreen
import com.shanji.app.ui.StatsScreen
import com.shanji.app.ui.nav.AiMemoryRoute
import com.shanji.app.ui.nav.BulkClassifyRoute
import com.shanji.app.ui.nav.CalendarRoute
import com.shanji.app.ui.nav.CaptureSettingsRoute
import com.shanji.app.ui.nav.DuplicateRoute
import com.shanji.app.ui.nav.LoginRoute
import com.shanji.app.ui.nav.RecurringRoute
import com.shanji.app.ui.nav.ReconcileRoute
import com.shanji.app.ui.nav.GoalRoute
import com.shanji.app.ui.nav.McpRoute
import com.shanji.app.ui.nav.SkillRoute
import com.shanji.app.ui.nav.Route
import com.shanji.app.ui.nav.SearchRoute
import com.shanji.app.ui.nav.TabRoute
import com.shanji.app.ui.nav.navigateToTab
import com.shanji.app.ui.nav.tabRouteOrNull
import com.shanji.app.ui.theme.Primary
import com.shanji.app.ui.theme.Red
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import com.shanji.app.ui.theme.ShanJiTheme

/**
 * 通知深链请求：id 每次自增，即使目标页相同也能触发 Compose 侧跳转；convId 可指定会话。
 * capture：v1.40 自动记账识别到的付款（悬浮卡「记一笔」或兜底通知点进来），
 *          非空时直接弹记账表单并预填，不再走页面跳转。
 */
data class NavReq(
    val id: Int,
    val target: String,
    val convId: String? = null,
    val capture: com.shanji.app.capture.CaptureDraft? = null
)

class MainActivity : FragmentActivity() {

    private val navReq = androidx.compose.runtime.mutableStateOf(NavReq(0, "home"))

    private lateinit var gate: AppLockGate
    private var opened = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        gate = AppLockGate(this)
        val ready = mutableStateOf(PrivacyChoice.decided(this))
        afterUnlock()
        setContent {
            ShanJiTheme {
                gate.Content {
                    if (!ready.value) {
                        PrivacyWelcome { accepted ->
                            PrivacyChoice.choose(this, accepted)
                            openBook()
                            ready.value = true
                        }
                    } else {
                        val ledger = com.shanji.app.data.Ledgers
                        androidx.compose.runtime.key(ledger.generation.intValue, ledger.id(this)) {
                            var setup by remember { mutableStateOf(ledger.needsSetup(this)) }
                            if (setup) com.shanji.app.ui.BookWelcome {
                                ledger.complete(this)
                                setup = false
                            } else {
                                val state = com.shanji.app.ui.personalState()
                                androidx.compose.runtime.CompositionLocalProvider(com.shanji.app.ui.LocalPersonal provides state) {
                                    MainApp(navReq)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun afterUnlock() {
        gate.onUnlocked {
            if (PrivacyChoice.decided(this)) {
                if (!opened) openBook() else dispatch(intent)
            }
        }
    }

    private fun openBook() {
        opened = true
        AppStore.init(this)
        if (!com.shanji.app.data.Ledgers.offline) lifecycleScope.launch {
            runCatching { SkillScheduler.rescheduleAsync(this@MainActivity) }
                .onFailure { android.util.Log.w("SHANJI", "技能调度失败 ${it.javaClass.simpleName}") }
        }
        dispatch(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        afterUnlock()
    }

    private fun dispatch(intent: Intent?) {
        navReq.value = NavReq(
            navReq.value.id + 1, intent?.getStringExtra("nav") ?: "home",
            if (com.shanji.app.data.Ledgers.offline) null else intent?.getStringExtra("conversationId"),
            if (com.shanji.app.data.Ledgers.offline) null else com.shanji.app.capture.CaptureIntent.read(intent)
        )
    }
}

/**
 * 外部深链协议：通知/小组件的 `nav` extra 字符串 → 类型化路由（v1.21 第 5 条）。
 *
 * 为什么还要这层字符串映射：`nav` extra 是跨进程协议，服务端推送（ProactiveAi 发 "chat"/"stats"）、
 * 桌面小组件（发 "home"/"record"）、历史通知（"calendar"/"recurring"/"login"/"search"）都在用，
 * 改协议要同时发服务端 + 通知渠道，v1.21 明确不动外部协议——只在客户端把"字符串当页面名用"
 * 的脏活收进这一个函数，NavHost 内部则全是类型。
 * 认不出的值一律回首页，与 v1.20 里未知 screen 落进 `else ->` 分支的行为一致，不会白屏。
 */
private fun routeOfNavTarget(target: String): Route = when (target) {
    "stats" -> TabRoute.Stats
    "chat", "ai" -> if (com.shanji.app.data.Ledgers.offline) TabRoute.Home else TabRoute.Chat
    "account", "accounts" -> TabRoute.Accounts // v1.20 底栏 key 是 "account"
    "profile", "me" -> TabRoute.Profile
    "search" -> SearchRoute
    "capture" -> if (com.shanji.app.data.Ledgers.offline) TabRoute.Home else CaptureSettingsRoute // v1.40 自动记账（常驻通知点进来）
    "calendar" -> CalendarRoute
    "recurring" -> RecurringRoute
    "login" -> if (com.shanji.app.data.Ledgers.offline) TabRoute.Home else LoginRoute
    else -> TabRoute.Home // "home" 及未知值
}

/**
 * 子页面 → 它的父 Tab（深链直接落到子页面时用）。
 *
 * 为什么需要：深链是"从外面一步跳到子页面"，栈里只有 [Home, 子页面]，按返回会回到首屏；
 * 而统一语义要求"子页面 → 父页面"。先把父 Tab 压进栈，返回目标就和从界面里点进去完全一致。
 * 映射关系照抄 v1.20 `when(screen)` 里写死的返回目标：搜索回明细、日历回统计、
 * 周期账单与登录回我的。
 */
private fun parentTabOf(route: Route): TabRoute? = when (route) {
    SearchRoute -> TabRoute.Home
    CalendarRoute -> TabRoute.Stats
    RecurringRoute -> TabRoute.Profile
    LoginRoute -> TabRoute.Profile
    CaptureSettingsRoute -> TabRoute.Profile // v1.40 自动记账从「我的」进
    else -> null // Tab 根 / 预留页没有父页面
}

/** 底部 Tab：路由 + 文案 + 图标（v1.20 这里是 key 字符串，v1.21 换成类型化路由对象） */
private data class TabItem(val route: TabRoute, val label: String, val icon: ImageVector)


/**
 * iOS 悬浮标签栏（Liquid Glass 的静态近似）：
 * 白色半透明胶囊、细描边、柔和阴影；图标在上、11pt 单词标签在下。
 * 只做导航，不承载动作（tab-bars.md › Best practices）。
 */
@Composable
private fun IosTabBar(
    tabs: List<TabItem>,
    current: TabRoute?,
    todoCount: Int,
    onSelect: (TabItem) -> Unit
) {
    Box(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 22.dp)
            .padding(top = 4.dp, bottom = 8.dp)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(58.dp)
                .shadow(16.dp, RoundedCornerShape(29.dp), clip = false)
                .background(
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                    RoundedCornerShape(29.dp)
                )
                .border(
                    0.5.dp,
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                    RoundedCornerShape(29.dp)
                )
                .padding(horizontal = 4.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEach { tab ->
                val selected = tab.route == current
                val emphasis = androidx.compose.animation.core.animateFloatAsState(
                    if (selected) 1f else 0f, tween(180), label = "tab")
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            role = androidx.compose.ui.semantics.Role.Tab,
                            onClick = { onSelect(tab) }
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center
                ) {
                    // v1.36：todoCount 早就在签名里，但一直没画出来——现在只在 AI Tab 图标右上角画红点。
                    // 不画数字（底栏 23dp 图标放不下一位数以上），超过 8dp 会压到相邻 Tab。
                    Box(Modifier.size(23.dp).graphicsLayer {
                        scaleX = 1f + .1f * emphasis.value
                        scaleY = scaleX
                        translationY = -1.dp.toPx() * emphasis.value
                    }) {
                        Icon(
                            tab.icon,
                            contentDescription = tab.label,
                            tint = if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(23.dp)
                        )
                        if (tab.route == TabRoute.Chat && todoCount > 0) {
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 2.dp, y = (-2).dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(Red)
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        tab.label,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainApp(nav: State<NavReq>) {
    // NavHost 宿主：返回栈、Tab 的 saveState/restoreState、进程重建后的恢复全由它负责
    val navController = rememberNavController()
    // 自动同步 / 撤销恢复都要 Context（前者要登录态与网络，后者要读 SharedPreferences 快照）
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // C-1 队列续开用：ModalBottomSheet 的关闭动画需要一帧以上，同一帧里 false→true 会把弹层卡死
    val uiScope = rememberCoroutineScope()

    // ---- 全局弹层（RecordSheet）的驱动 state：v1.20 的机制原样保留 ----
    // 为什么不改成路由：弹层要能盖在任意页面（首页/搜索结果/AI 溯源/账户转账）上，
    // 而它的开关时机散布在各页面回调里；做成 destination 反而要处理"弹层出栈时宿主页是否还在"。
    var showRecord by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var recordType by remember { mutableStateOf("expense") }
    // 对话「记一笔」预填
    var chatPresetAmount by remember { mutableStateOf<Double?>(null) }
    // D2（v1.30）：这条预填对应的 tool_call id —— 保存/取消都要回写审计，
    // 否则 add_tx 的 pending 行永远消不掉，首页「待办 N」角标常亮。
    var chatPresetCallId by remember { mutableStateOf("") }
    var chatPresetMerchant by remember { mutableStateOf("") }
    var chatPresetCategory by remember { mutableStateOf("") }
    // 首页「记一笔」继承浏览月份的时间预填（当前月 = null → 用现在）
    var chatPresetDateTime by remember { mutableStateOf<java.time.LocalDateTime?>(null) }
    // C-1：AI 一次说「记两笔」时，弹层一次只能填一笔——其余排进队列，
    // 用户保存/关掉当前这笔后自动弹下一笔。原来只执行第一笔，第二笔被静默丢弃。
    var chatPresetQueue by remember { mutableStateOf<List<AiTxDraft>>(emptyList()) }
    // v1.40 自动记账：这次的预填来自支付识别（不是 AI 对话）。
    // 只用来改两件事：prefill 的 source 记 capture；不要把 capture 的预填算成 AI 建议（留痕会撒谎）。
    var capturePreset by remember { mutableStateOf(false) }

    // 首页浏览月份（H6）：仍然挂在 NavHost 外层（MainApp 作用域）。
    // NavHost 的 saveState 确实能把 Home 目的地内部的 rememberSaveable 存回去，但这个值在 v1.20
    // 起就是"上提到 MainApp"的：AI 记账（onAddTx）与小组件「记一笔」都要读它决定预填哪个月，
    // 挂在外层才能让任意目的地读到同一份；rememberSaveable 另外保证进程被回收重建后月份不跳回本月
    // （跳回本月会让用户以为历史账丢了）。
    var viewYm by rememberSaveable { mutableStateOf(java.time.YearMonth.now()) }
    // v1.29 技能运行：技能页选中提示词型技能时，把提示词递进 AI 页自动发出
    var chatAutoPrompt by remember { mutableStateOf<String?>(null) }
    // v1.31 #9：AI 页当前会话 id——待确认预算/订阅按会话隔离，避免 A 会话的待办在 B 会话弹
    var chatConvId by remember { mutableStateOf<String?>(null) }
    // v1.36 技能运行记录：技能页 / 定时通知指定要打开的会话（一次性消费）
    var chatOpenConvId by remember { mutableStateOf<String?>(null) }
    var chatOpenConvTitle by remember { mutableStateOf("技能") }

    // Snackbar 宿主在岗标记：RecordSheet 保存后靠它决定走 Snackbar 还是降级 Toast（v1.20 原样）
    DisposableEffect(Unit) {
        AppSnack.setAttached(true)
        onDispose { AppSnack.setAttached(false) }
    }

    // ---- v1.21：启动自动同步（A17）+ 落盘撤销恢复 ----
    // 自动同步：已登录且距上次 >5 分钟才真正打网络，静默失败（手动「立即同步」按钮仍在「我的」页）
    LaunchedEffect(Unit) {
        if (!com.shanji.app.data.Ledgers.offline) com.shanji.app.data.SyncManager.autoSync(ctx, "launch")
    }
    // v1.41：自动记账不需要常驻服务了（系统绑定的通知监听 + 系统横幅通知），
    // 这里不再拉起任何后台进程，App 打开时也只做一次渠道准备。
    LaunchedEffect(Unit) {
        if (!com.shanji.app.data.Ledgers.offline && com.shanji.app.capture.CapturePrefs.enabled(ctx)) {
            com.shanji.app.capture.CaptureNotifier.ensureChannel(ctx)
        }
    }
    // 撤销恢复：v1.20 的撤销快照只在内存里，弹层一关/进程一杀就没了。
    // v1.21 起写入 UndoStore（5 分钟窗口），重进 App 时如果还有未过期的可撤销操作就再给一次机会。
    LaunchedEffect(Unit) {
        val entry = com.shanji.app.data.UndoStore.peek(ctx) ?: return@LaunchedEffect
        AppSnack.show(ctx, entry.label, actionLabel = "撤销") {
            com.shanji.app.ui.replayUndo(ctx, AppStore.store, entry)
        }
    }

    // ---- 通知/小组件深链：NavReq 一变就跳 ----
    // handledNavId 用 rememberSaveable 记住"处理到哪个 id"：Activity 重建（旋转）时 onCreate 会
    // 重新发一遍 id 相同的 NavReq，不记的话重建会重复压栈、小组件「记一笔」还会凭空再弹一次弹层。
    var showMenu by rememberSaveable { mutableStateOf(false) }
    if (showMenu) com.shanji.app.ui.TodaySheet(AppStore.store.txs, { showMenu = false })
    var handledNavId by rememberSaveable { mutableStateOf(-1) }
    LaunchedEffect(nav.value) {
        if (nav.value.id == handledNavId) return@LaunchedEffect
        handledNavId = nav.value.id
        val target = nav.value.target
        if (target == "meal") {
            showMenu = true
            return@LaunchedEffect
        }
        // v1.40 自动记账：识别到的付款优先于页面跳转——一次性消费掉，直接弹预填表单
        val cap = nav.value.capture
        if (cap != null) {
            chatPresetAmount = cap.amount
            chatPresetMerchant = cap.merchant
            chatPresetCategory = ""
            // 用识别时刻而不是"现在"：跨零点付款时记到正确的那一天
            chatPresetDateTime = java.time.LocalDateTime.ofInstant(
                java.time.Instant.ofEpochMilli(cap.timeMs),
                java.time.ZoneId.systemDefault()
            )
            chatPresetCallId = ""
            capturePreset = true
            editingId = null
            recordType = cap.type
            showRecord = true
            return@LaunchedEffect
        }
        if (target == "record") {
            // 桌面小组件金额区/今日支出的「记一笔」：协议里没有对应页面，按小组件注释的约定
            // 直接把记账弹层弹出来（v1.20 的 MainActivity 其实没接这条，点组件金额是没反应的）
            chatPresetAmount = null
        chatPresetCallId = ""
            chatPresetMerchant = ""
            chatPresetCategory = ""
            chatPresetDateTime = null // 小组件记账按「现在」，不继承浏览月份
            capturePreset = false
            editingId = null
            recordType = "expense"
            showRecord = true
            return@LaunchedEffect
        }
        val route = routeOfNavTarget(target)
        if (route is TabRoute) {
            // Tab 根：走底栏同一套切换逻辑（popUpTo + saveState），不会把上一个 Tab 的状态弄丢
            // v1.36：点技能通知 → AI 页并直接打开这条技能的固定会话
            if (route == TabRoute.Chat && nav.value.convId != null) {
                chatOpenConvId = nav.value.convId
                chatOpenConvTitle = "技能"
            }
            navController.navigateToTab(route)
        } else {
            parentTabOf(route)?.let { navController.navigateToTab(it) }
            // launchSingleTop：同一条通知重复点击、或 Activity 重建后深链再跑一遍时，不压出重复页
            navController.navigate(route) { launchSingleTop = true }
        }
    }

    val tabs = listOfNotNull(
        TabItem(TabRoute.Home, "明细", Icons.Outlined.Home),
        TabItem(TabRoute.Stats, "统计", Icons.Outlined.InsertChartOutlined),
        if (com.shanji.app.data.Ledgers.offline) null else TabItem(TabRoute.Chat, "AI", Icons.Outlined.AutoAwesome),
        TabItem(TabRoute.Accounts, "账户", Icons.Outlined.AccountBalanceWallet),
        TabItem(TabRoute.Profile, "我的", Icons.Outlined.Person)
    )

    // 当前目的地：底栏选中态 + 返回键语义都看它
    val backEntry by navController.currentBackStackEntryAsState()
    val currentDest = backEntry?.destination
    val currentTabRoot = currentDest.tabRouteOrNull()

    // v1.22：Agent 待办角标——有 pending 时底栏 AI 上打红点；目的地一变就重算
    // （从 AI 记忆页处理完回来，红点会立刻消失）
    var todoCount by remember { mutableStateOf(0) }
    // v1.31 #10：事件驱动刷新。原来只在切目的地时重算，用户在弹层里确认/取消后角标不动；
    // 现在任何审计决定写入都会 bump TodoBadge.revision，这里立刻重算。
    val todoRevision = com.shanji.app.data.TodoBadge.revision.value
    LaunchedEffect(currentDest, todoRevision) {
        if (com.shanji.app.data.Ledgers.offline) return@LaunchedEffect
        todoCount = withContext(Dispatchers.IO) {
            runCatching {
                com.shanji.app.data.db.AppDatabase.getInstance(ctx).toolCallDao().recentPending(99).size
            }.getOrDefault(0)
        }
    }

    // ---- 返回栈语义统一（调研文档 5.3 第 2 条）----
    // 统一成三条：
    // ① 子页面 → 父页面：交给 NavHost 自带的返回栈（NavigateUp 就是 popBackStack，父页面天然正确，
    //    以后新增子页面不用再动返回逻辑）；
    // ② Tab 根页（统计/账户/AI/我的）→ 回 Home Tab：就是下面这个 BackHandler；
    // ③ Home 根页 → 交系统退出 App：不注册任何回调，NavController 的返回回调在栈底自动禁用，
    //    按键落到系统 finish。
    //
    // 为什么必须统一：v1.20 只有一个手写映射表的 BackHandler，enabled 里硬编码 5 个 key
    // （search/calendar/recurring/login/chat），只有这几个页面按返回有反应；统计/账户/我的
    // 明明也是"首页级"的 Tab 根，却被漏在外面 → 按返回直接退出 App。同一个底栏里行为不一致，
    // 用户点错 Tab 再按返回，应用就没了。
    //
    // 注册顺序说明：OnBackPressedDispatcher 是"后注册者优先"的栈，NavHost 的返回回调在它内部
    // 组合时注册（在本函数之后），所以栈深 >1 时实际由 NavHost 出栈——这是**故意的**：
    // 那条路径支持 Android 15+ 的预测性返回手势动画，让 Tab 根→Home 也有手势预览。
    // 本回调只在"停在非 Home 的 Tab 根且栈深恰好为 1"时接管（正常导航下不会出现，
    // 是防止以后改导航结构时又退回"按返回直接退出"的兜底）。两种情况的结果都是回 Home。
    // 已知取舍：主路径（NavHost 出栈）不写 saveState，被弹掉的 Tab 状态不保留；只有点底栏
    // 切 Tab 才 saveState。用动画手感换这点状态，v1.21 接受，记在汇报里。
    BackHandler(enabled = currentTabRoot != null && currentTabRoot != TabRoute.Home) {
        // 用 navigateToTab 而不是 popBackStack：与点底栏回首页走同一条 popUpTo + saveState 路径，
        // 各 Tab 的状态与栈行为才完全一致。
        navController.navigateToTab(TabRoute.Home)
    }

    // Android 15+ 强制 edge-to-edge 后 adjustResize 失效：键盘弹出时窗口不缩，
    // 只有 WindowInsets.ime 变化。此时若底部导航栏和 contentWindowInsets 的底部
    // 空间还留着，会在输入框和键盘之间顶出一大段空隙（真机掉帧外的另一真机问题）。
    // 处理：键盘弹出 → 收起底部导航栏、清掉内容区底部预留，让子页面的 imePadding 精确贴键盘。
    //
    // 注意这里必须读 isImeVisible 这个布尔值，不能读 WindowInsets.ime.getBottom(density) 的像素高度：
    // 键盘动画期间像素值每帧都在变，会让整个 Scaffold/NavHost 每帧重组一次——实测就是键盘
    // 弹出/收起时「一帧一帧」的卡顿来源。布尔值只在「可见 → 不可见」翻转时变化一次。
    val imeVisible = WindowInsets.isImeVisible

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        // 全局反馈（记账成功 · 撤销）挂在宿主上：弹层关闭后仍可见
        // 明细页把撤销提示放在列表与操作栏之间，避免遮住记账按钮。
        snackbarHost = { if (currentTabRoot != TabRoute.Home) SnackbarHost(AppSnack.host) },
        bottomBar = {
            // 键盘开合时不要「啪」地抽掉/塞回底栏：高度用 180ms 展开收起，
            // 内容区的 innerPadding 跟着平滑变化，避免底栏出现瞬间把内容顶一下。
            AnimatedVisibility(
                visible = !imeVisible,
                enter = expandVertically(expandFrom = Alignment.Bottom) + fadeIn(tween(180)),
                exit = shrinkVertically(shrinkTowards = Alignment.Bottom) + fadeOut(tween(180))
            ) {
                IosTabBar(
                    tabs = tabs,
                    current = currentTabRoot,
                    todoCount = todoCount,
                    onSelect = { tab -> navController.navigateToTab(tab.route) }
                )
            }
        },
        // 键盘弹出时只清底部（顶栏状态栏 inset 保留）
        contentWindowInsets = if (imeVisible) {
            WindowInsets(0.dp, WindowInsets.statusBars.asPaddingValues().calculateTopPadding(), 0.dp, 0.dp)
        } else {
            ScaffoldDefaults.contentWindowInsets
        }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = TabRoute.Home,
                modifier = Modifier.fillMaxSize(),
                // NavHost 默认转场是 700ms 的淡入淡出（DefaultNavTransitions）：底栏切换是
                // 高频操作，0.7s 的过渡会让"点一下要等一下"，比 v1.20 的瞬切明显更重。
                // 这里统一压到 220ms：既保留页面切换的连续性，也不拖慢 Tab 之间来回点。
                // 只传 4 个参数（不碰 predictivePop*），保证 2.8.x 全线的签名都吃得住。
                enterTransition = {
                    fadeIn(tween(175)) + androidx.compose.animation.slideInVertically(tween(210)) { it / 55 }
                },
                exitTransition = { fadeOut(tween(115)) },
                popEnterTransition = { fadeIn(tween(165)) },
                popExitTransition = { fadeOut(tween(125)) + androidx.compose.animation.slideOutVertically(tween(155)) { it / 58 } }
            ) {
                // ---------------- 5 个 Tab 根 ----------------
                // 每个 Tab 一个独立 destination：切走时 NavHost 用 saveState 把目的地状态存进
                // SaveableStateHolder，切回来 restoreState 取回（滚动位置等 rememberSaveable 的值能保住；
                // 各页面内部用 remember 的普通状态仍会重置，见 v1.21 汇报里的待改进清单）。
                composable<TabRoute.Home> {
                    HomeScreen(
                        viewYm = viewYm,
                        onViewYmChange = { viewYm = it },
                        onEdit = { id -> editingId = id; showRecord = true },
                        onSearch = { navController.navigate(SearchRoute) },
                        onAdd = { ym, kind ->
                            // 记一笔继承当前浏览月份：浏览历史月时新账单落到该月（P0-1.4）
                            val now = java.time.LocalDateTime.now()
                            chatPresetDateTime = if (ym == java.time.YearMonth.now()) null
                            else ym.atDay(kotlin.math.min(now.dayOfMonth, ym.lengthOfMonth()))
                                .atTime(now.toLocalTime())
                            editingId = null; recordType = kind; showRecord = true
                        },
                        // v1.21：疑似重复账单（本地规则先算，进页面可再让 AI 复核）
                        onDuplicates = { navController.navigate(DuplicateRoute) },
                        // v1.21：批量归类建议（长按进多选后可直达）
                        onBulkClassify = { navController.navigate(BulkClassifyRoute) }
                    )
                }
                composable<TabRoute.Stats> {
                    StatsScreen(
                        onCalendar = { navController.navigate(CalendarRoute) },
                        onReview = { navController.navigate(MonthlyReviewRoute) },
                        // v1.37 沙盘（统计 → 沙盘）
                        onSandbox = { navController.navigate(SandboxRoute) }
                    )
                }
                if (!com.shanji.app.data.Ledgers.offline) composable<TabRoute.Chat> {
                    ChatScreen(
                        viewYm = viewYm,
                        // v1.22：Agent 待办入口（有待办时页头显示「待办 N」）
                        todoCount = todoCount,
                        onOpenTodo = { navController.navigate(AiMemoryRoute) },
                        onConversationChanged = { chatConvId = it },
                        onAddTx = { drafts ->
                            // 对话里说「记一笔」→ 打开记账弹层逐笔确认；
                            // C-1：多笔时第一笔先进弹层，其余排队（见 chatPresetQueue）
                            val first = drafts.firstOrNull()
                            if (first != null) {
                                chatPresetAmount = first.amount
                                chatPresetCallId = first.callId
                                chatPresetMerchant = first.merchant
                                chatPresetCategory = first.category
                                chatPresetDateTime = null // AI 记账按「现在」，不继承浏览月份
                                chatPresetQueue = drafts.drop(1)
                                editingId = null
                                recordType = first.type
                                showRecord = true
                                // v1.20 这里额外做过 screen = "home"（记完回首屏看明细），
                                // 换成导航后同一件事走底栏同一套切 Tab 逻辑
                                navController.navigateToTab(TabRoute.Home)
                            }
                        },
                        // 溯源明细点一笔 → 直接进编辑弹层
                        onEditTx = { id -> editingId = id; showRecord = true },
                        // v1.29：技能页递进来的提示词，AI 页就绪后自动发送
                        autoPrompt = chatAutoPrompt,
                        onAutoPromptConsumed = { chatAutoPrompt = null },
                        // v1.36：技能页 / 通知指定的固定会话
                        initialConvId = chatOpenConvId,
                        initialConvTitle = chatOpenConvTitle,
                        onInitialConvConsumed = { chatOpenConvId = null }
                    )
                }
                composable<TabRoute.Accounts> {
                    AccountsScreen(
                        onTransfer = {
                            editingId = null; recordType = "transfer"; showRecord = true
                        },
                        // v1.26 账务底座：账户对账
                        onReconcile = { navController.navigate(ReconcileRoute) }
                    )
                }
                composable<TabRoute.Profile> {
                    ProfileScreen(
                        onPrivacy = { navController.navigate(PrivacyRoute) },
                        onRecurring = { navController.navigate(RecurringRoute) },
                        onLogin = { navController.navigate(LoginRoute) },
                        // v1.22 T-3：我的 → AI 助手 →「我教过它什么」
                        onAiMemory = { navController.navigate(AiMemoryRoute) },
                        // v1.26 目标实体
                        onGoals = { navController.navigate(GoalRoute) },
                        // v1.27 MCP 接入
                        onMcp = { navController.navigate(McpRoute) },
                        // v1.29 Agent 技能
                        onSkills = { navController.navigate(SkillRoute) },
                        // v1.40 自动记账
                        onCapture = { navController.navigate(CaptureSettingsRoute) }
                    )
                }

                // ---------------- 子页面 ----------------
                // 统一"压栈"语义：页面里的 onBack 一律 popBackStack，父页面由栈保证，
                // 不再像 v1.20 那样在每个回调里写死父页面字符串（写错就回错页）。
                composable<PrivacyRoute> {
                    PrivacyCenter(onBack = { navController.popBackStack() })
                }
                composable<SearchRoute> {
                    SearchScreen(
                        onBack = { navController.popBackStack() },
                        // 搜索结果可点：直接进编辑弹层（P0-1.3）
                        onEdit = { id -> editingId = id; showRecord = true }
                    )
                }
                composable<CalendarRoute> {
                    CalendarScreen(onBack = { navController.popBackStack() })
                }
                composable<RecurringRoute> {
                    RecurringScreen(onBack = { navController.popBackStack() })
                }
                if (!com.shanji.app.data.Ledgers.offline) composable<LoginRoute> {
                    LoginScreen(
                        onBack = { navController.popBackStack() },
                        // 登录成功回「我的」= 栈里下面那个父页面，popBackStack 就是统一语义
                        onLoggedIn = { navController.popBackStack() }
                    )
                }
                // v1.22 T-3：AI 记忆管理页（子页面，返回回「我的」）
                if (!com.shanji.app.data.Ledgers.offline) composable<AiMemoryRoute> {
                    AiMemoryScreen(onBack = { navController.popBackStack() })
                }
                // v1.26 账务底座：账户对账页（子页面，返回回「账户」）
                composable<ReconcileRoute> {
                    ReconcileScreen(onBack = { navController.popBackStack() })
                }
                // v1.26 目标实体（子页面，返回回「我的」）
                composable<GoalRoute> {
                    GoalScreen(onBack = { navController.popBackStack() })
                }
                // v1.27 MCP 接入（子页面，返回回「我的」）
                if (!com.shanji.app.data.Ledgers.offline) composable<McpRoute> {
                    McpScreen(onBack = { navController.popBackStack() })
                }
                // v1.40 自动记账（子页面，返回回「我的」）
                if (!com.shanji.app.data.Ledgers.offline) composable<CaptureSettingsRoute> {
                    CaptureSettingsScreen(onBack = { navController.popBackStack() })
                }
                // v1.29 Agent 技能（子页面，返回回「我的」）
                if (!com.shanji.app.data.Ledgers.offline) composable<SkillRoute> {
                    SkillScreen(
                        onBack = { navController.popBackStack() },
                        // 页面型技能：直接跳专用页（一次点击，不走 AI，零等待）
                        onRunPage = { route ->
                            when (route) {
                                "monthly_review" -> navController.navigate(MonthlyReviewRoute)
                                "recurring" -> navController.navigate(RecurringRoute)
                                "reconcile" -> navController.navigate(ReconcileRoute)
                            }
                        },
                        // 提示词型技能：切到 AI 页，直接进入这条技能的固定会话并自动发出
                        onRunAgent = { id, name, prompt ->
                            chatAutoPrompt = prompt
                            chatOpenConvId = com.shanji.app.data.SkillRunner.convIdFor(id)
                            chatOpenConvTitle = "技能｜$name"
                            navController.navigateToTab(TabRoute.Chat)
                        },
                        // 详情页「运行记录」：打开同一条技能的固定会话
                        onOpenSkillChat = { id, name ->
                            chatOpenConvId = com.shanji.app.data.SkillRunner.convIdFor(id)
                            chatOpenConvTitle = "技能｜$name"
                            navController.navigateToTab(TabRoute.Chat)
                        }
                    )
                }
                // v1.26 月度复盘（子页面，返回回「统计」）
                composable<MonthlyReviewRoute> {
                    MonthlyReviewScreen(onBack = { navController.popBackStack() })
                }

                // v1.37 AI 财务沙盘（子页面，返回回「统计」）
                // 「让 AI 解读」把已算好的推演结果递进 AI 页自动发送：
                // 数字由 L1 引擎给定，提示词要求模型只解释不重算（方案 §2.2）。
                composable<SandboxRoute> {
                    SandboxScreen(
                        onBack = { navController.popBackStack() },
                        onAskAi = { prompt ->
                            chatAutoPrompt = prompt
                            navController.navigateToTab(TabRoute.Chat)
                        }
                    )
                }

                // ---------------- v1.21 新功能页 ----------------
                composable<DuplicateRoute> {
                    DuplicateScreen(
                        onBack = { navController.popBackStack() },
                        onEdit = { id -> editingId = id; showRecord = true }
                    )
                }
                composable<BulkClassifyRoute> {
                    BulkClassifyScreen(
                        onBack = { navController.popBackStack() },
                        // 应用完回上一页；提示条与撤销由页面自己发（宿主在 MainApp Scaffold 上，弹层关闭后仍可见）
                        onApplied = { navController.popBackStack() }
                    )
                }
            }
        }
    }

    if (showRecord) {
        RecordSheet(
            editing = editingId?.let { id -> AppStore.store.txs.firstOrNull { it.id == id } },
            initialType = recordType,
            auditCallId = chatPresetCallId,
            presetAmount = chatPresetAmount,
            presetMerchant = chatPresetMerchant,
            presetCategory = chatPresetCategory,
            presetDateTime = chatPresetDateTime,
            // v1.40：自动记账的预填要留痕成 capture，不能落成 manual（手工记账）或 chat（AI 对话）
            source = if (capturePreset) "capture" else "manual",
            // B-3：对话里 AI 预填的账单，留痕来源记为 chat（而不是 parse）
            aiSource = if (chatPresetAmount != null && !capturePreset) "chat" else null,
            // v1.27.3：对话卡片的类型也是 AI 判的 —— 传下去才能统计方向准确率
            aiSuggestedType = if (chatPresetAmount != null && !capturePreset) recordType else null,
            onDismiss = {
                showRecord = false; editingId = null; recordType = "expense"
                chatPresetAmount = null; chatPresetMerchant = ""; chatPresetCategory = ""
                chatPresetDateTime = null
                capturePreset = false
                // v1.31 N3：消费即复位。原来只有小组件入口清空，AI 预填的 callId 会一直留着，
                // 用户关掉弹层后随便记一笔，就把那条从没确认过的 AI 审计标成 accepted（审计撒谎）。
                chatPresetCallId = ""
                // C-1：还有排队的 AI 账单就接着弹下一笔。
                // 必须等当前弹层的关闭动画走完（≈300ms）再置 true——同一帧先 false 再 true，
                // ModalBottomSheet 会停在"要关又被要求开"的中间态，实测直接把主线程卡住。
                val next = chatPresetQueue.firstOrNull()
                if (next != null) {
                    chatPresetQueue = chatPresetQueue.drop(1)
                    uiScope.launch {
                        delay(400)
                        chatPresetAmount = next.amount
                        chatPresetCallId = next.callId
                        chatPresetMerchant = next.merchant
                        chatPresetCategory = next.category
                        chatPresetDateTime = null
                        recordType = next.type
                        editingId = null
                        showRecord = true
                    }
                }
            }
        )
    }

    // v1.30 D5：AI 要改预算时的确认弹层。
    // 放在 MainActivity 顶层而不是 ChatScreen：ChatScreen 尾部那片组合实测不渲染，弹层永远看不见。
    // v1.31 #9：按当前会话取待确认项（落盘恢复的也在），找不到会话时退回显示全部
    val pendingBudget = com.shanji.app.data.PendingConfirm.nextBudget(chatConvId)
    pendingBudget?.let { b ->
        val budgetIndex = com.shanji.app.data.PendingConfirm.budgets.indexOfFirst { it == b }
        com.shanji.app.ui.common.IosAlert(
            title = "要改预算吗？",
            message = com.shanji.app.data.BudgetApply.label(b.scope, b.catKey) +
                " → ¥" + com.shanji.app.data.fmtAmount(b.amount),
            confirmText = "改预算",
            onConfirm = {
                if (budgetIndex >= 0) com.shanji.app.data.PendingConfirm.dropBudgetAt(budgetIndex)
                val r = com.shanji.app.data.BudgetApply.set(b.scope, b.catKey, b.amount)
                com.shanji.app.data.PendingConfirm.settle(b.callId, "accepted")
                AppSnack.show(ctx, r.first.removeSuffix("（月度循环）"), "撤销") {
                    r.second?.invoke()
                    com.shanji.app.data.PendingConfirm.settle(b.callId, "undone")
                }
            },
            onDismiss = {
                com.shanji.app.data.PendingConfirm.settle(b.callId, "rejected")
                if (budgetIndex >= 0) com.shanji.app.data.PendingConfirm.dropBudgetAt(budgetIndex)
            }
        )
    }

}

// （v1.21：原先的 UnderConstruction 占位页已随 R2-A/R2-B 上线移除，
//  重复检测与批量归类现在都是真实页面。）
