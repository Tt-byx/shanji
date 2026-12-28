package com.shanji.app.ui.common

import androidx.compose.animation.core.tween
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.sp
import com.shanji.app.ui.theme.Red
import kotlinx.coroutines.delay
import kotlin.math.abs

/* ============================================================================
 * iOS / SwiftUI 语义组件（v1.23）
 *
 * 把 SwiftUI 的 List / Form / Section / NavigationStack / Picker 映射成 Compose：
 *   List(style: .insetGrouped)  → IosGroup + IosRow + IosDivider
 *   Section { }                 → IosSectionHeader + IosGroup
 *   NavigationStack title       → IosPageTitle（Large Title，34 Bold）
 *   .toolbar { Cancel/Save }    → IosNavBar
 *   .sheet / .fullScreenCover   → IosFormSheet（全屏、单层、无拖拽误关）
 *   Picker(.wheel)              → IosWheel
 * 全部遵守 44dp 触控目标与 16dp 页面边距。
 * ========================================================================== */

/** 页面大标题（iOS Large Title）。下方内容不再重复解释文字。 */
@Composable
fun IosPageTitle(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Column(modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.displayLarge,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f)
            )
            actions()
        }
        if (subtitle != null) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

/** 小组标题：13pt，二次色，左缩进 16dp（iOS grouped section header） */
@Composable
fun IosSectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 16.dp, top = 22.dp, bottom = 7.dp)
    )
}

/** insetGrouped 卡片：白底、12dp 圆角、无边框、无阴影（iOS 靠底色分层） */
@Composable
fun IosGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(content = content)
    }
}

/** 组内分隔线：左侧缩进 16dp（iOS 分隔线从文字起始处开始） */
@Composable
fun IosDivider(startIndent: Dp = 16.dp) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = startIndent)
            .height(0.5.dp)
            .background(MaterialTheme.colorScheme.outline)
    )
}

/**
 * iOS 列表行。title 17pt；value 右侧 17pt 二次色；chevron 仅可点行显示。
 * 触控高度 ≥44dp；整行可点。
 */
@Composable
fun IosRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    value: String? = null,
    leading: (@Composable () -> Unit)? = null,
    chevron: Boolean = false,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    valueColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val press = androidx.compose.animation.core.animateFloatAsState(
        if (pressed) 1f else 0f, tween(if (pressed) 70 else 150), label = "rowPress"
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .graphicsLayer { scaleX = 1f - press.value * .016f; scaleY = scaleX }
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .055f * press.value))
            .then(
                if (onClick != null) Modifier.clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick
                ) else Modifier
            )
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp)
                )
            }
        }
        if (value != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                value,
                style = MaterialTheme.typography.bodyLarge,
                color = valueColor,
                textAlign = TextAlign.End
            )
        }
        if (trailing != null) trailing()
        if (chevron) {
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

/** iOS 分段控件：灰底、选中药丸白底、13pt Semibold */
@Composable
fun IosSegmented(
    options: List<String>,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit
) {
    if (options.isEmpty()) return
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier.fillMaxWidth().height(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.065f))
            .padding(2.dp)
    ) {
        val unit = maxWidth / options.size
        val x by androidx.compose.animation.core.animateDpAsState(
            unit * selectedIndex.coerceIn(options.indices), tween(185), label = "segment")
        Box(Modifier.offset(x = x).width(unit).fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp)))
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.RadioButton) { onSelect(index) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    }
}

/** 文本按钮（Cancel / 清除等），不带任何解释性文案 */
@Composable
fun IosTextButton(
    text: String,
    color: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit
) {
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 17.sp, color = color)
    }
}

/**
 * 全屏模态表单（SwiftUI .fullScreenCover）。
 *
 * 为什么不用 ModalBottomSheet：sheets.md 明确「一次只显示一个 sheet」，
 * 而记账表单里再叠一层时间 sheet 就会让用户在下滑时误关整页。
 * 全屏模态只有一个明确的关闭路径（左上角取消），滚动、滚轮都不会关闭页面。
 */
