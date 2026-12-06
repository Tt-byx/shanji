package com.shanji.app.data

import androidx.compose.runtime.mutableStateOf

/**
 * v1.31 #10：Agent 待办角标的**事件源**。
 *
 * 原来 MainActivity 只在「切换目的地」时重算 pending 数：用户在弹层里确认/取消后回到同一页，
 * 角标还是旧数字，看起来像"没生效"。这里给审计决定的所有写入点一个统一的 bump，
 * MainActivity 观察 [revision] 即可事件驱动刷新（不用轮询，也不依赖页面切换）。
 */
object TodoBadge {

    /** 只读观察：Compose 里读 revision.value 会自动重组 */
    val revision = mutableStateOf(0)

    fun bump() {
        revision.value = revision.value + 1
    }
}
