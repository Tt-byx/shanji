package com.shanji.app.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 统一空态 / 失败态（调研文档 UI 优化 #20「设计系统收敛」）。
 *
 * 为什么要它：全仓原来每个页面的"没有数据/加载失败"都是各写一段 Text——
 * 字号（12~14sp）、颜色（outline / onSurfaceVariant）、有没有留白全不一样，
 * 用户看到的"空"有十几种长相。这里收成一份：图标位 + 标题 + 说明 + 可选动作按钮，
 * 内容整体水平居中、垂直方向居中排列。
 *
 * 使用方式（例：统计页分类占比为空）：
 * ```
 * if (cats.isEmpty()) {
 *     EmptyState(title = "还没有支出记录", hint = "记一笔就能看到分类占比")
 * }
 * ```
 * 带动作按钮（例：画像生成失败后可重试）：
 * ```
 * EmptyState(
 *     title = "画像没生成出来",
 *     hint = err,
 *     action = { TextButton(onClick = retry) { Text("重试") } }
 * )
 * ```
 *
 * 约定：本组件只依赖 compose + 项目 theme（Primary/onSurfaceVariant/outline），
 * 不引第三方与图标库——图标位是内联 Canvas 画的，换主题后自动跟随 outline 色。
 *
 * @param title 一句话说清"为什么这里是空的"（必填，不要写"暂无数据"这种没说信息量的词）
 * @param hint 补充说明/下一步怎么做，可为空
 * @param action 可选动作（按钮），由调用方传 composable，便于复用已有的按钮样式
 */
@Composable
fun EmptyState(
    title: String,
    hint: String? = null,
    /**
     * 是否画顶部那个"空盒子"图标。
     * v1.22：卡片内空态（例如统计页「本月画像」）关掉它——卡片本身已经有标题栏和 14dp 内边距，
     * 再叠一个 36dp 的淡灰空盒子，整块会显得空落落的、留白比内容还多。
     * 整页空态（没有账单、没有搜索结果）保留，那时它起的是"占位说明"的作用。
     */
    glyph: Boolean = true,
    action: (@Composable () -> Unit)? = null
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (glyph) {
            EmptyGlyph()
            Spacer(Modifier.height(8.dp))
        }
        Text(
            title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        if (hint != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                hint,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        if (action != null) {
            Spacer(Modifier.height(12.dp))
            action()
        }
    }
}

/**
 * 图标位：一个内联画出来的"空盒子"。
 * 不直接引 material-icons-extended 的 Inbox，是因为收敛件要能被任何页面安全引用——
 * 图标库依赖一旦变动，空态会在全仓同时崩；Canvas 画的只有 outline 色，零依赖零成本。
 */
@Composable
private fun EmptyGlyph() {
    val color = MaterialTheme.colorScheme.outline
    Canvas(Modifier.size(36.dp)) {
        val strokePx = 2.dp.toPx()
        // 盒身：上下留出 8dp 让盒子看起来"立"在文字上方而不是贴边
        drawRoundRect(
            color = color,
            topLeft = Offset(strokePx, 9.dp.toPx()),
            size = Size(size.width - strokePx * 2, size.height - 17.dp.toPx()),
            cornerRadius = CornerRadius(6.dp.toPx()),
            style = Stroke(width = strokePx)
        )
        // 盒口一条横线：暗示"里面是空的"，比纯方框更像"空"
        drawLine(
            color = color,
            start = Offset(9.dp.toPx(), 16.dp.toPx()),
            end = Offset(size.width - 9.dp.toPx(), 16.dp.toPx()),
            strokeWidth = strokePx
        )
    }
}
