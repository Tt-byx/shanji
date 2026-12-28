package com.shanji.app.ui.nav

import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import kotlinx.serialization.Serializable

/*
 * 类型化路由（v1.21）。
 *
 * 为什么把字符串路由整批换掉：v1.20 的导航是 MainActivity 里一个 `var screen: String` +
 * `when(screen)`，四类结构问题都长在这上面：
 * ① 页面身份是裸字符串，拼错能编译通过、静默落到 `else ->` 首页，编译器帮不上忙；
 * ② 返回栈是一张手写 `when(screen)` 映射表（只有 5 个 key），漏一个页面就变成"按返回直接退出"；
 * ③ 跨 Tab 状态靠 `when` 分支是否被移出组合碰运气，`viewYm` 这种值只能靠上提到 MainApp 救；
 * ④ 页面参数只能塞进 Activity 级的全局 state。
 * navigation-compose 2.8 起类型化路由是稳定 API：目的地由类型承载、返回栈交给 NavController、
 * Tab 状态交给 saveState/restoreState，上面 4 条各自有了正式的归属。
 *
 * 注意：路由对象只描述"去哪"，不承载页面参数——现有的记账弹层是 MainApp 里的本地 state
 * 驱动的**全局弹层**（RecordSheet 挂在 NavHost 外层），v1.21 明确不为导航改这套机制，
 * 因为弹层要能盖在任意页面上，做成路由反而要处理"弹层页被压栈/出栈"的时序问题。
 * 将来真需要页间传参时，按这里加 data class 即可，例如：
 * `@Serializable data class EditTxRoute(val txId: String)`，
 * 在 NavHost 里用 `composable<EditTxRoute> { val r = it.toRoute<EditTxRoute>() }` 取参数，
 * 不要退回到全局可变的 page-state。
 */

/**
 * 所有路由的公共父类型。
 *
 * 本身不加 @Serializable：它只用来给「深链映射」「子页面父 Tab」这类通用函数收窄参数类型，
 * 导航时永远传具体路由对象（具体类各自 @Serializable），所以不需要为它生成多态序列化器，
 * 少一层 sealed 多态注册，R8 下也少一个变量。
 */
sealed interface Route

/**
 * 5 个底部 Tab 根。
 *
 * 做成 sealed interface 而不是 5 个互不相干的 object：底栏的选中态判断要问"当前目的地是不是某个
 * Tab 根"，`navigateToTab()` 也只应该接受 Tab 根（子页面不许被当成 Tab 切），
 * 有一个公共父类型才能把这两件事写成类型约束，而不是靠命名约定。
 */
@Serializable
sealed interface TabRoute : Route {
    @Serializable data object Home : TabRoute
    @Serializable data object Stats : TabRoute
    @Serializable data object Chat : TabRoute
    @Serializable data object Accounts : TabRoute
    @Serializable data object Profile : TabRoute
}

/**
 * 子页面：一律压栈，返回 = 出栈回父页面（父页面不写死在这里，由返回栈本身保证）。
 * 这与 v1.20 的 `when(screen)` 手写映射表等价，但新增子页面时不用再改返回逻辑。
 */
@Serializable data object SearchRoute : Route
@Serializable data object CalendarRoute : Route
@Serializable data object RecurringRoute : Route
@Serializable data object PrivacyRoute : Route
@Serializable data object LoginRoute : Route

// 重复账单检测页（v1.21 上线）：NavHost 里已接真实 DuplicateScreen，返回 = popBackStack。
@Serializable data object DuplicateRoute : Route

// 批量归类建议页（v1.21 上线）：同上，NavHost 指向 BulkClassifyScreen。
@Serializable data object BulkClassifyRoute : Route

// v1.22 T-3：「AI 记忆」管理页（我的 → AI 助手 → 我教过它什么）。
// 子页面，返回 = popBackStack 回「我的」。
@Serializable data object AiMemoryRoute : Route

// v1.26 账务底座：账户对账（已有的请鋮 + 差额复核队列）
@Serializable data object ReconcileRoute : Route

// v1.26 目标实体：目标金额 / 截止日 / 达成进度（我的 → 目标）
@Serializable data object GoalRoute : Route

// v1.27 MCP 接入：生成/吊销外部 Agent token + 配置片段（我的 → MCP 接入）
@Serializable data object McpRoute : Route
@Serializable data object SkillRoute : Route

// v1.26 月度复盘：一次点击出上月整份复盘（统计 → 复盘）
@Serializable data object MonthlyReviewRoute : Route

// v1.37 AI 财务沙盘：what-if 情景推演（统计 → 沙盘）
@Serializable data object SandboxRoute : Route

// v1.40 自动记账：监听支付通知 + 悬浮确认（我的 → 自动记账）。
// 也是深链目标：点常驻通知直接落到这页（协议值见 CaptureIntent.NAV_TARGET = "capture"）。
@Serializable data object CaptureSettingsRoute : Route

/**
 * 切 Tab 的标准写法（官方 bottom-navigation 模板）：
 * `popUpTo(起始页) { saveState = true }` 会把被弹掉的 Tab 状态存进 SaveableStateHolder，
 * `restoreState = true` 再取回来——**这两个参数必须成对出现**，只写 popUpTo 会把状态直接丢掉；
 * 缺了 `launchSingleTop`，连点同一个 Tab 会在返回栈里堆出一串重复目的地。
 * 所以底栏点击和"返回键回 Home"必须共用这一个函数，否则两条路径行为会不一致。
 */
fun NavHostController.navigateToTab(route: TabRoute) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/**
 * 当前目的地命中的 Tab 根；子页面/未知目的地返回 null。
 *
 * 底栏选中态和返回栈语义（MainActivity 的 BackHandler）都只看这一个函数：
 * 问"是不是 Tab 根"一次，而不是让每个 Tab 各自去比字符串。
 *
 * 为什么用 reified 的 `hasRoute<T>()` 而不是 `hasRoute(route::class)`：
 * Kotlin 里 `变量::class` 的类型是带投影的 `KClass<out TabRoute>`，传给 `KClass<T>` 参数要靠
 * 捕获类型推断，容易踩"推断出来的类型不接受"的编译错；reified 版本直接吃类字面量
 * （`TabRoute.Home` 这种 data object 类型），没有这个坑。
 * 也不用比较 `destination.route == 类名` 字符串：类型化路由的 route 串来自序列化器的
 * serialName，release 包被 R8 改名后 `qualifiedName` 会和它对不上，而 hasRoute 两边走同一个
 * 序列化器推导，混淆后依然匹配。
 *
 * 注：这里假设 5 个 Tab 是同一层级的扁平 destination（当前就是这样）。若将来把某个 Tab 包成
 * 嵌套 NavGraph，需要改成对 `destination.hierarchy` 做匹配。
 */
fun NavDestination?.tabRouteOrNull(): TabRoute? {
    val dest = this ?: return null
    return when {
        dest.hasRoute<TabRoute.Home>() -> TabRoute.Home
        dest.hasRoute<TabRoute.Stats>() -> TabRoute.Stats
        dest.hasRoute<TabRoute.Chat>() -> TabRoute.Chat
        dest.hasRoute<TabRoute.Accounts>() -> TabRoute.Accounts
        dest.hasRoute<TabRoute.Profile>() -> TabRoute.Profile
        else -> null
    }
}
