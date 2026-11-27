package com.shanji.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AiCallException
import com.shanji.app.ui.theme.Amber

/**
 * AI 失败态的「同一句话」（v1.22 T-5）。
 *
 * 现状：7 个 AI 入口有 5 种表现——有的是红字、有的是 Toast、有的静默降级、有的永远转圈。
 * 用户分不清"AI 忙/网断了/服务挂了"，也不知道能不能重试。
 *
 * 统一两条：
 * 1. 文案：忙就说"AI 正忙，稍后再试"；其它情况用人话 message；都没有才兜底。
 * 2. 组件：琥珀色一行提示 + 可选「重试」胶囊，绝不占大版面、绝不阻塞页面其余功能。
 */
fun aiErrorText(e: Throwable?): String {
    if ((e as? AiCallException)?.isBusy == true) return "AI 正忙，稍后再试"
    val msg = e?.message?.trim().orEmpty()
    return if (msg.isBlank()) "AI 暂时不可用，稍后再试" else msg
}

@Composable
fun AiFailBanner(
    message: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Amber.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "⚠ $message",
            fontSize = 12.sp,
            lineHeight = 18.sp,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        if (onRetry != null) {
            Spacer(Modifier.width(4.dp))
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClick = onRetry)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("重试", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
