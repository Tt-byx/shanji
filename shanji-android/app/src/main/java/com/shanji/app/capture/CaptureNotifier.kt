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
 * 自动记账的两类通知：
 *  - 常驻通知（IMPORTANCE_MIN，静默）：前台服务必须有它，点开 → 设置页；
 *  - 提示通知（IMPORTANCE_HIGH）：悬浮卡权限没给时兜底用，点开 → 预填表单。
 */
object CaptureNotifier {

    const val CH_SERVICE = "shanji_capture_service"
    const val CH_ALERT = "shanji_capture_alert"
    const val ID_SERVICE = 7201
    private const val ID_ALERT = 7202
    private const val REQ_SERVICE = 7301
    private const val REQ_ALERT = 7302
    private const val REQ_IGNORE = 7303

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CH_SERVICE) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CH_SERVICE, "自动记账常驻", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "监听支付通知需要的常驻提示，常驻不等于打扰"
                    setShowBadge(false)
                }
            )
        }
        if (nm.getNotificationChannel(CH_ALERT) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CH_ALERT, "支付提示", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "识别到付款后问你要不要记账"
                }
            )
        }
    }

    /** 常驻通知（前台服务用） */
    fun service(ctx: Context): android.app.Notification {
        val pi = PendingIntent.getActivity(
            ctx, REQ_SERVICE,
            Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("nav", CaptureIntent.NAV_TARGET)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(ctx, CH_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_shanji)
            .setContentTitle("自动记账已开启")
            .setContentText("识别到大额付款后会提醒你确认")
            .setContentIntent(pi)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    /** 悬浮卡不可用（没给悬浮窗权限或用户关掉了卡）时的兜底 */
    fun alert(ctx: Context, d: CaptureDraft) {
        ensureChannels(ctx)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return

        val open = PendingIntent.getActivity(
            ctx, REQ_ALERT,
            Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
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
        val n = NotificationCompat.Builder(ctx, CH_ALERT)
            .setSmallIcon(R.drawable.ic_stat_shanji)
            .setContentTitle("要记这一笔吗？$amount")
            .setContentText("${d.channelLabel} · 点开直接填好表单")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(0, "忽略", ignore)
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

/** 通知上的「忽略」按钮（前台服务没在跑也能工作，所以放在独立的静态接收器里） */
class CaptureActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_IGNORE_ALERT) CaptureNotifier.cancelAlert(context.applicationContext)
    }

    companion object {
        const val ACTION_IGNORE_ALERT = "com.shanji.app.capture.IGNORE_ALERT"
    }
}