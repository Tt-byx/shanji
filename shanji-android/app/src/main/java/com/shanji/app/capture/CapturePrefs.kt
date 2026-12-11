package com.shanji.app.capture

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat

/**
 * 自动记账的开关、权限状态与去重记录（全部落在 SharedPreferences）。
 *
 * 隐私边界（这一条是硬约束）：这里存的只有**开关、计数、金额指纹**，
 * 不存通知原文、不存商户名、不存任何能还原聊天/验证码的内容。
 * 闪记的 AI 能力走服务端，任何一行原文都不允许进网络请求。
 */
object CapturePrefs {

    private const val FILE = "shanji_capture"

    private const val K_ENABLED = "enabled"
    private const val K_OVERLAY = "overlay"
    private const val K_PREFIX_CH = "ch_"
    private const val K_FP = "fp"                 // 指纹串：cents@ms;cents@ms;…
    private const val K_LAST_ANY = "last_any_ms"  // 全局节流（同一条通知被系统重发多次）
    private const val K_LAST_AT = "last_at"
    private const val K_LAST_AMOUNT = "last_amount"
    private const val K_LAST_CHANNEL = "last_channel"
    private const val K_TODAY_DATE = "today_date"
    private const val K_TODAY_COUNT = "today_count"
    private const val K_TOTAL = "total_count"

    /** 指纹比对窗口：同金额 ±3 分钟内只提示一次（支付宝/银行常常通知与短信各来一条） */
    private const val FP_WINDOW_MS = 180_000L
    /** 全局节流：1.5 秒内的第二条直接丢（很多 App 会 invalidate 后重发同一条通知） */
    private const val THROTTLE_MS = 1_500L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /* ---------------- 开关（默认全关：必须先给权限，否则开了也没用） ---------------- */

    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean(K_ENABLED, false)

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(K_ENABLED, on).apply()
    }

    fun overlayCard(ctx: Context): Boolean = prefs(ctx).getBoolean(K_OVERLAY, true)

    fun setOverlayCard(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(K_OVERLAY, on).apply()
    }

    /** 其他 App 默认关：最容易误报的一档，开了要先看几天 */
    fun channelEnabled(ctx: Context, ch: CaptureChannel): Boolean =
        prefs(ctx).getBoolean(K_PREFIX_CH + ch.key, ch != CaptureChannel.OTHER)

    fun setChannelEnabled(ctx: Context, ch: CaptureChannel, on: Boolean) {
        prefs(ctx).edit().putBoolean(K_PREFIX_CH + ch.key, on).apply()
    }

    /* ---------------- 权限状态 ---------------- */

    /** 通知使用权：用户在本机「通知 → 通知使用权」里勾了闪记 */
    fun notificationAccess(ctx: Context): Boolean = runCatching {
        NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
    }.getOrDefault(false)

    fun overlayGranted(ctx: Context): Boolean = runCatching {
        Settings.canDrawOverlays(ctx)
    }.getOrDefault(false)

    fun batteryWhitelisted(ctx: Context): Boolean = runCatching {
        val pm = ctx.getSystemService(PowerManager::class.java)
        pm.isIgnoringBatteryOptimizations(ctx.packageName)
    }.getOrDefault(false)

    /** 真正会开始监听的完整条件 */
    fun canListen(ctx: Context): Boolean = enabled(ctx) && notificationAccess(ctx)

    /* ---------------- 去重 ---------------- */

    /**
     * 这个金额刚提示过吗？
     * @param cents 金额的"分"（避免浮点误差：28.0 与 28.0000001 视为同一笔）
     */
    fun seenRecently(ctx: Context, cents: Long, now: Long): Boolean {
        val p = prefs(ctx)
        val lastAny = p.getLong(K_LAST_ANY, 0L)
        if (now - lastAny in 0..THROTTLE_MS) return true
        val entries = p.getString(K_FP, "").orEmpty().split(';')
        for (e in entries) {
            if (e.isBlank()) continue
            val at = e.indexOf('@')
            if (at <= 0) continue
            val c = e.substring(0, at).toLongOrNull() ?: continue
            val t = e.substring(at + 1).toLongOrNull() ?: continue
            if (c == cents && kotlin.math.abs(now - t) <= FP_WINDOW_MS) return true
        }
        return false
    }

    fun markSeen(ctx: Context, cents: Long, now: Long) {
        val p = prefs(ctx)
        val all = p.getString(K_FP, "").orEmpty().split(';')
            .filter { it.isNotBlank() }
            .filter { it.substringAfter('@', "0").toLongOrNull()?.let { t -> now - t <= FP_WINDOW_MS } ?: false }
        val tail = (all + "$cents@$now").takeLast(12).joinToString(";")
        p.edit().putString(K_FP, tail).putLong(K_LAST_ANY, now).apply()
    }

    /* ---------------- 计数与最近一次（设置页展示用） ---------------- */

    fun recordCapture(ctx: Context, ch: CaptureChannel, amount: Double, now: Long) {
        val p = prefs(ctx)
        val today = java.time.LocalDate.now().toString()
        val sameDay = p.getString(K_TODAY_DATE, "") == today
        val e = p.edit()
            .putLong(K_LAST_AT, now)
            .putString(K_LAST_AMOUNT, amount.toString())
            .putString(K_LAST_CHANNEL, ch.key)
            .putInt(K_TOTAL, p.getInt(K_TOTAL, 0) + 1)
        if (sameDay) e.putInt(K_TODAY_COUNT, p.getInt(K_TODAY_COUNT, 0) + 1)
        else e.putString(K_TODAY_DATE, today).putInt(K_TODAY_COUNT, 1)
        e.apply()
    }

    fun todayCount(ctx: Context): Int {
        val p = prefs(ctx)
        return if (p.getString(K_TODAY_DATE, "") == java.time.LocalDate.now().toString())
            p.getInt(K_TODAY_COUNT, 0) else 0
    }

    fun totalCount(ctx: Context): Int = prefs(ctx).getInt(K_TOTAL, 0)

    fun lastAt(ctx: Context): Long = prefs(ctx).getLong(K_LAST_AT, 0L)

    fun lastAmount(ctx: Context): Double =
        prefs(ctx).getString(K_LAST_AMOUNT, "")?.toDoubleOrNull() ?: 0.0

    fun lastChannel(ctx: Context): CaptureChannel =
        CaptureChannel.of(prefs(ctx).getString(K_LAST_CHANNEL, "") ?: "")

    fun lastAtLabel(ctx: Context): String {
        val at = lastAt(ctx)
        if (at <= 0L) return ""
        val d = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
        return d.format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"))
    }
}