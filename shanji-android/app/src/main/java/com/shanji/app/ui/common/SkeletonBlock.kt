package com.shanji.app.ui.common

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 统一骨架块（调研文档 UI 优化 #19「统一骨架」/ #20「LoadingField」）。
 *
 * 为什么要它：原来加载中的占位有两种写法——`CircularProgressIndicator` 转圈，
 * 或者手搓一排 `Box().background(surfaceVariant)`（统计页三条骨架就是这么来的）。
 * 转圈只告诉用户"在忙"，不告诉他"往哪块地方填内容"，AI 文案回来时会整块跳变；
 * 骨架块提前占好版面，内容到了原地淡入，页面不抖。
 *
 * 用法：
 * ```
 * // 单块（宽度由 modifier 决定，通常铺满或按比例）
 * SkeletonBlock(13.dp, Modifier.fillMaxWidth(0.9f))
 * // 多行段落
 * SkeletonLines(3)
 * // 尊重系统"减少动态效果"/低端机想省重绘：关掉微光
 * SkeletonBlock(13.dp, Modifier.fillMaxWidth(), animated = false)
 * ```
 *
 * @param height 骨架条高度。按它替代的那行文字来给（正文 13~14dp、标题 16dp）
 * @param modifier 宽度/间距由调用方给；本组件不强行 fillMaxWidth，避免调用方传了比例宽度被覆盖
 * @param animated 微光动画开关。默认开；**必须可关**——关掉后连 infiniteRepeatable 都不创建，
 *   既不占 Choreographer 回调，也不会在"减少动画"的无障碍场景里持续闪烁
 */
@Composable
fun SkeletonBlock(
    height: Dp,
    modifier: Modifier = Modifier,
    animated: Boolean = true
) {
    val color = MaterialTheme.colorScheme.surfaceVariant
    // 用透明度呼吸而不是整条高光滑动：只改 alpha，一帧只重绘这一块；
    // 滑动 shimmer 要画渐变 + 位移，在 60Hz 低端机上会跟列表抢帧。
    val glow = if (animated) {
        val transition = rememberInfiniteTransition(label = "skeleton")
        transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900),
                repeatMode = RepeatMode.Reverse
            ),
            label = "skeleton-alpha"
        ).value
    } else {
        1f
    }
    Box(
        modifier = modifier
            .height(height)
            .alpha(glow)
            .background(color, RoundedCornerShape(6.dp))
    )
}

/**
 * 段落骨架：`lines` 条，最后一条短一些（0.6 宽），模拟"文字段落的收尾"。
 * 统计页/AI 文案占位都是这个形状，抽出来避免每处再写一遍 repeat。
 */
@Composable
fun SkeletonLines(
    lines: Int = 3,
    lineHeight: Dp = 13.dp,
    modifier: Modifier = Modifier,
    animated: Boolean = true
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(lines) { i ->
            SkeletonBlock(
                height = lineHeight,
                modifier = Modifier.fillMaxWidth(if (i == lines - 1 && lines > 1) 0.6f else 0.9f),
                animated = animated
            )
        }
    }
}
