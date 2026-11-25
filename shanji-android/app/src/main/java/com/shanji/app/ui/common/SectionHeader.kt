package com.shanji.app.ui.common

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 统一卡片小节标题（调研文档 UI 优化 #20「设计系统收敛」）。
 *
 * 为什么要它：统计页/画像卡/各设置卡片里的"卡片内小标题"原来都是就地手写
 * `Text("...", fontSize = 14.sp, fontWeight = SemiBold)`，字号在 13/14/15 间飘、
 * 有的 SemiBold 有的 Medium；右侧要放动作（重新生成、查看全部）时又是另一套 Row+weight 写法。
 * 收成一份：左标题 + 弹性空白 + 可选右侧动作，保证全站卡片标题左对齐在同一条竖线上。
 *
 * 用法：
 * ```
 * SectionHeader("分类占比")
 * SectionHeader("本月画像") {
 *     Text("重新生成", fontSize = 12.sp, color = Primary,
 *          modifier = Modifier.defaultMinSize(48.dp, 48.dp).clickable(role = Role.Button) { ... })
 * }
 * ```
 * 注意：右侧动作只放"一行小字/图标按钮"，并自己保证 ≥48dp 触控区（调研 #12）——
 * 本组件不替你撑热区，避免把布局高度撑到不像标题行。
 *
 * @param title 标题文案，建议 ≤8 字（卡片内标题是配角，别抢大数字的注意力）
 * @param trailing 右侧动作槽位，可为空；垂直居中对齐标题
 */
@Composable
fun SectionHeader(
    title: String,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
}