@Composable
fun IosFormSheet(
    title: String,
    onDismiss: () -> Unit,
    leadingText: String = "取消",
    trailingText: String? = null,
    trailingEnabled: Boolean = true,
    trailingColor: Color = MaterialTheme.colorScheme.primary,
    onTrailing: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    var shown by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    LaunchedEffect(closing) { if (closing) { delay(240); onDismiss() } }
    androidx.activity.compose.BackHandler(enabled = true) { if (!closing) closing = true }

    AnimatedVisibility(
        visible = shown && !closing,
        enter = slideInVertically(initialOffsetY = { it }, animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow
        )) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {},
            color = MaterialTheme.colorScheme.background
        ) {
            Column(Modifier.fillMaxSize()) {
                Spacer(Modifier.height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding()))
                IosNavBar(
                    title = title,
                    onLeading = { if (!closing) closing = true },
                    leadingText = leadingText,
                    trailingText = trailingText,
                    trailingEnabled = trailingEnabled,
                    trailingColor = trailingColor,
                    onTrailing = { if (!closing) onTrailing?.invoke() }
                )
                Box(Modifier.weight(1f).imePadding()) { content() }
                Spacer(Modifier.height(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()))
            }
        }
    }
}

/**
 * 与 [IosFormSheet] 相同的表单，但放在独立 Dialog 窗口里。
 * 宿主页里直接摆 Surface 会被底栏/浮层按组合树 z 序压住；开成 Dialog 才能盖住整屏。
 */
@Composable
fun IosFormSheetOverlay(
    title: String,
    onDismiss: () -> Unit,
    leadingText: String = "取消",
    trailingText: String? = null,
    trailingEnabled: Boolean = true,
    trailingColor: Color = MaterialTheme.colorScheme.primary,
    onTrailing: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    FormWindow(onDismiss) {
        IosFormSheet(
            title = title,
            onDismiss = onDismiss,
            leadingText = leadingText,
            trailingText = trailingText,
            trailingEnabled = trailingEnabled,
            trailingColor = trailingColor,
            onTrailing = onTrailing,
            content = content
        )
    }
}

@Composable
internal fun FormWindow(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val dialogWindowProvider = generateSequence(LocalView.current.parent) { it.parent }
            .filterIsInstance<DialogWindowProvider>().firstOrNull()
        val view = LocalView.current
        val light = MaterialTheme.colorScheme.background.luminance() > .5f
        // Compose applies the dialog system bar appearance on attach. Reapply after focus changes.
        val focused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(view, light, focused) {
            androidx.compose.runtime.withFrameNanos { }
            dialogWindowProvider?.window?.let { window ->
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND or
                    android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
                window.setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.MATCH_PARENT)
                window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = light
                controller.isAppearanceLightNavigationBars = light
            }
        }
        content()
    }
}

/** 模态顶栏：取消（左）/ 标题（中 17 Semibold）/ 保存（右 17 Semibold） */
@Composable
fun IosNavBar(
    title: String,
    onLeading: () -> Unit,
    leadingText: String = "取消",
    trailingText: String? = null,
    trailingEnabled: Boolean = true,
    trailingColor: Color = MaterialTheme.colorScheme.primary,
    onTrailing: (() -> Unit)? = null
) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = 16.dp)
    ) {
        Box(Modifier.align(Alignment.CenterStart)) {
            IosTextButton(leadingText, onClick = onLeading, color = MaterialTheme.colorScheme.primary)
        }
        Text(
            title,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.align(Alignment.Center)
        )
        if (trailingText != null) {
            val color = if (trailingEnabled) trailingColor else trailingColor.copy(alpha = 0.35f)
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .heightIn(min = 44.dp)
                    .clickable(enabled = trailingEnabled, role = Role.Button) {
                        onTrailing?.invoke()
                    }
                    .padding(horizontal = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(trailingText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = color)
            }
        }
    }
}

