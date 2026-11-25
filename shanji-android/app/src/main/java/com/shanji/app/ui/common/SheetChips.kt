package com.shanji.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.ui.theme.Primary

/**
 * 统一 chip 行（调研文档 UI 优化 #20「设计系统收敛」+ #12「触控区 48dp」）。
 *
 * 为什么要它：调研文档核实过全仓有 **4 份重复的 chip 实现**（各自 10~20 行、选中色/内边距/
 * 圆角写法还不完全一致）：
 * - `RecordSheet.kt` 的快捷日期 chips、账户 chips（约 503~550 行）
 * - `SearchScreen.kt` 的 `FilterChip2`（约 524 行；这份已经是 48dp 热区，可以当基准）
 * - `RecurringScreen.kt` 的私有 `Chip`（约 507 行起，只有 6dp 纵向内边距、热区不足）
 * - `AccountsScreen.kt` 的账户/分类选择 chips（约 661 行附近）
 * 另外本轮新加的 `BulkClassifyScreen.kt` 里也有一份胶囊 chip。
 * 这里把「视觉 34dp 胶囊 + 触控 ≥48dp」的 M3 官方约定固定下来，后续替换点清单见上，
 * **本轮不动那 4 处调用方**（各自归属别的代理，避免并行改同一文件冲突）；
 * 它们替换时的写法就是把列表 + 选中值直接交给本组件：
 * ```
 * ChipRow(options = Categories.all, selected = Categories.of(cat), label = { it.label },
 *         onSelect = { cat = it.key })
 * ```
 *
 * 泛型 T 的可选值列表 + `selected == option` 判定：调用方不必再给每项手写一张 chip，
 * 也用值相等而不是下标（分类 key、账户 id 这类值本身就是稳定标识）。
 *
 * @param options 可选值列表（顺序即展示顺序）
 * @param selected 当前选中项；null 表示无选中（用于"全部/不限"这类没有默认值的筛选）
 * @param label 值 → 展示文案；文案是 UI 概念，不放进入参类型里，避免为了展示去改数据模型
 * @param onSelect 点击回调（点击当前选中项也会回调，幂等：调用方自己决定要不要 toggle）
 * @param minTouchTarget 最小触控高度，默认 48dp（调研 #12）；紧凑面板可传更小值，但别低于 40dp
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChipRow(
    options: List<T>,
    selected: T?,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    minTouchTarget: Dp = 48.dp
) {
    // FlowRow 而不是横向 scroll：筛选/分类这类 chip 数量不定（8 个分类、N 个账户），
    // 换行比"藏一半在屏幕外"更容易发现；项目里 SearchScreen 的筛选面板也是这么做的。
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            // 触控区包在 Box 上、视觉胶囊在内层：看着 34dp、点得着 48dp（M3 chip 同样处理）
            Box(
                modifier = Modifier
                    .heightIn(min = minTouchTarget)
                    .clickable(role = Role.RadioButton) { onSelect(option) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label(option),
                    fontSize = 13.sp,
                    color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .background(
                            color = if (isSelected) Primary else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(999.dp)
                        )
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }
    }
}
