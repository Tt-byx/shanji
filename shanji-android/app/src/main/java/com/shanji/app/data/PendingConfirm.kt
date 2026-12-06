package com.shanji.app.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import com.shanji.app.data.db.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 预算目标与落库（v1.30 D5 抽出）。
 *
 * 抽出来的原因：确认弹层放在 ChatScreen 尾部实测**没有渲染**（那片区域的组合没被触发），
 * 而 MainActivity 顶层已经有 Snackbar 宿主、记账弹层等，弹层放在那里一定看得见。
 * 于是把「怎么算/怎么落库」放进数据层，ChatScreen 只负责投递待确认项。
 */
object BudgetApply {

    /** 预算目标的说法（总预算 / 某分类预算） */
    fun label(scope: String, catKey: String): String =
        if (scope == "category") "${Categories.of(catKey).label}预算" else "总预算"

    /** 真正落库，返回（回执文案, 撤销动作） */
    fun set(scope: String, catKey: String, amount: Double): Pair<String, (() -> Unit)?> {
        if (scope == "category") {
            val old = AppStore.budgets.list.firstOrNull {
                it.scope == "category" && it.category == catKey
            }?.amount
            AppStore.budgets.set("category", catKey, amount)
            val undo: () -> Unit = {
                AppStore.budgets.set("category", catKey, old ?: 0.0) // amount<=0 即删除
            }
            return "已设置${Categories.of(catKey).label}预算 ¥${fmtAmount(amount)}（月度循环）" to undo
        }
        val old = AppStore.budgets.total()
        AppStore.budgets.set("total", "", amount)
        return "已设置总预算 ¥${fmtAmount(amount)}（月度循环）" to { AppStore.budgets.set("total", "", old) }
    }
}

/** 一条待用户确认的预算设置（v1.30 D5：非自动档不再免确认直接落库） */
data class PendingBudgetConfirm(
    val scope: String,
    val catKey: String,
    val amount: Double,
    val callId: String = ""
)

/**
 * 待确认项的投递箱：ChatScreen 投递、MainActivity 渲染弹层。
 *
 * 用全局 Compose 状态而不是把状态挂在页面上：弹层必须在"看得见"的地方组合，
 * 而 AI 动作的执行发生在 ChatScreen 内部的回调里。
 */
object PendingConfirm {

    val budgets = mutableStateListOf<PendingBudgetConfirm>()

    private var appContext: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** 回写审计决定（失败静默：审计不能拦住用户操作） */
    fun settle(callId: String, decision: String) {
        val ctx = appContext ?: return
        if (callId.isBlank()) return
        scope.launch {
            runCatching {
                AppDatabase.getInstance(ctx).toolCallDao().decideByCallId(callId, decision)
            }
        }
    }
}