/** iOS 滚轮：无高亮条，靠字号/颜色/上下渐隐表达选中（更接近 UIPickerView） */
@Composable
fun IosWheel(
    values: List<String>,
    initialIndex: Int,
    modifier: Modifier = Modifier,
    onSelected: (Int) -> Unit
) {
    val itemHeight = 40.dp
    val state = rememberLazyListState(
        initialFirstVisibleItemIndex = initialIndex.coerceIn(0, values.lastIndex)
    )
    val fling = rememberSnapFlingBehavior(lazyListState = state)
    val selected by remember(values.size) {
        derivedStateOf {
            val info = state.layoutInfo
            val center = (info.viewportStartOffset + info.viewportEndOffset) / 2f
            val closest = info.visibleItemsInfo.minByOrNull { item ->
                abs(item.offset + item.size / 2f - center)
            }
            (closest?.index ?: state.firstVisibleItemIndex).coerceIn(0, values.lastIndex)
        }
    }
    LaunchedEffect(selected) {
        // 防抖：fling 过程中 selected 每帧都在变，直接回调会让表单状态每帧重写一次、
        // 整页（含预算跑道）跟着重组。停稳 80ms 再回调一次即可。
        kotlinx.coroutines.delay(80)
        onSelected(selected)
    }

    Box(modifier.height(itemHeight * 5)) {
        LazyColumn(
            state = state,
            flingBehavior = fling,
            contentPadding = PaddingValues(vertical = itemHeight * 2),
            modifier = Modifier.fillMaxSize()
        ) {
            items(values.size) { i ->
                val isSelected = i == selected
                Box(
                    Modifier.height(itemHeight).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        values[i],
                        fontSize = if (isSelected) 23.sp else 20.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    )
                }
            }
        }
        // 上下渐隐：iOS 滚轮边缘淡出
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(48.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.surface.copy(alpha = 0f))
                    )
                )
        )
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(48.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(MaterialTheme.colorScheme.surface.copy(alpha = 0f), MaterialTheme.colorScheme.surface)
                    )
                )
        )
    }
}

/* ============================ v1.35 表单与子页 ============================ */

/** 子页大标题：返回箭头 + Large Title，与 5 个 Tab 页同字号 */
@Composable
fun IosBackTitle(
    title: String,
    onBack: () -> Unit,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(44.dp).clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
        }
        Text(
            title,
            style = MaterialTheme.typography.displayLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f)
        )
        trailing?.invoke(this)
    }
}

/** 表单数字行：标签左、输入右对齐、单位在后；无框线，靠分组与分隔线分区 */
@Composable
fun IosNumberRow(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    suffix: String = "元",
    decimal: Boolean = true
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        BasicTextField(
            value = value,
            onValueChange = { onChange(sanitizeNumber(it, decimal)) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.End
            ),
            keyboardOptions = KeyboardOptions(
                keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number,
                imeAction = ImeAction.Next
            ),
            modifier = Modifier.widthIn(min = 56.dp, max = 160.dp).bringIntoViewOnFocus(),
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
        Spacer(Modifier.width(6.dp))
        Text(suffix, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 表单文本行（单行、右对齐、无框线） */
@Composable
fun IosTextFieldRow(
    label: String,
    value: String,
    placeholder: String,
    // v1.39：token 这类密钥字段要掩码。录屏 / 旁人肩窥时明文回显等于直接泄露。
    // 注意必须在 onChange 之前：尾随 lambda 只能绑到最后一个参数。
    masked: Boolean = false,
    onChange: (String) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.End
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            visualTransformation = if (masked) {
                androidx.compose.ui.text.input.PasswordVisualTransformation()
            } else {
                androidx.compose.ui.text.input.VisualTransformation.None
            },
            modifier = Modifier.widthIn(min = 80.dp, max = 220.dp).bringIntoViewOnFocus(),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterEnd) {
                    if (value.isEmpty()) {
                        Text(
                            placeholder,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                            textAlign = TextAlign.End
                        )
                    }
                    inner()
                }
            }
        )
    }
}

