package com.shanji.app.capture

/**
 * 支付通知的**纯函数**解析（不碰 Android 类，方便单测）。
 *
 * 设计原则：宁可漏，不可错。
 * 自动记账最怕的不是"没提示"（用户还能手记），而是"金额解析错还写进账本"——
 * 那种错误要等月底对账才会被发现。所以这里设了三道闸：
 *  ① 必须出现付款类关键词（消费/支付/付款/扣款… ）或收款类关键词，且金额离它不远；
 *  ② 「余额/可用/额度/优惠/尾号」附近的数字直接扣分（这类数字长得最像金额）；
 *  ③ 最高分仍低于阈值就整条丢弃。
 */
object CaptureParse {

    /** 单笔上限：超过一百万的"消费"几乎都是余额或额度 */
    private const val MAX_AMOUNT = 1_000_000.0
    /** 最高分低于它就丢弃（见类注释第 ③ 条） */
    private const val MIN_SCORE = 2

    private val prefixRe = Regex(
        """(?:¥|￥|RMB|人民币)\s*(\d{1,7}(?:,\d{3})*(?:\.\d{1,2})?)""",
        RegexOption.IGNORE_CASE
    )
    private val suffixRe = Regex("""(\d{1,7}(?:,\d{3})*(?:\.\d{1,2})?)\s*(?:元|块钱?|RMB)""", RegexOption.IGNORE_CASE)

    private val payWords = listOf(
        "消费", "支付", "付款", "支出", "扣款", "扣费", "交易", "实付", "已付",
        "转出", "转账", "结账", "扫码", "买单", "付款成功"
    )
    private val incomeWords = listOf(
        "入账", "到账", "收入", "退款", "退回", "返现", "红包", "收款", "转入", "工资", "报销"
    )
    /** 出现在金额前面时要扣分的"伪金额上下文" */
    private val noiseBefore = listOf(
        "余额", "可用", "额度", "积分", "优惠", "立减", "剩下", "剩余", "手续费", "年费", "免息"
    )

    private val verification = Regex(
        """验证码|校验码|动态码|动态口令|一次性密码|verification code|one[- ]time code|\bOTP\b""", RegexOption.IGNORE_CASE
    )
    private val merchantRes = listOf(
        Regex("""(?:收款方|商户名称|商户|付款给|支付给|转账给|收款人|向)[:：\s]*([^\s,，。;；、|]{1,20})"""),
        Regex("""在([^\s,，。;；、|]{1,20}?)(?:消费|支付|付款|结账|买单)""")
    )
    private val cardTailRe = Regex("""尾号\s*(\d{4})""")

    /** 解析结果；hint 是内部打分（设置页排查时能看出为什么被拦下，不对外展示） */
    data class Result(val amount: Double, val type: String, val merchant: String, val score: Int)

    /**
     * 从一段通知/短信正文里取金额、方向、商户。
     * @param text 已是「标题 + 正文」拼接后的字符串
     * @return null = 认不出或不敢认
     */
    fun parse(text: String): Result? {
        val t = text.replace('．', '.').replace('\u00A0', ' ')
        if (t.isBlank() || verification.containsMatchIn(t)) return null
        // 品牌名里自带「支付」二字（支付宝/微信支付/云闪付），会把退款、到账误判成支出。
        // 用**等长**掩码替换而不是删掉，这样后面的候选下标仍然对得上原文。
        val masked = t.replace("支付宝", "某某某")
            .replace("微信支付", "某某某某")
            .replace("云闪付", "云某某")

        val candidates = ArrayList<Pair<Double, IntRange>>(4)
        for (m in prefixRe.findAll(t)) {
            // 千分位「1,088.00」要先去掉逗号，toDoubleOrNull 不认逗号
            val v = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: continue
            candidates += v to m.range
        }
        for (m in suffixRe.findAll(t)) {
            val v = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: continue
            candidates += v to m.range
        }
        if (candidates.isEmpty()) return null

        var best: Result? = null
        for ((value, range) in candidates) {
            if (value <= 0.0 || value > MAX_AMOUNT) continue
            val score = score(masked, range)
            if (best == null || score > best.score) {
                best = Result(
                    amount = tidy(value),
                    type = directionOf(masked),
                    merchant = merchantOf(t),
                    score = score
                )
            }
        }
        val r = best ?: return null
        return if (r.score < MIN_SCORE) null else r
    }

    /** 这条文本有没有"像个支付通知"的样子（用来在解析前快速挡掉聊天/广告通知） */
    fun looksLikePayment(text: String): Boolean =
        payWords.any { text.contains(it) } || incomeWords.any { text.contains(it) }

    private fun score(text: String, range: IntRange): Int {
        var s = 0
        val before = text.substring(maxOf(0, range.first - 12), range.first)
        val after = text.substring(minOf(text.length, range.last + 1), minOf(text.length, range.last + 5))
        if (noiseBefore.any { before.contains(it) }) s -= 6
        // 只在「数字紧跟尾号/卡号/订单号」时扣分（「尾号1234」本身不是金额）。
        // 原来只要窗口里出现过这三个词就扣，会把 12 个字之后的真实金额一起打成负分。
        val beforeTrim = before.trimEnd()
        if (beforeTrim.endsWith("尾号") || beforeTrim.endsWith("卡号") || beforeTrim.endsWith("订单号")) s -= 4
        if (after.startsWith("号")) s -= 4
        if (payWords.any { before.contains(it) || after.contains(it) }) s += 4
        if (incomeWords.any { before.contains(it) || after.contains(it) }) s += 3
        // 「¥88.00」这种带符号的写法，本身就是一个强信号
        if (range.first > 0 && (text[range.first - 1] == '¥' || text[range.first - 1] == '￥')) s += 2
        if (range.last + 1 < text.length && text[range.last + 1] == '元') s += 1
        return s
    }

    private fun directionOf(text: String): String {
        val income = incomeWords.any { text.contains(it) }
        val pay = payWords.any { text.contains(it) }
        return if (income && !pay) "income" else "expense"
    }

    private fun merchantOf(text: String): String {
        for (re in merchantRes) {
            val m = re.find(text) ?: continue
            val raw = m.groupValues[1].trim().trim('（', '）', '(', ')', '：', ':', '，', ',')
            // 必须像个人名/店名：2~20 字，且不含金额符号（「在¥28消费」这种会抓到噪音）
            if (raw.length in 2..20 && raw.none { it == '¥' || it == '￥' || it == '元' }) return raw
        }
        // 银行短信常常只有卡号可认：「尾号1234」
        cardTailRe.find(text)?.let { return "尾号${it.groupValues[1]}" }
        return ""
    }

    /** 金额去掉浮点误差（0.1+0.2 那类），保留两位 */
    private fun tidy(v: Double): Double = kotlin.math.round(v * 100.0) / 100.0
}