package com.shanji.app.capture

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.shanji.app.MainActivity
import com.shanji.app.R
import java.util.Locale

/**
 * 支付提示：**系统横幅通知**（Android 的 heads-up），不画自家悬浮窗。
 *
 * 为什么改成通知而不是悬浮卡（v1.41）：
 *  ① 横幅由系统 SystemUI 绘制，样式与 QQ/微信/短信完全同源——HyperOS / MIUI / 其他 ROM
 *    各自的主题、圆角、动效都自动正确，手搓的浮层永远差一点；
 *  ② 不需要 `SYSTEM_ALERT_WINDOW`（少一个高敏权限），也不需要前台服务（少一条常驻通知，
 *    这正是用户明确不要的东西）；
 *  ③ 横幅本身能带动作按钮：`记一笔` / `忽略`，一点直达，交互并不比浮卡差。
 *
 * 代价（已写进 README 的已知边界）：提示落在通知栏里，系统横幅只亮几秒就收进通知栏，
 * 不会像浮卡那样一直盖在付款页面上；且首次弹横幅依赖用户没关掉本 App 的"悬浮通知"。
 */
object CaptureNotifier {

    const val CH_ALERT = "shanji_capture_alert"
    const val ID_ALERT = 7202
    private const val REQ_OPEN = 7302
    private const val REQ_IGNORE = 7303
    /** 提示在通知栏里最多留 5 分钟：自动过期的过期，免得一晚上攒一排 */
    private const val TTL_MS = 5 * 60_000L

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        // v1.40 的前台服务渠道留着会出现在「通知设置」里，升级上来的机器要顺手清掉
        runCatching { nm.deleteNotificationChannel("shanji_capture_service") }
        val existing = nm.getNotificationChannel(CH_ALERT)
        // Respect the user’s choice to silence or disable this channel.
        if (nm.getNotificationChannel(CH_ALERT) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERT, "支付提示", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "识别到付款后弹一条横幅问你要不要记账"
                // 不响铃：金额提示不该在办公室响；但必须留震动——
                // Android 认为"完全不发声也不震动"的通知不算中断，不会给横幅。
                setSound(null, null)
                enableVibration(true)
                setShowBadge(false)
            }
        )
    }

    /** 识别到一笔支付 → 弹横幅。点按或点「记一笔」都直达预填表单 */
    fun show(ctx: Context, d: CaptureDraft) {
        ensureChannel(ctx)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return

        val open = PendingIntent.getActivity(
            ctx, REQ_OPEN,
            Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                // nav 给 home：这次要的是"弹记账表单"，不是"跳设置页"
                putExtra("nav", "home")
                CaptureIntent.put(this, d)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val ignore = PendingIntent.getBroadcast(
            ctx, REQ_IGNORE,
            Intent(ctx, CaptureActionReceiver::class.java).apply {
                action = CaptureActionReceiver.ACTION_IGNORE_ALERT
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val amount = "¥" + String.format(Locale.CHINA, "%,.2f", d.amount)
        val who = if (d.merchant.isNotBlank()) d.merchant else "付款"
        val n = NotificationCompat.Builder(ctx, CH_ALERT)
            .setSmallIcon(R.drawable.ic_stat_shanji)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setContentTitle("要记这一笔吗？$amount")
            .setContentText("${d.channelLabel} · $who")
            .setStyle(NotificationCompat.BigTextStyle().bigText("${d.channelLabel} · $who · 点开直接填好表单"))
            .apply {
                if (com.shanji.app.AppLock.enabled(ctx)) {
                    setStyle(null)
                    setContentTitle("闪记 · 待确认")
                    setContentText("解锁查看付款提示")
                }
            }
            .setContentIntent(open)
            .addAction(0, "记一笔", open)
            .addAction(0, "忽略", ignore)
            .setAutoCancel(true)
            .setTimeoutAfter(TTL_MS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(ID_ALERT, n)
        }
    }

    fun cancelAlert(ctx: Context) {
        runCatching {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(ID_ALERT)
        }
    }
}

/** 横幅上「忽略」按钮：不打开 App 也能把这条提示清掉 */
class CaptureActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_IGNORE_ALERT) CaptureNotifier.cancelAlert(context.applicationContext)
    }

    companion object {
        const val ACTION_IGNORE_ALERT = "com.shanji.app.capture.IGNORE_ALERT"
    }
}