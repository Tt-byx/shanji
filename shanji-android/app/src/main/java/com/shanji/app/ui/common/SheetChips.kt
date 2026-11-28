package com.shanji.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.ui.theme.Primary

/**
 * 全 App 胶囊 chip 的唯一实现（v1.22 收口）。
 *
 * 为什么要收口：v1.21 之前全仓有 **4 份手写 chip**，视觉与手感各不相同——
 *
 * | 出处 | 未选中底色 | 边框 | 未选中字色 | 触控高 | 垂直内边距 |
 * |---|---|---|---|---|---|
 * | HomeScreen `CatChip` | surface | 有 1dp | onSurface | 48dp | 居中 |
 * | SearchScreen `FilterChip2` | surface | 无 | onSurface | 48dp | 8dp |
 * | RecurringScreen `Chip` | surfaceVariant | 无 | onSurfaceVariant | 48dp | 6dp |
 * | RecordSheet 裸 Text | surfaceVariant | 无 | onSurfaceVariant | **≈27dp** | 7dp |
 *
 * 结果就是同一款"选中一个分类"的控件，在不同页面底色不一样、有的带边框有的不带、
 * 有的点得着有的点不着。现在只有 [PillChip] 一种长相。
 *
 * 视觉 34dp / 触控 48dp 的 M3 官方做法：外框负责点击与最小触控高度，内层 Text 负责胶囊外观。
 */

/** chip 之间的横向间距。 */
val ChipGap: Dp = 8.dp

/**
 * chip 换行后的纵向间距。
 *
 * 为什么比横向小：每个 chip 的外框是 48dp 触控区，而可见胶囊只有约 34dp——
 * 上下各有约 7dp 的"无形内边距"。若纵向也用 8dp，两行胶囊之间实际会隔出约 22dp，
 * 而同一行里左右只隔 8dp，看起来就会"横紧竖散"。纵向取 4dp 让两种方向的视觉间距接近。
 */
val ChipGapV: Dp = 4.dp

/**
 * chip 流式容器。**任何 chip 行都必须走这里，不要直接写裸 `FlowRow`**——
 * `FlowRow` 的 `verticalArrangement` 默认是 Top（行间 0dp），只设 `horizontalArrangement`
 * 就会出现「横向有 8dp 缝、换行后两行贴死」的观感（v1.21 全仓 9 处踩了这个坑）。
 *
 * 刻意**不把 `FlowRowScope` 暴露给调用方**（content 是普通 `@Composable () -> Unit`）：
 * 否则每个调用点都得自己写 `@OptIn(ExperimentalLayoutApi::class)` 才能传进来。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChipFlow(
    modifier: Modifier = Modifier.fillMaxWidth(),
    content: @Composable () -> Unit
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(ChipGap),
        verticalArrangement = Arrangement.spacedBy(ChipGapV)
    ) {
        content()
    }
}

/**
 * 单个胶囊 chip：看着约 34dp、点得着 ≥48dp，选中 = 主题色底白字。
 *
 * @param stretch true 时内层胶囊撑满可用宽度——用在 [ChipGrid] 的等宽网格里；
 *                false 时按文案自适应宽度——用在 [ChipFlow] 的流式排布里
 */
@Composable
fun PillChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    minTouchTarget: Dp = 48.dp,
    stretch: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .then(if (stretch) Modifier.fillMaxWidth() else Modifier)
            .heightIn(min = minTouchTarget)
            .clickable(role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .then(if (stretch) Modifier.fillMaxWidth() else Modifier)
                .background(
                    if (selected) Primary else MaterialTheme.colorScheme.surfaceVariant,
                    RoundedCornerShape(999.dp)
                )
                // 撑满时左右内边距收窄，否则 4 等分列里长文案会被截断
                .padding(horizontal = if (stretch) 6.dp else 14.dp, vertical = 8.dp)
        )
    }
}

/**
 * 通用 chip 行：可选值列表 + 当前选中值 → 一行可换行的胶囊。
 *
 * 泛型 T 用「值相等」判定选中（分类 key、账户 id 这类值本身就是稳定标识），
 * 调用方不必给每项手写一张 chip。
 *
 * @param selected 当前选中项；null 表示无选中（用于"全部/不限"这类没有默认值的筛选）
 * @param label 值 → 展示文案；文案是 UI 概念，不放进数据模型
 * @param minTouchTarget 最小触控高度，默认 48dp；紧凑面板可传更小值，但别低于 40dp
 */
@Composable
fun <T> ChipRow(
    options: List<T>,
    selected: T?,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    minTouchTarget: Dp = 48.dp
) {
    ChipFlow {
        options.forEach { option ->
            PillChip(
                label = label(option),
                selected = option == selected,
                minTouchTarget = minTouchTarget,
                onClick = { onSelect(option) }
            )
        }
    }
}

/**
 * 等宽网格 chip（列数固定）。
 *
 * 为什么需要它：分类恰好 8 个，`ChipFlow` 按文案宽度排会排成 **6 + 2**，
 * 第二行只有两个、右侧空一大片，看着很散。改成 4 列等宽后两行都撑满、左右边缘对齐。
 * 不足一行的用 [Spacer] 补齐占位，避免下一行被拉宽。
 */
@Composable
fun <T> ChipGrid(
    options: List<T>,
    selected: T?,
    columns: Int,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    minTouchTarget: Dp = 48.dp
) {
    Column(verticalArrangement = Arrangement.spacedBy(ChipGapV)) {
        options.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(ChipGap)) {
                row.forEach { option ->
                    PillChip(
                        label = label(option),
                        selected = option == selected,
                        modifier = Modifier.weight(1f),
                        minTouchTarget = minTouchTarget,
                        stretch = true,
                        onClick = { onSelect(option) }
                    )
                }
                // 末行不足 columns 个：补不可见占位，保持每格等宽
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}