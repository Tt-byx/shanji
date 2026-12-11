package com.shanji.app.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.shanji.app.capture.CaptureCenter
import com.shanji.app.capture.CaptureChannel
import com.shanji.app.capture.CapturePrefs
import com.shanji.app.capture.CaptureService
import com.shanji.app.ui.common.IosAlert
import com.shanji.app.ui.common.IosBackTitle
import com.shanji.app.ui.common.IosDivider
import com.shanji.app.ui.common.IosGroup
import com.shanji.app.ui.common.IosRow
import com.shanji.app.ui.common.IosSectionHeader
import com.shanji.app.ui.common.IosSwitchRow
import com.shanji.app.ui.theme.Amber
import com.shanji.app.ui.theme.Green
import java.util.Locale

/**
 * v1.40 自动记账设置页（我的 → 自动记账；也是常驻通知的深链落地页）。
 *
 * 页面只做三件事：把三个系统权限摆到台面上（代码无法自授）、按来源分档开关、
 * 给 HyperOS 的保活入口。**不做"自动写入"**——识别结果一律只提示，用户点了才记账。
 */
@Composable
fun CaptureSettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    // 系统权限是在设置 App 里改的，回到本页必须重读；否则用户授权回来看到的还是"未开启"
    var rev by remember { mutableStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { rev++ }

    val enabled = remember(rev) { CapturePrefs.enabled(ctx) }
    val notif = remember(rev) { CapturePrefs.notificationAccess(ctx) }
    val overlay = remember(rev) { CapturePrefs.overlayGranted(ctx) }
    val battery = remember(rev) { CapturePrefs.batteryWhitelisted(ctx) }
    val card = remember(rev) { CapturePrefs.overlayCard(ctx) }
    val today = remember(rev) { CapturePrefs.todayCount(ctx) }
    val total = remember(rev) { CapturePrefs.totalCount(ctx) }
    val lastLabel = remember(rev) { CapturePrefs.lastAtLabel(ctx) }

    var showNotifGuide by remember { mutableStateOf(false) }
    var showOverlayGuide by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
    ) {
        Box(Modifier.padding(horizontal = 8.dp)) {
            IosBackTitle("自动记账", onBack)
        }

        IosSectionHeader("状态")
        IosGroup {
            IosSwitchRow("自动记账", enabled) { on ->
                CapturePrefs.setEnabled(ctx, on)
                if (on) {
                    CaptureService.ensureRunning(ctx)
                    if (!notif) showNotifGuide = true
                } else {
                    CaptureService.stop(ctx)
                }
                rev++
            }
            IosDivider()
            IosRow(
                "通知使用权",
                value = if (notif) "已开启" else "未开启",
                valueColor = if (notif) Green else Amber,
                chevron = true,
                onClick = { openSettingsSafely(ctx, listOf(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))) }
            )
            IosDivider()
            IosRow(
                "悬浮窗",
                value = if (overlay) "已开启" else "未开启",
                valueColor = if (overlay) Green else Amber,
                chevron = true,
                onClick = { requestOverlay(ctx) }
            )
            IosDivider()
            IosRow(
                "忽略电池优化",
                value = if (battery) "已加入" else "未加入",
                valueColor = if (battery) Green else Amber,
                chevron = true,
                onClick = { requestBatteryWhitelist(ctx) }
            )
        }
        Note("没有通知使用权就收不到任何付款通知；悬浮窗没开时改用通知提醒。两项都能随时关掉。")

        IosSectionHeader("监听来源")
        IosGroup {
            ChannelSwitch(ctx, CaptureChannel.ALIPAY, rev) { rev++ }
            IosDivider()
            ChannelSwitch(ctx, CaptureChannel.WECHAT, rev) { rev++ }
            IosDivider()
            ChannelSwitch(ctx, CaptureChannel.BANK, rev) { rev++ }
            IosDivider()
            ChannelSwitch(ctx, CaptureChannel.OTHER, rev) { rev++ }
        }
        Note("微信的付款凭证在聊天里，通知正文通常不带金额，这一档先留着等读屏通道；「其他 App」误报最多，建议先看几天再决定。")

        IosSectionHeader("提示方式")
        IosGroup {
            IosSwitchRow("悬浮卡", card && overlay) { on ->
                if (on && !overlay) showOverlayGuide = true
                else {
                    CapturePrefs.setOverlayCard(ctx, on)
                    rev++
                }
            }
            IosDivider()
            IosRow("今日识别", value = "$today 笔")
            IosDivider()
            IosRow("累计识别", value = if (total > 0) "$total 笔" else "—")
            if (lastLabel.isNotBlank()) {
                IosDivider()
                IosRow(
                    "最近一次",
                    value = "¥" + String.format(Locale.CHINA, "%,.2f", CapturePrefs.lastAmount(ctx)) +
                        " · " + CapturePrefs.lastChannel(ctx).label
                )
            }
        }

        IosSectionHeader("保活")
        IosGroup {
            IosRow("自启动", chevron = true, onClick = { openAutoStart(ctx) })
            IosDivider()
            IosRow("后台省电策略", chevron = true, onClick = { openPowerSave(ctx) })
            IosDivider()
            IosRow(
                "电池优化白名单",
                value = if (battery) "已加入" else "未加入",
                valueColor = if (battery) Green else Amber,
                chevron = true,
                onClick = { requestBatteryWhitelist(ctx) }
            )
        }
        Note("小米/红米（HyperOS）会主动清理后台：自启动、省电策略「无限制」、电池白名单任一没开，功能都会在几小时后静默失效。")

        IosSectionHeader("测试")
        IosGroup {
            IosRow(
                "发一条测试提示",
                subtitle = "造一条「¥xx.50 付款成功」的通知走同一条识别链路",
                chevron = true,
                onClick = {
                    val d = CaptureCenter.simulate(ctx)
                    rev++
                    val msg = if (d != null) {
                        "识别到 ¥" + String.format(Locale.CHINA, "%,.2f", d.amount)
                    } else "没认出金额（金额太小或关键词不全）"
                    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                }
            )
        }
        Note("只在本机解析通知里的金额与商户，不上传；识别结果只提示，不会自动记账。")

        Spacer(Modifier.height(96.dp))
    }

    if (showNotifGuide) {
        IosAlert(
            title = "需要通知使用权",
            message = "在「通知使用权」里勾选闪记，才能读到支付宝和银行的付款通知。",
            confirmText = "去设置",
            onConfirm = {
                showNotifGuide = false
                openSettingsSafely(ctx, listOf(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)))
            },
            onDismiss = { showNotifGuide = false }
        )
    }
    if (showOverlayGuide) {
        IosAlert(
            title = "需要悬浮窗权限",
            message = "开了才能把提示卡直接盖在付款页面上；不开也还有通知提醒。",
            confirmText = "去设置",
            onConfirm = {
                showOverlayGuide = false
                requestOverlay(ctx)
            },
            onDismiss = { showOverlayGuide = false }
        )
    }
}

