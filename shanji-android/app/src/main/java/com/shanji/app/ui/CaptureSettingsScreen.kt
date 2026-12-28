package com.shanji.app.ui

import android.content.Context
import android.content.Intent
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.shanji.app.capture.CaptureCenter
import com.shanji.app.capture.CaptureChannel
import com.shanji.app.capture.CapturePrefs
import com.shanji.app.ui.common.IosAlert
import com.shanji.app.ui.common.IosBackTitle
import com.shanji.app.ui.common.IosDivider
import com.shanji.app.ui.common.IosGroup
import com.shanji.app.ui.common.IosRow
import com.shanji.app.ui.common.IosSectionHeader
import com.shanji.app.ui.common.IosSwitchRow
import java.util.Locale

/** 仅个人版提供支付识别。发送通知和通知使用权分别授权。 */
@Composable
fun CaptureSettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var rev by remember { mutableStateOf(0) }
    var showNotifGuide by rememberSaveable { mutableStateOf(false) }
    var pendingListener by rememberSaveable { mutableStateOf(false) }
    val prompts = rememberNotificationRequest("识别到付款时发送记账提示，点开后再确认金额。") { rev++ }
    fun listenerSettings() = openSettingsSafely(ctx, listOf(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)))
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (pendingListener) {
            pendingListener = false
            if (CapturePrefs.notificationAccess(ctx)) CapturePrefs.setEnabled(ctx, true)
        }
        rev++
    }
    val enabled = remember(rev) { CapturePrefs.enabled(ctx) }
    val notif = remember(rev) { CapturePrefs.notificationAccess(ctx) }
    val today = remember(rev) { CapturePrefs.todayCount(ctx) }
    val total = remember(rev) { CapturePrefs.totalCount(ctx) }
    val lastLabel = remember(rev) { CapturePrefs.lastAtLabel(ctx) }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
    ) {
        Box(Modifier.padding(horizontal = 8.dp)) {
            IosBackTitle("自动记账", onBack)
        }

        IosSectionHeader("识别与提醒")
        IosGroup {
            IosSwitchRow("自动记账", enabled) { on ->
                if (on) showNotifGuide = true else {
                    CapturePrefs.setEnabled(ctx, false)
                    rev++
                }
            }
            IosDivider()
            IosRow("通知使用权", value = if (notif) "已开启" else "未开启", chevron = true) {
                if (notif) listenerSettings() else showNotifGuide = true
            }
            IosDivider()
            IosRow("付款提醒", value = if (prompts.allowed) "已允许" else "未开启", chevron = true) {
                if (prompts.allowed) openNotificationSettings(ctx) else prompts.request()
            }
        }
        Note(when {
            !enabled && notif -> "已暂停识别。你可以点「通知使用权」撤销系统授权。"
            !notif -> "开启通知使用权后，闪记可从所选来源的通知提取付款信息。"
            !prompts.allowed -> "开启付款提醒后，识别到支付时会收到一条通知。"
            else -> "识别结果仅用于预填，确认后才会写入账本。"
        })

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
        Note("没有金额的通知无法识别。开启「其他 App」会扩大读取范围，也可能增加误报。")

        IosSectionHeader("提示")
        IosGroup {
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
        IosSectionHeader("系统设置")
        IosGroup {
            IosRow("应用详情", chevron = true) { openSettingsSafely(ctx, listOf(appDetails(ctx))) }
        }
        Note("若经常收不到提示，可在应用详情中检查通知和后台运行设置。")

        IosSectionHeader("测试")
        IosGroup {
            IosRow(
                "发一条测试提示",
                subtitle = "在本机模拟付款，不写入账本",
                chevron = true,
                onClick = test@{
                    if (!prompts.allowed) {
                        prompts.request()
                        return@test
                    }
                    val d = CaptureCenter.simulate(ctx)
                    rev++
                    val msg = if (d != null) {
                        "识别到 ¥" + String.format(Locale.CHINA, "%,.2f", d.amount)
                    } else "没认出金额（金额太小或关键词不全）"
                    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                }
            )
        }
        Note("测试会计入识别次数。")

        Spacer(Modifier.height(96.dp))
    }

    if (showNotifGuide) {
        IosAlert(
            title = "开启支付识别？",
            message = "系统授权后，闪记可以读取所有通知，可能包含聊天和验证码。闪记仅在本机解析所选来源，提取金额和商户，保存最近的金额、来源、时间和识别次数。你可随时关闭识别或撤销授权。",
            confirmText = if (notif) "开启" else "去设置",
            onConfirm = {
                showNotifGuide = false
                if (CapturePrefs.notificationAccess(ctx)) {
                    CapturePrefs.setEnabled(ctx, true)
                    rev++
                } else {
                    pendingListener = listenerSettings()
                }
            },
            onDismiss = { showNotifGuide = false }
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
