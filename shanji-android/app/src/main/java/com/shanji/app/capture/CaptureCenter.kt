package com.shanji.app.capture

import android.content.Context
import android.service.notification.StatusBarNotification

/**
 * 支付识别的唯一入口（通知监听服务与设置页「测试」共用一条链路）。
 *
 * 顺序：开关 → 权限 → 通道白名单 → 像不像支付 → 解析 → 去重 → 弹卡。
 * 任何一步不过就静默丢弃，**不写日志、不弹错**：自动记账的失败必须以"什么都不发生"的形式呈现，
 * 否则一次误报就足以让用户永久关掉这个功能。
 */
object CaptureCenter {
    private const val TAG = "SHANJI"

    /** 通知监听回调：只拿标题/正文，不读大图标、不读附件 */
    fun onNotification(ctx: Context, sbn: StatusBarNotification) {
        val app = ctx.applicationContext
        if (sbn.packageName == app.packageName) return // 自己的通知（含测试通道）不走这里
        // 先核对用户的开关与来源，未授权的通道连正文都不取。
        if (com.shanji.app.data.Ledgers.offline || !CapturePrefs.enabled(app) ||
            !CapturePrefs.channelEnabled(app, PaymentApps.channelOf(sbn.packageName)) ||
            !CapturePrefs.notificationAccess(app)) return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = buildString {
            append(extras.getCharSequence("android.text")?.toString().orEmpty())
            extras.getCharSequence("android.bigText")?.toString()?.let { if (!contains(it)) append(" ").append(it) }
        }
        runCatching { handle(app, sbn.packageName, title, text, sbn.postTime, fromTest = false) }
            .onFailure { android.util.Log.w(TAG, "支付识别失败：${it.javaClass.simpleName}") }
    }

    /**
     * 设置页「测试」：造一条假付款通知走同一条链路。
     * 走这条链路而不是直接弹卡，是为了让用户看到的就是真实识别的结果（含解析是否成功）。
     */
    fun simulate(ctx: Context): CaptureDraft? {
        val amount = (18..88).random() + 0.5
        val body = "你已成功付款 ¥$amount 元，收款方：试点咖啡"
        return runCatching {
            handle(
                ctx.applicationContext,
                "com.eg.android.AlipayGphone",
                "支付宝",
                body,
                System.currentTimeMillis(),
                fromTest = true
            )
        }.getOrNull()
    }

    private fun handle(
        ctx: Context,
        pkg: String,
        title: String,
        text: String,
        postedAt: Long,
        fromTest: Boolean
    ): CaptureDraft? {
        if (!fromTest) {
            if (!CapturePrefs.enabled(ctx)) return null.reject("总开关没开")
            if (!CapturePrefs.notificationAccess(ctx)) return null.reject("没有通知使用权")
        }
        val ch = PaymentApps.channelOf(pkg)
        if (!fromTest && !CapturePrefs.channelEnabled(ctx, ch)) return null.reject("通道「${ch.label}」已关")

        val body = (title + " " + text).replace(Regex("\\s+"), " ").trim()
        if (body.isBlank()) return null
        if (!CaptureParse.looksLikePayment(body)) return null.reject("不像支付通知")
        val r = CaptureParse.parse(body) ?: return null.reject("认不出金额")

        val now = System.currentTimeMillis()
        val cents = kotlin.math.round(r.amount * 100).toLong()
        if (!fromTest && CapturePrefs.seenRecently(ctx, cents, now)) return null.reject("与刚才那笔重复")

        CapturePrefs.markSeen(ctx, cents, now)

        val draft = CaptureDraft(
            amount = r.amount,
            type = r.type,
            merchant = r.merchant,
            channel = ch.key,
            // 用通知的发出时间而非"现在"：跨零点抢红包/付款时，预填的日期不能跑到第二天
            timeMs = if (postedAt > 0) postedAt else now
        )
        CapturePrefs.recordCapture(ctx, ch, r.amount, now)
        // v1.41：不再走前台服务 + 自绘浮层，直接发系统横幅通知（见 CaptureNotifier 顶部注释）
        CaptureNotifier.show(ctx, draft)
        return draft
    }

    /**
     * 只在 debug 日志里留一行"为什么跳过"。
     * 注意：只记原因，不记金额/商户/通知原文——那份原文可能带验证码，日志绝不能成为泄漏口。
     */
    private fun CaptureDraft?.reject(reason: String): CaptureDraft? {
        if (com.shanji.app.BuildConfig.DEBUG) android.util.Log.d(TAG, "跳过：$reason")
        return null
    }
}