package com.shanji.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 「AI 生成」合规标识（v1.22 T-1）。
 *
 * 依据《人工智能生成合成内容标识办法》（2025-09-01 施行）：AI 生成的洞察卡/周报/月报/对话卡片
 * 必须有明显标识。这里做成一个可点的小角标，点开解释"依据是什么、怎么核对"——
 * 既满足合规，也把 v1.22 的「可核验」叙事落在用户看得见的地方，而不是一句藏在设置里的免责声明。
 *
 * 文案固定「AI 生成 · 依据本地账本」：前半句是合规要求，后半句是给用户的定心丸
 * （数据来自你自己的账本，不是模型编的）。
 */
@Composable
fun AiBadge(
    modifier: Modifier = Modifier,
    label: String = "AI 生成 · 依据本地账本"
) {
    var show by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clickable(role = Role.Button) { show = true },
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            label,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .background(
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                    RoundedCornerShape(999.dp)
                )
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
    if (show) {
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text("这条内容是 AI 生成的") },
            text = {
                Text(
                    "依据：你的本地账本数据 + 服务端模型。\n\n" +
                        "文中金额都来自账本；带下划线的数字可以点开，看到它对应的每一笔账单。\n" +
                        "如果 AI 说错了，你可以直接改账或删账——AI 只会给建议，不会替你改账本。",
                    fontSize = 13.sp, lineHeight = 20.sp
                )
            },
            confirmButton = { TextButton(onClick = { show = false }) { Text("知道了") } }
        )
    }
}