/** 表单多行文本（技能描述 / 导入文本）：无框线，固定最小高度，内部可滚；readOnly 只做展示 */
@Composable
fun IosTextArea(
    value: String,
    placeholder: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    minHeight: Dp = 120.dp,
    readOnly: Boolean = false
) {
    Box(
        modifier.fillMaxWidth().heightIn(min = minHeight)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        if (readOnly) {
            Text(
                value.ifBlank { placeholder },
                style = MaterialTheme.typography.bodyLarge,
                color = if (value.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                else MaterialTheme.colorScheme.onSurface
            )
        } else {
            if (value.isEmpty()) {
                Text(
                    placeholder,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface
                ),
                modifier = Modifier.fillMaxWidth().bringIntoViewOnFocus()
            )
        }
    }
}

/** iOS 搜索框：灰底圆角、放大镜、右侧清除；只做输入，不做解释 */
@Composable
fun IosSearchField(
    value: String,
    placeholder: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    // v1.39：搜索页进页要自动弹键盘，把焦点请求器开放给调用方
    focusRequester: FocusRequester? = null
) {
    Row(
        modifier.fillMaxWidth().height(36.dp)
            .background(
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                RoundedCornerShape(10.dp)
            )
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Filled.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(6.dp))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier.weight(1f).then(
                if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier
            ),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            placeholder,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        )
                    }
                    inner()
                }
            }
        )
        if (value.isNotEmpty()) {
            Box(
                // 热区 40dp：原来 24dp 拇指点不准，且读屏只听到「搜索框」
                Modifier.size(40.dp).clickable(role = Role.Button) { onChange("") },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "清除",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

/** 开关行，与独立开关共用黑白配色 */
@Composable
fun IosSwitchRow(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        IosToggle(checked, onChange)
    }
}

/**
 * 滑杆行：标签 + 当前值在上，滑杆在下。
 * 值只在右侧显示（不画刻度），iOS 的滑杆靠位置与数值表达，不靠说明文字。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IosSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onChange: (Float) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(
                valueLabel,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        val span = (range.endInclusive - range.start)
        val stepSize = if (steps > 0) span / (steps + 1) else 0f
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            // 离散取值由这里自己吸附。为什么不用 Slider 的 steps 参数：
            // M3 1.3 的 steps 会在轨道上画一串"停止点"圆点，且默认拇指是竖条 handle——
            // 那是 Material 的滑杆语言，与 iOS"白圆拇指 + 纯色轨道"完全是两套。
            onValueChange = { v ->
                onChange(
                    if (stepSize > 0f) {
                        range.start + Math.round((v - range.start) / stepSize) * stepSize
                    } else v.coerceIn(range.start, range.endInclusive)
                )
            },
            valueRange = range,
            steps = 0,
            colors = SliderDefaults.colors(
                thumbColor = Color.Transparent,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
            ),
            thumb = {
                Box(
                    Modifier
                        .size(22.dp)
                        .shadow(2.dp, CircleShape)
                        .background(Color.White, CircleShape)
                )
            },
            // 轨道末端默认会画一个"停止点"蓝点（M3 的完工指示），iOS 滑杆没有这个记号
            track = { state ->
                SliderDefaults.Track(
                    sliderState = state,
                    colors = SliderDefaults.colors(
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                    ),
                    drawStopIndicator = null
                )
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * iOS Alert：270dp、22dp 圆角、标题 + 可选一行数据说明、底部两条 44dp 动作。
 * 没有 Material 的 28dp 大圆角与撑满宽度的按钮——那两处是平台辨识度最高的差异。
 */
@Composable
fun IosAlert(
    title: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    message: String? = null,
    dismissText: String = "取消",
    destructive: Boolean = false
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.width(270.dp)
        ) {
            Column {
                Column(
                    Modifier.fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        title,
                        style = MaterialTheme.typography.headlineMedium,
                        textAlign = TextAlign.Center
                    )
                    if (!message.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                Box(
                    Modifier.fillMaxWidth().height(0.5.dp)
                        .background(MaterialTheme.colorScheme.outline)
                )
                Row(Modifier.fillMaxWidth().height(44.dp)) {
                    Box(
                        Modifier.weight(1f).fillMaxHeight()
                            .clickable(role = Role.Button, onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(dismissText, fontSize = 17.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    Box(
                        Modifier.width(0.5.dp).fillMaxHeight()
                            .background(MaterialTheme.colorScheme.outline)
                    )
                    Box(
                        Modifier.weight(1f).fillMaxHeight()
                            .clickable(role = Role.Button, onClick = onConfirm),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            confirmText,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (destructive) Red else MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

/** 导入/等待态：无按钮、无说明，只有进度与一个词 */
@Composable
fun IosProgressDialog(text: String) {
    Dialog(onDismissRequest = {}) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.width(200.dp)
        ) {
            Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(Modifier.height(14.dp))
                Text(text, style = MaterialTheme.typography.headlineMedium)
            }
        }
    }
}

/**
 * iOS 风格细进度条：圆角轨道 + 实心填充，没有末端圆点。
 *
 * 为什么不用 Material 的 LinearProgressIndicator：M3 默认带「末端停止点」，
 * 0% 时那个圆点停在最右端，看起来像"已经满了"；且它属于 Material 视觉语言，
 * 与本 App 的苹果风不一致（目标页 / 预算卡 / 复盘页原来各有一个）。
 */
@Composable
fun IosProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.outline,
    height: Dp = 8.dp
) {
    val p = progress.coerceIn(0f, 1f)
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(999.dp))
            .background(trackColor)
    ) {
        if (p > 0f) {
            Box(
                Modifier
                    .fillMaxWidth(p)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(color)
            )
        }
    }
}

/**
 * iOS 圆形勾选（列表多选）。
 *
 * 为什么自绘：Material 的 Checkbox 是圆角方框 + 对勾，是 Android 的视觉语言；
 * iOS List 的多选是「空心细圆 → 选中变实心圆 + 白勾」，而本 App 的 role 早已按
 * Role.Checkbox/RadioButton 写好，只差这一层皮。
 */
@Composable
fun IosCheckmark(
    checked: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    size: Dp = 22.dp
) {
    val mark = when {
        checked -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
    }
    Box(
        modifier
            .then(
                if (onClick != null) Modifier
                    .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                    // 用 toggleable 而不是 clickable：读屏才会播报「已勾选 / 未勾选」，
                    // 只用 clickable + role 时 TalkBack 只会念「按钮」。
                    .toggleable(value = checked, role = Role.Checkbox) { onClick() }
                else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(if (checked) mark else Color.Transparent)
                .then(if (checked) Modifier else Modifier.border(1.5.dp, mark, CircleShape)),
            contentAlignment = Alignment.Center
        ) {
            if (checked) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(size * 0.62f)
                )
            }
        }
    }
}

/** 独立开关（不带标签行）：颜色随系统主题变化 */
@Composable
fun IosToggle(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        enabled = enabled,
        modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = MaterialTheme.colorScheme.surface,
            checkedTrackColor = MaterialTheme.colorScheme.onSurface,
            checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = Color.White,
            uncheckedTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
            uncheckedBorderColor = Color.Transparent
        )
    )
}

