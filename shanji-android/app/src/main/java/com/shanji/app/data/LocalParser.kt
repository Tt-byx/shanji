package com.shanji.app.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 本地规则解析结果。[date]/[time] 为 null 表示"这句话没提"，与 AI 协议的"空串=没提"语义一致，
 * 调用方必须保留用户原来的时间，绝不能拿"现在"去顶（那会把账记到错日子）。
 */
data class LocalParseResult(
    val amount: Double,
    val type: String,
    val merchant: String,
    val category: String,
    val note: String = "",
    val date: LocalDate? = null,
    val time: LocalTime? = null
)

/**
 * 纯规则的一句话记账解析（v1.22 LocalParser）。
 *
 * 定位：**离线/断网/AI 额度超限时的兜底**，不是要替代 AI。
 * 覆盖调研里说的「午饭 15」这类高频短句 ≈80%：金额 + 品类词 + 商户短语 + 相对日期/时刻。
 * 原则与 AI 协议一致：
 * - 解析不出来就返回 null，绝不瞎猜一个金额；
 * - 没提日期/时间就返回 null，绝不默认"现在"；
 * - 分类只从 8 个支出 key / 7 个收入 key 里选，绝不自造分类。
 *
 * 不做的：中文数字金额（十五块/两百）、"满100减20"这类算式、方言。
 * 这些交给 AI；本地兜底宁可少认，也不认错。
 */
object LocalParser {

    private val INCOME_WORDS = listOf(
        "工资", "发薪", "薪水", "奖金", "年终奖", "兼职", "外快", "收到", "收入",
        "进账", "退款", "报销", "红包", "利息", "分红", "卖了"
    )

    /**
     * 分类关键词，按优先级从上到下匹配（先命中先得）。
     *
     * v1.39：去掉单字关键词「买 / 吃 / 喝」。它们排在 health、education 前面，
     * 于是「买药」被判成购物、「买书」被判成购物、「喝药」被判成餐饮——
     * 单字覆盖面太大，害处远大于好处（「咖啡」「食堂」「吃饭」这些双字词已经覆盖了真实表达）。
     */
    private val CATEGORY_WORDS: List<Pair<String, List<String>>> = listOf(
        "dining" to listOf(
            "早饭", "早餐", "午饭", "午餐", "晚饭", "晚餐", "夜宵", "宵夜", "外卖",
            "奶茶", "咖啡", "食堂", "餐厅", "吃饭", "吃面", "拌面", "大盘鸡", "盖浇饭", "米粉", "馄饨", "火锅", "烧烤", "零食"
        ),
        "transport" to listOf(
            "打车", "滴滴", "地铁", "公交", "高铁", "火车", "机票", "飞机", "加油", "油费",
            "停车", "单车", "共享", "网约车"
        ),
        "shopping" to listOf(
            "淘宝", "京东", "拼多多", "超市", "盒马", "便利店", "购物", "衣服", "鞋",
            "优衣库", "日用品", "化妆品"
        ),
        "entertainment" to listOf(
            "电影", "游戏", "会员", "视频", "音乐", "演唱会", "KTV", "ktv", "娱乐", "门票", "剧本杀"
        ),
        "daily" to listOf("房租", "租房", "水费", "电费", "燃气", "物业", "宽带", "话费", "家居", "维修"),
        "health" to listOf("医院", "看病", "挂号", "药", "体检", "牙", "诊所"),
        "education" to listOf("书", "课程", "学费", "培训", "文具", "考试", "资料")
    )

    private val INCOME_CATEGORY_WORDS: List<Pair<String, List<String>>> = listOf(
        "in_salary" to listOf("工资", "发薪", "薪水"),
        "in_bonus" to listOf("奖金", "年终奖"),
        "in_parttime" to listOf("兼职", "外快"),
        "in_reimburse" to listOf("报销", "退款"),
        "in_gift" to listOf("红包", "礼金", "转账收到"),
        "in_invest" to listOf("利息", "分红", "理财", "基金")
    )

