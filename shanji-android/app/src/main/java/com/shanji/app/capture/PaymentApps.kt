package com.shanji.app.capture

/**
 * 包名 → 监听通道。
 *
 * 只做**白名单**匹配：没列出来的包名一律归 OTHER，由用户在设置页决定要不要听「其他 App」。
 * 为什么不按"通知里有金额就抓"来判定：外卖、电商、理财、甚至聊天里的报价都带金额，
 * 全抓的话一天能弹十几次假提示，用户三天就会把功能关掉。
 */
object PaymentApps {

    private val alipay = setOf(
        "com.eg.android.AlipayGphone"          // 支付宝
    )

    private val wechat = setOf(
        "com.tencent.mm"                       // 微信
    )

    private val bank = setOf(
        "com.icbc",                            // 工商银行
        "com.chinamworld.main",                // 中国银行
        "com.ccb.longjiLife",                  // 建设银行
        "cmb.pb",                               // 招商银行
        "com.cmbchina.ccd.pluto.cmbActivity",  // 掌上生活
        "com.android.bankabc",                 // 农业银行
        "com.bankcomm.Bankcomm",               // 交通银行
        "com.spdbccc.app",                     // 浦发银行
        "com.ecitic.bank.mobile",              // 中信银行
        "com.cmbc.cc.mbank",                   // 民生银行
        "com.pingan.paces.ccms",               // 平安口袋银行
        "com.unionpay"                          // 云闪付
    )

    fun channelOf(pkg: String): CaptureChannel = when (pkg) {
        in alipay -> CaptureChannel.ALIPAY
        in wechat -> CaptureChannel.WECHAT
        in bank -> CaptureChannel.BANK
        else -> CaptureChannel.OTHER
    }
}