package com.shanji.app.ui.common

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp

/**
 * 全宽主按钮的统一文字（v1.22.2 UI 收口）。
 *
 * 为什么需要它：Material3 Button 的内容 Row 默认居中，但项目里有不少
 * `Button(Modifier.fillMaxWidth().height(52.dp)) { Text("...") }` 的写法，
 * 一旦某个 Button 带了自定义 contentPadding / 图标 / 权重，文字就会偏左。
 * 统一走这里：fillMaxWidth + TextAlign.Center，视觉上永远居中。
 *
 * 字号/字重也统一到主按钮的 16sp / SemiBold；次按钮不要用这个件。
 */
@Composable
fun ButtonLabel(
    text: String,
    modifier: Modifier = Modifier,
    fontSize: Int = 16,
    fontWeight: FontWeight = FontWeight.SemiBold
) {
    Text(
        text = text,
        modifier = modifier.fillMaxWidth(),
        textAlign = TextAlign.Center,
        fontSize = fontSize.sp,
        fontWeight = fontWeight
    )
}