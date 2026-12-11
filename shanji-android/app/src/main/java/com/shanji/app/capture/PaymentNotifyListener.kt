package com.shanji.app.capture

import android.content.ComponentName
import android.service.notification.NotificationListenerService

/**
 * 通知监听（自动记账的第一条通道）。
 *
 * 为什么先做这条：它由**系统绑定**，App 不需要保活也不会被省电策略掐掉；
 * 支付宝与银行 App 的付款通知里金额、商户都是明文，解析准确率最高。
 * 微信的通知里通常没有金额（只有"微信支付凭证"），这一条要等无障碍通道来补。
 *
 * 权限只能由用户在「设置 → 通知 → 通知使用权」里手动开，代码无法自授；
 * 被系统解绑时（onListenerDisconnected）主动请求重绑，否则用户会以为功能坏了。
 */
class PaymentNotifyListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        // v1.41：不再拉起前台服务。通知监听由系统绑定，进程活着就有回调；
        // 这里只补一次渠道创建，确保横幅通知的渠道在第一次识别前就存在。
        if (CapturePrefs.enabled(this)) CaptureNotifier.ensureChannel(this)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        runCatching {
            requestRebind(ComponentName(this, PaymentNotifyListener::class.java))
        }
    }

    override fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification?) {
        val s = sbn ?: return
        // 很多 App（含微信）一条通知会先 post 再 invalidate 重发同内容，这里交给 CaptureCenter 去重
        CaptureCenter.onNotification(this, s)
    }
}