package com.shanji.app.capture

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 悬浮确认卡（纯 View 实现）。
 *
 * 为什么不用 Compose：这张卡挂在 Service 的 WindowManager 窗口里，没有 Activity 的
 * ViewTreeLifecycleOwner / SavedStateRegistryOwner，ComposeView 会直接抛异常；
 * 为一张 44dp 高的卡去引 lifecycle 注册表不值得，手写 View 反而稳。
 *
 * 视觉仍按 design/UI设计系统.md 的令牌走：白卡 r14、0.5 分隔线、16 内边距、44 触控、
 * 数字 20pt/中文 13pt；浮层比页面内卡片多一层 10dp 阴影（浮在别人 App 上需要层次）。
 */
class CaptureCardView(ctx: Context) : LinearLayout(ctx) {

    var onRecord: (() -> Unit)? = null
    var onIgnore: (() -> Unit)? = null

    private val dark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES

    private val cCard = if (dark) 0xFF1C1C1E.toInt() else 0xFFFFFFFF.toInt()
    private val cText1 = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
    private val cText2 = if (dark) 0xFF98989D.toInt() else 0xFF8A8A8E.toInt()
    private val cBlue = if (dark) 0xFF0A84FF.toInt() else 0xFF007AFF.toInt()
    private val cSep = if (dark) 0xFF2C2C2E.toInt() else 0xFFE5E5EA.toInt()

    private val badge: TextView
    private val amountView: TextView
    private val subView: TextView
    private val timeView: TextView

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setCornerRadius(dp(14f))
            setColor(cCard)
            // 深色下用"白色低透明"描边，浅色下用 iOS separator，都是 0.5dp 级别
            setStroke(dp(0.5f).roundToInt().coerceAtLeast(1), if (dark) 0x14FFFFFF else 0x1FE5E5EA)
        }
        elevation = dp(10f)

        // ---- 头部：来源徽章 + 金额 + 时间 ----
        val header = LinearLayout(ctx).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f).roundToInt(), dp(14f).roundToInt(), dp(16f).roundToInt(), dp(12f).roundToInt())
        }
        badge = TextView(ctx).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            layoutParams = LinearLayout.LayoutParams(dp(32f).roundToInt(), dp(32f).roundToInt())
        }
        val col = LinearLayout(ctx).apply {
            orientation = VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = dp(12f).roundToInt() }
        }
        amountView = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(cText1)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        subView = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(cText2)
            setPadding(0, dp(2f).roundToInt(), 0, 0)
        }
        timeView = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(cText2)
        }
        col.addView(amountView)
        col.addView(subView)
        header.addView(badge)
        header.addView(col)
        header.addView(timeView)

        // ---- 0.5dp 分隔线（整宽）：浮层里没有分组语义，缩进反而像列表 ----
        val sep = View(ctx).apply {
            setBackgroundColor(cSep)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(0.5f).roundToInt().coerceAtLeast(1)
            )
        }

        // ---- 动作行：忽略 / 记一笔，各占一半，44dp ----
        val actions = LinearLayout(ctx).apply { orientation = HORIZONTAL }
        val ignore = actionButton("忽略", cText2, record = false)
        val vSep = View(ctx).apply {
            setBackgroundColor(cSep)
            layoutParams = LinearLayout.LayoutParams(
                dp(0.5f).roundToInt().coerceAtLeast(1), ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val record = actionButton("记一笔", cBlue, record = true)
        actions.addView(ignore)
        actions.addView(vSep)
        actions.addView(record)

        addView(header)
        addView(sep)
        addView(actions)
    }

    fun bind(d: CaptureDraft) {
        amountView.text = "¥" + String.format(Locale.CHINA, "%,.2f", d.amount)
        subView.text = if (d.merchant.isNotBlank()) "${d.channelLabel} · ${d.merchant}" else "${d.channelLabel} · 付款"
        timeView.text = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(d.timeMs))

        val ch = CaptureChannel.of(d.channel)
        badge.text = when (ch) {
            CaptureChannel.ALIPAY -> "支"
            CaptureChannel.WECHAT -> "微"
            CaptureChannel.BANK -> "卡"
            CaptureChannel.OTHER -> "记"
        }
        val color = when (ch) {
            CaptureChannel.ALIPAY -> cBlue
            CaptureChannel.WECHAT -> if (dark) 0xFF30D158.toInt() else 0xFF34C759.toInt()
            CaptureChannel.BANK -> 0xFFFF9500.toInt()
            CaptureChannel.OTHER -> cText2
        }
        badge.setTextColor(color)
        badge.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setCornerRadius(dp(8f))
            setColor(withAlpha(color, 0.14f))
        }
    }

    private fun actionButton(label: String, color: Int, record: Boolean): TextView =
        TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            layoutParams = LinearLayout.LayoutParams(0, dp(44f).roundToInt(), 1f)
            isClickable = true
            setOnClickListener { if (record) onRecord?.invoke() else onIgnore?.invoke() }
            // 触控反馈：iOS 无涟漪，按压只降透明度（设计系统第 4 条：禁止 ripple）
            setOnTouchListener { v, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> v.alpha = 0.45f
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.alpha = 1f
                }
                false
            }
        }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (alpha * 255f).roundToInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }
}