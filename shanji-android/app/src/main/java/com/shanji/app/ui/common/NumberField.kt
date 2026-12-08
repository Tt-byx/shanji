package com.shanji.app.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.shanji.app.ui.theme.Primary

/**
 * 统一数字输入框（调研文档 UI 优化 #2/#9/#20）。
 *
 * 为什么要它：全仓有 9 个"填金额"的框（预算总/分类预算、周期记账金额、账户初始余额…），
 * 每个都自己写 `OutlinedTextField` + `filter { isDigit || '.' }`，于是出现了三种键盘
 * （有的没设 KeyboardType，弹出全键盘）、两种长度上限、以及 `toDoubleOrNull` 之前的
 * "1.2.3" 非法态。把「键盘类型 + 非法字符过滤 + 触控高度 + 主题样式」一次收口，
 * 调用方只负责存字符串。
 *
 * v1.37 视觉改造：M3 描边框换成 iOS 无框输入（与 common/IosNumberRow 同一画法——
 * 标签左、数字右对齐、单位在后，靠分组与分隔线分区）。这里用 BasicTextField + decorationBox
 * 自绘，是为了保留 IosNumberRow 给不了的两样东西：调用方的 FocusRequester，以及
 * ImeAction.Next 的成组跳转。
 *
 * 用法：
 * ```
 * // 金额（小数）
 * NumberField(value = totalText, onValueChange = { totalText = it }, label = "本月总预算", suffix = "元")
 * // 份数/期数（整数）
 * NumberField(value = countText, onValueChange = { countText = it }, label = "期数", decimal = false)
 * // 需要打开即聚焦时自己准备 FocusRequester（LaunchedEffect 里 requestFocus）
 * val fr = remember { FocusRequester() }
 * NumberField(..., focusRequester = fr)
 * ```
 *
 * 关于 ImeAction：固定 [ImeAction.Next]——这些框都成组出现（预算是一串分类预算），
 * 逐个往下跳比每填完一项就收键盘顺手。最后一项如果需要「完成」行为，
 * 由调用方在 Column 外层套 KeyboardActions 接管，不在本组件里猜。
 *
 * @param value 受控值（原始字符串，未格式化，避免 "1,000" 这种带千分位的值再解析出错）
 * @param onValueChange 已过滤的回调：只会收到 [0-9]、可选一个小数点、最长 10 字符
 * @param label 字段标题（行首标签，不再是浮在框线上的 M3 label）
 * @param decimal true = 允许小数（KeyboardType.Decimal）；false = 纯整数（KeyboardType.Number）
 * @param suffix 单位后缀（如"元""期"），可为空
 * @param focusRequester 可选的聚焦控制；传 null 表示不接管焦点
 */
@Composable
fun NumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    decimal: Boolean = true,
    suffix: String? = null,
    focusRequester: FocusRequester? = null
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp) // 调研 #12：输入框也要保证 48dp 触控高度
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f)
        )
        BasicTextField(
            value = value,
            // 过滤放在组件内部：调用方不必每处重写一遍 filter，也不会漏掉"第二个小数点"这类情况
            onValueChange = { raw -> onValueChange(sanitizeNumber(raw, decimal)) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.End
            ),
            // 键盘类型与原实现一致：小数走 Decimal、整数走 Number；ImeAction 仍是 Next
            keyboardOptions = KeyboardOptions(
                keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number,
                imeAction = ImeAction.Next
            ),
            // 蓝色光标是 iOS 输入框里最直接的「可输入」信号（原来靠 M3 的 Primary 描边表达）
            cursorBrush = SolidColor(Primary),
            modifier = Modifier
                .widthIn(min = 56.dp, max = 160.dp)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .bringIntoViewOnFocus(),
            // 无框线的空态占位：与 IosNumberRow 一致，显示灰色 "0" 而不是空白
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterEnd) {
                    if (value.isEmpty()) {
                        Text(
                            "0",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                            textAlign = TextAlign.End
                        )
                    }
                    inner()
                }
            }
        )
        if (suffix != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                suffix,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * 数字过滤（纯函数，便于在别处复用/单测）：
 * 1. 只留数字与小数点（[decimal]=false 时连小数点也去掉）；
 * 2. 最多保留第一个小数点，后面的点全部丢弃（"1.2.3" → "1.23"）；
 * 3. ".5" 补前导 0（显示习惯，且 toDoubleOrNull 也更稳）；
 * 4. 总长截到 10：预算/金额业务上不可能再长，防止长按粘贴把框撑爆。
 *
 * 注意这里**不**做"最多两位小数"的限制：用户正打到 "12." 时会被打断；
 * 提交端统一 `toDoubleOrNull()` + `fmtAmount()` 收口，展示层不会出现三位小数。
 *
 * 别删别改：common/AppleUI.kt 的 IosNumberRow 也在调这个函数（同一份数字口径）。
 */
internal fun sanitizeNumber(raw: String, decimal: Boolean): String {
    var out = raw.filter { it.isDigit() || (decimal && it == '.') }
    if (out.length > 10) out = out.take(10)
    if (!decimal) return out
    val firstDot = out.indexOf('.')
    if (firstDot < 0) return out
    out = out.substring(0, firstDot + 1) + out.substring(firstDot + 1).replace(".", "")
    if (out.startsWith(".")) out = "0$out"
    return out
}