/**
 * iOS 日期选择（年 / 月 / 日 三列滚轮）。
 *
 * 为什么不再用 Material 的 DatePickerDialog：那是整月网格 + Material 头部色块，
 * 与记账弹层里「今天 / 昨天 / 前天 + 时分滚轮」的 iOS 语言并排放在一起会打架。
 */
@Composable
fun IosDatePickerOverlay(
    title: String,
    date: java.time.LocalDate,
    onPick: (java.time.LocalDate) -> Unit,
    onDismiss: () -> Unit
) {
    var year by remember { mutableStateOf(date.year) }
    var month by remember { mutableStateOf(date.monthValue) }
    var day by remember { mutableStateOf(date.dayOfMonth) }
    val years = (date.year - 5..date.year + 5).toList()
    val maxDay = java.time.YearMonth.of(year, month).lengthOfMonth()
    IosFormSheetOverlay(
        title = title,
        onDismiss = onDismiss,
        trailingText = "完成",
        onTrailing = {
            onPick(java.time.LocalDate.of(year, month, day.coerceIn(1, maxDay)))
            onDismiss()
        }
    ) {
        Row(Modifier.fillMaxSize()) {
            IosWheel(years.map { "${it}年" }, years.indexOf(year), Modifier.weight(1f)) {
                year = years[it]
                day = day.coerceIn(1, java.time.YearMonth.of(year, month).lengthOfMonth())
            }
            IosWheel((1..12).map { "${it}月" }, month - 1, Modifier.weight(1f)) {
                month = it + 1
                day = day.coerceIn(1, java.time.YearMonth.of(year, month).lengthOfMonth())
            }
            IosWheel((1..maxDay).map { "${it}日" }, day.coerceIn(1, maxDay) - 1, Modifier.weight(1f)) {
                day = it + 1
            }
        }
    }
}