@Composable
private fun ChannelSwitch(ctx: Context, ch: CaptureChannel, rev: Int, onChanged: () -> Unit) {
    val on = remember(rev, ch.key) { CapturePrefs.channelEnabled(ctx, ch) }
    IosSwitchRow(ch.label, on) { v ->
        CapturePrefs.setChannelEnabled(ctx, ch, v)
        onChanged()
    }
}

/** 分组下方的小字说明：13pt、二次色、左右 16（与 IosSectionHeader 同源） */
@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 7.dp, bottom = 4.dp)
    )
}

/* ---------------- 系统设置跳转（失败一律回落，不弹错误） ---------------- */

private fun openSettingsSafely(ctx: Context, candidates: List<Intent>) {
    for (i in candidates) {
        val ok = runCatching {
            ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
        if (ok) return
    }
    Toast.makeText(ctx, "这台机器没有对应的设置页", Toast.LENGTH_SHORT).show()
}

private fun appDetails(ctx: Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))

private fun requestOverlay(ctx: Context) {
    openSettingsSafely(
        ctx,
        listOf(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", ctx.packageName, null)),
            appDetails(ctx)
        )
    )
}

private fun requestBatteryWhitelist(ctx: Context) {
    openSettingsSafely(
        ctx,
        listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", ctx.packageName, null)),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            appDetails(ctx)
        )
    )
}

/** HyperOS 自启动管理（小米安全中心的隐藏 Activity，不存在时回落应用详情页） */
private fun openAutoStart(ctx: Context) {
    openSettingsSafely(
        ctx,
        listOf(
            Intent().setComponent(
                ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"
                )
            ),
            Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT),
            appDetails(ctx)
        )
    )
}

/** HyperOS 省电策略页（`powerkeeper` 的隐藏 Activity，同样带回落的兜底） */
private fun openPowerSave(ctx: Context) {
    openSettingsSafely(
        ctx,
        listOf(
            Intent().setComponent(
                ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")
            ).putExtra("package_name", ctx.packageName).putExtra("package_label", "闪记"),
            appDetails(ctx)
        )
    )
}