package com.shanji.app.capture

import android.content.Intent

/**
 * 一次被识别到的支付。
 *
 * 只在**本机内存与进程间**流转：不入库、不上传、不写日志。原因见 CapturePrefs 顶部注释——
 * 通知正文可能带着验证码、卡号后四位这类东西，闪记的 AI 走的是服务端，这条数据不能过网。
 */
data class CaptureDraft(
    /** 金额（元，正数） */
    val amount: Double,
    /** expense / income */
    val type: String,
    /** 商户名；通知里没写就是空串（记账表单里由用户补） */
    val merchant: String,
    /** 来源通道 key：alipay / wechat / bank / other */
    val channel: String,
    /** 识别时刻（毫秒）——记账表单按它预填日期时间，不用"现在"，否则跨零点会记错天 */
    val timeMs: Long,
    /** 解析原文（仅本地，设置页排查用，不入库） */
    val raw: String = ""
) {
    val channelLabel: String get() = CaptureChannel.of(channel).label
}

/** 监听来源通道。除支付宝/微信外，银行卡（银行 App 推送）单列一档，其余归「其他」。 */
enum class CaptureChannel(val key: String, val label: String) {
    ALIPAY("alipay", "支付宝"),
    WECHAT("wechat", "微信"),
    BANK("bank", "银行卡"),
    OTHER("other", "其他 App");

    companion object {
        fun of(key: String): CaptureChannel = entries.firstOrNull { it.key == key } ?: OTHER
    }
}

/**
 * 跨进程协议：悬浮卡点击「记一笔」→ 拉起 MainActivity → 弹记账表单。
 *
 * 为什么不走 Activity 之间的直接回调：悬浮卡活在 Service 里（甚至 App 进程刚被拉起），
 * 两边没有共享内存，只能靠 Intent extra 传。extras 与 `nav` 深链并存，互不影响。
 */
object CaptureIntent {
    /** 深链协议值：打开「自动记账」设置页（点常驻通知用） */
    const val NAV_TARGET = "capture"

    private const val EXTRA_AMOUNT = "cap_amount"
    private const val EXTRA_TYPE = "cap_type"
    private const val EXTRA_MERCHANT = "cap_merchant"
    private const val EXTRA_CHANNEL = "cap_channel"
    private const val EXTRA_TIME = "cap_time"
    private const val EXTRA_RAW = "cap_raw"

    fun put(intent: Intent, d: CaptureDraft): Intent = intent.apply {
        putExtra(EXTRA_AMOUNT, d.amount)
        putExtra(EXTRA_TYPE, d.type)
        putExtra(EXTRA_MERCHANT, d.merchant)
        putExtra(EXTRA_CHANNEL, d.channel)
        putExtra(EXTRA_TIME, d.timeMs)
        putExtra(EXTRA_RAW, d.raw)
    }

    /** 读不到金额（<=0）一律当"没有识别结果"，返回 null，不弹表单 */
    fun read(intent: Intent?): CaptureDraft? {
        val i = intent ?: return null
        val amount = i.getDoubleExtra(EXTRA_AMOUNT, 0.0)
        if (amount <= 0.0) return null
        return CaptureDraft(
            amount = amount,
            type = i.getStringExtra(EXTRA_TYPE) ?: "expense",
            merchant = i.getStringExtra(EXTRA_MERCHANT) ?: "",
            channel = i.getStringExtra(EXTRA_CHANNEL) ?: CaptureChannel.OTHER.key,
            timeMs = i.getLongExtra(EXTRA_TIME, System.currentTimeMillis()),
            raw = i.getStringExtra(EXTRA_RAW) ?: ""
        )
    }
}