    private val DATE_FULL = Regex("""(\d{4})[-/年](\d{1,2})[-/月](\d{1,2})[日号]?""")
    private val DATE_MD = Regex("""(\d{1,2})月(\d{1,2})[日号]""")
    private val TIME_HM = Regex("""(\d{1,2})[:：](\d{2})""")
    private val TIME_CN = Regex("""(\d{1,2})点(半|(\d{1,2})分?)?""")
    private val AMOUNT = Regex("""(?:[¥￥]\s*)?(\d+(?:\.\d{1,2})?)\s*(?:元|块钱|块)?""")
    private val WEEKDAY_CN = mapOf(
        "一" to DayOfWeek.MONDAY, "二" to DayOfWeek.TUESDAY, "三" to DayOfWeek.WEDNESDAY,
        "四" to DayOfWeek.THURSDAY, "五" to DayOfWeek.FRIDAY, "六" to DayOfWeek.SATURDAY,
        "日" to DayOfWeek.SUNDAY, "天" to DayOfWeek.SUNDAY
    )

    /**
     * 解析一句话。返回 null = 连金额都没解析出来，调用方应提示用户手填。
     *
     * @param now 当前时间（测试可注入固定值；生产不要传）
     */
    fun parse(raw: String, now: LocalDateTime = LocalDateTime.now()): LocalParseResult? {
        val text = normalize(raw)
        if (text.isBlank()) return null

        val date = parseDate(text, now.toLocalDate())
        val time = parseTime(text)

        // 把日期/时刻从文本里抠掉再找金额：否则「11月25号」「12:30」里的数字会被当成金额
        var amountSource = text
        listOf(DATE_FULL, DATE_MD, TIME_HM, TIME_CN).forEach { re ->
            amountSource = re.replace(amountSource, " ")
        }
        val candidates = AMOUNT.findAll(amountSource)
            .mapNotNull { it.groupValues[1].toDoubleOrNull() }
            .filter { it > 0.0 && it <= 1_000_000.0 }
            .toList()
        // 多个数字时取最大的：'买2杯咖啡30'→30，'3个人吃300'→300；
        // 比'取最后一个'稳，因为句尾常有'2次/3天'这种量词。
        val amount = candidates.maxOrNull() ?: return null

        val income = INCOME_WORDS.any { text.contains(it) }
        val type = if (income) "income" else "expense"
        val category = if (income) {
            INCOME_CATEGORY_WORDS.firstOrNull { (_, words) -> words.any { text.contains(it) } }?.first ?: "in_other"
        } else {
            CATEGORY_WORDS.firstOrNull { (_, words) -> words.any { text.contains(it) } }?.first ?: "other"
        }

        val merchant = extractMerchant(text, date, time, category)
        return LocalParseResult(
            amount = round2(amount),
            type = type,
            merchant = merchant,
            category = category,
            note = "",
            date = date,
            time = time
        )
    }

