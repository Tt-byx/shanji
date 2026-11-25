package com.shanji.app.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 全局 Snackbar 总线（U5/档零#3）：「记账保存成功 · 撤销」这类反馈发生在弹层关闭之后，
 * 弹层组合体已销毁、rememberCoroutineScope 会被取消，所以反馈必须挂在宿主 Scaffold 上。
 *
 * - MainActivity 的 Scaffold 挂 [SnackbarHostState]（attached=true）→ 走 Snackbar（可带撤销按钮）；
 * - 没有宿主的页面（分享记账页是独立 Activity）→ 自动降级 Toast，不静默丢反馈。
 */
object AppSnack {
    val host = SnackbarHostState()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** MainApp 组合时置 true、销毁时置 false（SnackbarHost 是否在岗） */
    @Volatile
    var attached = false
        private set

    fun setAttached(v: Boolean) { attached = v }

    fun show(
        context: Context,
        message: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null
    ) {
        if (!attached) {
            Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            // 连记几笔时不要排队：showSnackbar 是挂起语义，上一条不消失下一条就等着，
            // 而带动作的默认时长是 Indefinite（永不过期）→ 提示条会一条压一条、越积越多。
            // 所以先顶掉还在显示的那条，再用 Long(10s) 让它自己走。
            host.currentSnackbarData?.dismiss()
            val r = host.showSnackbar(
                message = message,
                actionLabel = actionLabel,
                withDismissAction = actionLabel != null,
                duration = SnackbarDuration.Long
            )
            if (r == SnackbarResult.ActionPerformed) onAction?.invoke()
        }
    }
}
