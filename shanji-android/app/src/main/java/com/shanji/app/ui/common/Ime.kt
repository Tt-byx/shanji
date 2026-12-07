package com.shanji.app.ui.common

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 输入框聚焦时把自身滚进可视区。
 *
 * 为什么必须有：`imePadding()` 只缩小内容区，不会自动把"刚获得焦点、但已经在键盘下面"的
 * 输入框滚出来——用户点备注/一句话记账时，键盘一抬就把输入框盖住。
 *
 * 两次 bringIntoView：第一次 120ms 赶上键盘动画的开头，第二次 340ms 等 IME inset 落定；
 * 只调一次会在键盘还没抬起时按旧视口计算，滚动量不够。
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.bringIntoViewOnFocus(): Modifier = composed {
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    this
        .bringIntoViewRequester(requester)
        .onFocusChanged { state ->
            if (state.isFocused) {
                scope.launch {
                    delay(120)
                    runCatching { requester.bringIntoView() }
                    delay(220)
                    runCatching { requester.bringIntoView() }
                }
            }
        }
}