    private fun normalize(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s.trim()) {
            sb.append(
                when (c) {
                    in '０'..'９' -> '0' + (c - '０')
                    '：' -> ':'
                    '，', ',' -> continue   // 千分位逗号先删掉：'1,234.5' 原来被切成 1 和 234.5
                    '。', '、', '；' -> ' '
                    else -> c
                }
            )
        }
        return sb.toString().replace(Regex("""\s+"""), " ").trim()
    }

    private fun parseDate(text: String, today: LocalDate): LocalDate? {
        DATE_FULL.find(text)?.let { m ->
            return runCatching {
                LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            }.getOrNull()
        }
        DATE_MD.find(text)?.let { m ->
            val month = m.groupValues[1].toIntOrNull() ?: return@let
            val day = m.groupValues[2].toIntOrNull() ?: return@let
            // 取离今天最近的那一次。v1.39 之前只处理"未来 180 天以上"：
            // 12 月 20 日说「1月5号」会得到今年 1 月 5 日（过去 11 个半月），
            // 账单静默落进错误月份、月度统计全偏。
            // 口径：过去/未来两次里取更近的；一样近时偏向过去（记账多是补记）。
            val thisYear = runCatching { LocalDate.of(today.year, month, day) }.getOrNull() ?: return@let
            val prevYear = thisYear.minusYears(1)
            val nextYear = thisYear.plusYears(1)
            val past = if (thisYear.isAfter(today)) prevYear else thisYear
            val future = if (thisYear.isBefore(today)) nextYear else thisYear
            val backDays = java.time.temporal.ChronoUnit.DAYS.between(past, today)
            val aheadDays = java.time.temporal.ChronoUnit.DAYS.between(today, future)
            return if (aheadDays < backDays) future else past
        }
        return when {
            text.contains("大前天") -> today.minusDays(3)
            text.contains("前天") -> today.minusDays(2)
            text.contains("昨天") -> today.minusDays(1)
            text.contains("今天") || text.contains("今日") -> today
            Regex("""上周([一二三四五六日天])""").find(text)?.let { m ->
                val target = WEEKDAY_CN[m.groupValues[1]] ?: return@let null
                val lastWeek = today.minusWeeks(1)
                lastWeek.plusDays((target.value - lastWeek.dayOfWeek.value).toLong())
            } != null -> Regex("""上周([一二三四五六日天])""").find(text)!!.let { m ->
                val target = WEEKDAY_CN[m.groupValues[1]] ?: return null
                val lastWeek = today.minusWeeks(1)
                lastWeek.plusDays((target.value - lastWeek.dayOfWeek.value).toLong())
            }
            text.contains("上周") -> today.minusWeeks(1)
            else -> null
        }
    }

    private fun parseTime(text: String): LocalTime? {
        TIME_HM.find(text)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return@let
            val mi = m.groupValues[2].toIntOrNull() ?: return@let
            if (h in 0..23 && mi in 0..59) return LocalTime.of(h, mi)
        }
        TIME_CN.find(text)?.let { m ->
            var h = m.groupValues[1].toIntOrNull() ?: return@let
            val mi = when {
                m.groupValues[2] == "半" -> 30
                m.groupValues[3].isNotBlank() -> m.groupValues[3].toIntOrNull() ?: 0
                else -> 0
            }
            // 下午3点 / 晚上8点：12 小时制补 12
            val pm = text.contains("下午") || text.contains("傍晚") || text.contains("晚上") ||
                text.contains("夜里") || text.contains("深夜")
            if (pm && h in 1..11) h += 12
            if (text.contains("凌晨") && h == 12) h = 0
            if (h in 0..23 && mi in 0..59) return LocalTime.of(h, mi)
        }
        return when {
            text.contains("凌晨") -> LocalTime.of(1, 0)
            text.contains("早上") || text.contains("早晨") || text.contains("上午") -> LocalTime.of(9, 0)
            text.contains("中午") -> LocalTime.of(12, 0)
            text.contains("下午") -> LocalTime.of(15, 0)
            text.contains("傍晚") -> LocalTime.of(18, 0)
            text.contains("晚上") || text.contains("夜里") || text.contains("深夜") -> LocalTime.of(20, 0)
            else -> null
        }
    }

    private fun extractMerchant(
        text: String,
        date: LocalDate?,
        time: LocalTime?,
        category: String
    ): String {
        var s = text
        listOf(DATE_FULL, DATE_MD, TIME_HM, TIME_CN).forEach { s = it.replace(s, " ") }
        // 去掉金额本身（只去掉第一处最大金额所在的那段数字，避免把"2杯"之类当商户）
        val nums = AMOUNT.findAll(s).filter { it.groupValues[1].toDoubleOrNull()?.let { v -> v > 0 } == true }
            .toList()
        val maxMatch = nums.maxByOrNull { it.groupValues[1].toDoubleOrNull() ?: 0.0 }
        if (maxMatch != null) {
            s = s.removeRange(maxMatch.range.first, maxMatch.range.last + 1)
        }
        s = s.replace(Regex("""^(记一笔|记账|花了|花|付了|支付|买了|买|在|消费|支出)\s*"""), "")
        s = s.replace(Regex("""\s*(谢谢|一下|吧|呢|啊|呀)\s*$"""), "")
        s = s.replace(Regex("""[，。,.!！?？]"""), " ").replace(Regex("""\s+"""), " ").trim()
        // 只留前 20 字，避免把整句话当商户名
        val cut = s.take(20).trim()
        if (cut.isNotBlank()) return cut
        // 兜底：用分类名当商户（「午饭 15」→「餐饮」不如「午饭」，但比空着强）
        return Categories.of(category).label
    }
}
