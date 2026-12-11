package com.shanji.app.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自动记账的解析单测。
 *
 * 这些用例就是"宁可漏不可错"的底线：金额错一位、把余额当消费、把聊天里的报价当付款，
 * 每一种都会让用户再也不相信这个功能。真实通知样本取自支付宝/招行/微信的常见格式。
 */
class CaptureParseTest {

    @Test
    fun alipay_paid_with_merchant() {
        val r = CaptureParse.parse("支付宝 你已成功付款 ¥28.50 元，收款方：试点咖啡")
        requireNotNull(r)
        assertEquals(28.50, r.amount, 0.001)
        assertEquals("expense", r.type)
        assertEquals("试点咖啡", r.merchant)
    }

    @Test
    fun bank_sms_picks_spend_not_balance() {
        val r = CaptureParse.parse("【招商银行】您尾号1234的储蓄卡12月11日20:30消费人民币88.00元，余额1,234.56元")
        requireNotNull(r)
        // 余额 1,234.56 是干扰项：金额必须是 88.00
        assertEquals(88.00, r.amount, 0.001)
        assertEquals("expense", r.type)
        assertEquals("尾号1234", r.merchant)
    }

    @Test
    fun thousand_separator_parsed() {
        val r = CaptureParse.parse("微信支付 消费 ¥1,088.00")
        requireNotNull(r)
        assertEquals(1088.00, r.amount, 0.001)
    }

    @Test
    fun refund_is_income() {
        val r = CaptureParse.parse("支付宝 退款到账 ¥30.00")
        requireNotNull(r)
        assertEquals("income", r.type)
    }

    @Test
    fun wechat_voucher_without_amount_is_ignored() {
        // 微信支付凭证的通知正文里没有金额 —— 这条必须认输，不能瞎猜
        assertNull(CaptureParse.parse("微信支付 微信支付凭证"))
    }

    @Test
    fun balance_only_is_ignored() {
        // 只有余额没有付款动作：不算支付
        assertTrue(!CaptureParse.looksLikePayment("您的账户余额 1,234.56 元"))
        assertNull(CaptureParse.parse("您的账户余额 1,234.56 元"))
    }

    @Test
    fun card_number_is_not_amount() {
        // 「尾号1234」不能被当成 1234 元
        val r = CaptureParse.parse("【工商银行】尾号1234的卡消费 15.00元")
        requireNotNull(r)
        assertEquals(15.00, r.amount, 0.001)
    }

    @Test
    fun random_chat_text_is_ignored() {
        assertNull(CaptureParse.parse("中午吃饭 AA 一下，一人 45 元"))
        assertNull(CaptureParse.parse("这个键盘 499 元包邮"))
    }
}