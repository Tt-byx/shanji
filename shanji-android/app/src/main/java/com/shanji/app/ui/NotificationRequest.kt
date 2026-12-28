package com.shanji.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.shanji.app.data.PrivacyChoice
import com.shanji.app.ui.common.IosAlert

internal class NotificationRequest(val allowed: Boolean, val request: () -> Unit)

/** 只在用户开启相应功能时申请系统通知权限。拒绝后可主动进入设置，其他入口不重复弹系统框。 */
@Composable
internal fun rememberNotificationRequest(purpose: String, onGranted: () -> Unit): NotificationRequest {
    val ctx = LocalContext.current
    val granted by rememberUpdatedState(onGranted)
    val flags = remember(ctx) { ctx.getSharedPreferences("shanji_flags", Context.MODE_PRIVATE) }
    fun canNotify() = PrivacyChoice.optional(ctx) && NotificationManagerCompat.from(ctx).areNotificationsEnabled()
    var allowed by remember { mutableStateOf(canNotify()) }
    var explain by rememberSaveable { mutableStateOf(false) }
    var waitingForSettings by rememberSaveable { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        allowed = canNotify()
        if (waitingForSettings) {
            waitingForSettings = false
            if (allowed) granted()
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        allowed = ok && canNotify()
        if (allowed) granted() else Toast.makeText(ctx, "通知未开启，仍可正常记账", Toast.LENGTH_SHORT).show()
    }
    if (explain) {
        val askSystem = Build.VERSION.SDK_INT >= 33 && !flags.getBoolean("notif_asked", false)
        IosAlert(
            title = "允许闪记发送通知？",
            message = purpose + "不开启也能正常记账。",
            confirmText = if (askSystem) "继续" else "去设置",
            onConfirm = {
                explain = false
                if (PrivacyChoice.optional(ctx)) {
                    if (askSystem && Build.VERSION.SDK_INT >= 33) {
                        flags.edit().putBoolean("notif_asked", true).apply()
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        waitingForSettings = openNotificationSettings(ctx)
                    }
                }
            },
            onDismiss = { explain = false }
        )
    }
    return NotificationRequest(allowed) {
        when {
            !PrivacyChoice.optional(ctx) -> Toast.makeText(ctx,
                "请先在隐私与服务中同意隐私政策", Toast.LENGTH_LONG).show()
            canNotify() -> { allowed = true; granted() }
            else -> explain = true
        }
    }
}

internal fun appDetails(ctx: Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))

internal fun openNotificationSettings(ctx: Context): Boolean = openSettingsSafely(ctx,
    listOf(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName),
        appDetails(ctx)
    )
)

internal fun openSettingsSafely(ctx: Context, candidates: List<Intent>): Boolean {
    for (intent in candidates) {
        if (runCatching { ctx.startActivity(intent) }.isSuccess) return true
    }
    Toast.makeText(ctx, "这台设备没有对应的设置页", Toast.LENGTH_SHORT).show()
    return false
}
