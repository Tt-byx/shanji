package com.shanji.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/* JSON v4 备份包含动态卡片与消费手记，兼容旧版。CSV 只处理交易。 */
object BackupManager {

    // Document providers may not report a length. Bound the bytes actually read.
    internal const val MAX_BYTES = 16 * 1024 * 1024
    class SizeLimit : java.io.IOException("文件超过 16 MB，请缩小后重试")

    internal fun readBounded(input: java.io.InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size() + n > limit) throw SizeLimit()
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    internal fun readDocument(input: java.io.InputStream, csv: Boolean = false): String {
        val bytes = readBounded(input, MAX_BYTES)
        fun decode(charset: java.nio.charset.Charset) =
            charset.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        return try { decode(Charsets.UTF_8) } catch (ex: java.nio.charset.CharacterCodingException) {
            if (!csv) throw ex
            decode(charset("GB18030"))
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val timeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    /** personal == null 表示旧版备份。与用户有意备份的空手记区分开。 */
    data class BackupData(
        val txs: List<Tx>,
        val accounts: List<Account> = emptyList(),
        val budgets: List<Budget> = emptyList(),
        val fixeds: List<Recurring> = emptyList(),
        val personal: PersonalBook? = null,
        // 仅本机回退快照使用，绝不写入可导出的备份。
        internal val snapshotScope: String? = null,
        val version: Int = 2,
        internal val snapshotLedger: String? = null
    )

    /** v2 起使用对象格式。导出的 v4 包含逻辑内容，无需设备上的同步状态或登录凭据。 */
    @Serializable
    data class BackupV2(
        val version: Int = 2,
        val txs: List<Tx> = emptyList(),
        val accounts: List<Account> = emptyList(),
        val budgets: List<Budget> = emptyList(),
        val fixeds: List<Recurring> = emptyList(),
        val personal: PersonalBook? = null
    )

    /**
     * 解析备份 JSON，格式非法抛异常。
     * 兼容旧格式：v1 是纯账单数组（以 '[' 开头），v2 是带 version 的对象——按首字符分流。
     */
    fun parseJson(text: String): BackupData {
        val t = text.removePrefix("\uFEFF").trim()
        val data = if (t.startsWith("[")) {
            BackupData(txs = json.decodeFromString<List<Tx>>(t), version = 1)
        } else {
            val fields = json.parseToJsonElement(t) as kotlinx.serialization.json.JsonObject
            require("txs" in fields)
            val file = json.decodeFromString<BackupV2>(t)
            require((file.version == 2 && file.personal == null) ||
                (file.version in 3..4 && file.personal != null))
            BackupData(file.txs, file.accounts, file.budgets, file.fixeds, file.personal, version = file.version)
        }
        return validate(data)
    }

    internal fun validate(data: BackupData): BackupData {
        fun unique(ids: List<String>) = ids.none { it.isBlank() } && ids.distinct().size == ids.size
        require(unique(data.txs.map { it.id }) && unique(data.accounts.map { it.id }))
        require(unique(data.fixeds.map { it.id }))
        require(unique(data.budgets.map { if (it.scope == "total") "total" else "cat_" + it.category }))
        require(data.accounts.count { it.isDefault } <= 1 && data.accounts.all { it.initialBalance.isFinite() })
        require(data.budgets.all { it.scope in setOf("total", "category") && it.amount.isFinite() && it.amount >= 0 })
        require(data.fixeds.all { it.dayOfMonth in 1..31 && it.amount.isFinite() && it.amount > 0 })
        require(data.txs.all {
            it.type in setOf("expense", "income", "adjust", "transfer") &&
                it.amount.isFinite() && (it.amount > 0 || it.type == "adjust") &&
                it.fee.isFinite() && it.fee >= 0
        })
        data.personal?.let { book ->
            book.validateForImport()
            val expenses = data.txs.filter { it.type == "expense" }.mapTo(hashSetOf()) { it.id }
            require(book.notes.keys.all { id -> id in expenses || book.wishes.any { it.id == id } })
            require(expenses.containsAll(book.ratings.keys) && expenses.containsAll(book.possessions))
        }
        return data
    }

    /** CSV 导出：utf-8-sig（BOM）由调用方写入，保证 Excel 中文不乱码 */
    fun toCsv(txs: List<Tx>): String {
        val sb = StringBuilder()
        // 旧 8 列的顺序与表头不动（老用户手工编辑过的列位不能变），新 4 列追加在尾部（A3 + A9）
        sb.appendLine("ID,类型,金额,商户,分类,备注,时间,来源,type,account_id,to_account_id,fee")
        for (t in txs) {
            sb.appendLine(
                listOf(
                    t.id,
                    // 转账/对账不再写成「支出」——写「转账」「对账」至少不误导人；
                    // round-trip 由尾部 type 列保证（人看的那列只是展示）
                    when (t.type) {
                        "income" -> "收入"
                        "transfer" -> "转账"
                        "adjust" -> "对账"
                        else -> "支出"
                    },
                    t.amount.toString(),
                    esc(t.merchant),
                    Categories.of(t.category).label,
                    esc(t.note),
                    timeFmt.format(Instant.ofEpochMilli(t.ts).atZone(ZoneId.systemDefault())),
                    if (t.source == "share") "分享" else if (t.source == "recurring") "周期" else "手动",
                    t.type,          // 原样导出 expense/income/transfer/adjust，导入优先认它
                    t.accountId,
                    t.toAccountId,
                    // A9：手续费必须导出，否则 CSV 往返一圈转账手续费变 0，账户余额凭空多出一笔
                    t.fee.toString()
                ).joinToString(",")
            )
        }
        return sb.toString()
    }

    /**
     * CSV 解析结果：total=数据行数，txs=成功行，failed=失败样例「第N行：原因」（最多 5 条）。
     * unknownAccountRows：account_id 指向本机不存在的账户、已归到"未指定"的行数——
     * 导入成功但归属不确定，必须让用户知道有几行（跨设备导入很常见）。
     */
    data class CsvParseResult(
        val txs: List<Tx>,
        val total: Int,
        val failed: List<String>,
        val unknownAccountRows: Int = 0
    ) {
        val failedCount: Int get() = total - txs.size
    }

    /** 表头无法识别时抛出，message 直接给用户看 */
    class CsvFormatException(message: String) : Exception(message)

    private val timeParsers = listOf(
        "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd",
        "yyyy/MM/dd HH:mm:ss", "yyyy/MM/dd HH:mm", "yyyy/MM/dd"
    ).map { DateTimeFormatter.ofPattern(it) }

    /**
     * CSV 导入：按表头名映射列（支持闪记自家 / 支付宝 / 微信账单），
     * 金额/时间解析失败的行计入 failed 并给原因，不再静默丢弃。
     * 表头不认识时抛 CsvFormatException（message 含实测表头与支持范围提示）。
     *
     * @param knownAccountIds 本机现存账户 id 集合。传空集合 = 不校验（默认，保持旧行为，兼容现有调用方）。
     *        传了集合就校验 account_id / to_account_id：指向本机没有的账户时归到 "未指定" 并计数，
     *        不再静默兜底成「现金」——跨设备导入（A 设备导出的表格在 B 设备导入）几乎必然会带上
     *        B 设备没有的账户 id，闷声算到现金头上等于账目悄悄错位。
     */
    fun parseCsv(text: String, knownAccountIds: Set<String> = emptySet()): CsvParseResult {
        val rows = splitCsv(text.removePrefix("\uFEFF"))
        if (rows.isEmpty()) return CsvParseResult(emptyList(), 0, emptyList())
        // 微信与支付宝导出的 CSV 常在列名之前附带说明或汇总，不把这些行当作交易。
        val headerIndex = rows.take(80).indexOfFirst { row ->
            row.size >= 3 && row.any { it.contains("金额") || it.trim().equals("amount", true) } &&
                row.any { it.contains("时间") || it.contains("日期") || it.trim().equals("time", true) }
        }.coerceAtLeast(0)
        val header = rows[headerIndex].map { it.trim() }
        val col = resolveColumns(header)   // null：不像表头行 → 按自家固定列序兜底
        val dataRows = if (col != null) rows.drop(headerIndex + 1) else rows
        if (dataRows.isEmpty()) return CsvParseResult(emptyList(), 0, emptyList())

        // A19：导出时收入账单的分类是收入分类集里的中文标签（工资/报销…），导入必须认回来，
        // 否则 CSV 往返一圈收入分类全塌成「其他」
        val catByKey = (Categories.all + Categories.income).associateBy({ it.label }, { it.key })
        val txs = mutableListOf<Tx>()
        val failed = mutableListOf<String>()
        // D9：同文件内 fp 指纹出现次数——同秒同商户同金额的两笔真实交易要各占一个 id
        val fpSeen = mutableMapOf<String, Int>()
        var unknownAccountRows = 0
        dataRows.forEachIndexed { i, cols ->
            val lineNo = i + (if (col != null) headerIndex + 2 else 1)
            val reason = parseRow(cols, col, catByKey, txs, fpSeen, knownAccountIds) {
                unknownAccountRows++
            }
            if (reason != null && failed.size < 5) failed.add("第${lineNo}行：$reason")
        }
        return CsvParseResult(txs, dataRows.size, failed, unknownAccountRows)
    }

    /**
     * 按表头名找必需列；完全不认识表头时抛 CsvFormatException；
     * 表头缺失但数据像自家格式（>=7 列）时返回 null 走固定列序兜底。
     * 模糊（contains）匹配只给时间/金额用——ID/收支等必须精确命中，
     * 否则「商品ID」会被当成交易 ID、「收/付款方式」被当成收支列。
     */
    private fun resolveColumns(header: List<String>): Map<String, Int>? {
        fun find(fuzzy: Boolean, vararg names: String): Int? {
            for (n in names) {
                header.indexOfFirst { it.equals(n, ignoreCase = true) }.let { if (it >= 0) return it }
            }
            if (fuzzy) {
                for (n in names) {
                    header.indexOfFirst { it.contains(n, ignoreCase = true) }.let { if (it >= 0) return it }
                }
            }
            return null
        }
        val looksLikeHeader = header.any {
            it.contains("金额") || it.equals("amount", true) || it.contains("时间") || it.contains("日期")
        }
        if (!looksLikeHeader) return null
        val time = find(fuzzy = true, "交易时间", "时间", "交易日期", "日期", "date", "time")
        val amount = find(fuzzy = true, "金额(元)", "金额", "交易金额", "amount")
        if (time == null || amount == null) {
            val preview = header.take(6).joinToString(",")
            throw CsvFormatException(
                "这个 CSV 的表头是「${preview}」，闪记目前支持支付宝/微信账单导出，或闪记自己导出的表格"
            )
        }
        return mapOf(
            "time" to time,
            "amount" to amount,
            "id" to (find(fuzzy = false, "ID", "交易订单号", "交易单号", "订单号") ?: -1),
            "type" to (find(fuzzy = false, "收/支", "收支", "收入/支出", "交易方向", "类型") ?: -1),
            "merchant" to (find(fuzzy = false, "交易对方", "商户", "交易方", "商家", "merchant") ?: -1),
            "category" to (find(fuzzy = false, "交易分类", "交易类型", "分类") ?: -1),
            "note" to (find(fuzzy = false, "商品说明", "商品", "备注", "note") ?: -1),
            "source" to (find(fuzzy = false, "来源") ?: -1),
            "status" to (find(fuzzy = false, "交易状态", "当前状态", "状态") ?: -1),
            // A3：闪记自家新表头尾部 4 列（老 CSV 没有 → -1 → 走旧逻辑，向后兼容）
            // 注意 rawType 必须精确匹配英文 "type"，不能被中文「类型」列抢走
            "rawType" to (find(fuzzy = false, "type") ?: -1),
            "accountId" to (find(fuzzy = false, "account_id") ?: -1),
            "toAccountId" to (find(fuzzy = false, "to_account_id") ?: -1),
            // A9：手续费列（老 CSV 没有 → -1 → fee=0，不改变旧行为）
            "fee" to (find(fuzzy = false, "fee") ?: -1)
        )
    }

    /**
     * 解析单行成功返回 null 并加入 txs；失败返回原因（计入失败计数）。
     * onUnknownAccount：该行的账户列指向本机不存在的账户时回调一次（由集计方计数），
     * 用回调而不是返回值是为了不改动"成功/失败"这层错误语义——账户对不上不算失败行。
     */
    private fun parseRow(
        cols: List<String>,
        col: Map<String, Int>?,
        catByKey: Map<String, String>,
        txs: MutableList<Tx>,
        fpSeen: MutableMap<String, Int>,
        knownAccountIds: Set<String>,
        onUnknownAccount: () -> Unit
    ): String? {
        fun cell(key: String): String =
            (col?.get(key)?.takeIf { it in cols.indices } ?: -1).let { if (it >= 0) cols[it].trim() else "" }

        // 未完成交易（微信「当前状态」/支付宝「交易状态」）
        val status = cell("status")
        if (status.contains("关闭") || status.contains("失败")) return "交易未完成"

        val amountRaw = if (col != null) cell("amount")
        else cols.getOrNull(2)?.trim() ?: ""
        val amount = amountRaw.replace("[¥￥,\\s]".toRegex(), "").toDoubleOrNull()
            ?: return "金额无法识别（$amountRaw）"
        if (!amount.isFinite() || kotlin.math.abs(amount) > 1_000_000) return "金额超出范围（$amountRaw）"

        // 收/支：支付宝「不计收支」（转账/余额变动）跳过；认不出时按金额正负判断
        val typeRaw = if (col != null) cell("type") else cols.getOrNull(1)?.trim() ?: ""
        // A3：闪记自家新表头带原始 type 列（expense/income/transfer/adjust）→ 优先用它，
        // 转账行才能原样导回、不再被当成支出；老 CSV 没有该列（rawType=""）走下面的旧逻辑。
        // adjust（对账差额）必须一起认：不认的话它会被当成支出重新入库，
        // "只补差、不进收支统计"的对账账单会在 CSV 往返里变成一笔真实消费（A5）。
        val rawType = cell("rawType").trim().lowercase()
        val type = when {
            rawType == "expense" || rawType == "income" || rawType == "transfer" || rawType == "adjust" -> rawType
            else -> {
                if (typeRaw.contains("不计收支") || typeRaw.contains("转账")) return "不计收支/转账"
                // 负数金额 = 退款/转入 → 记收入，不丢行（不因「金额<=0」整行丢弃）
                when {
                    amount < 0 -> "income"
                    typeRaw.contains("收入") -> "income"
                    else -> "expense"
                }
            }
        }

        if (type != "adjust" && round2(kotlin.math.abs(amount)) <= 0.0) return "金额不足一分"
        val feeText = cell("fee").replace("[¥￥,\\s]".toRegex(), "")
        val fee = if (feeText.isBlank()) 0.0 else feeText.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it in 0.0..1_000_000.0 }?.let(::round2)
            ?: return "手续费无效"

        val timeRaw = if (col != null) cell("time") else cols.getOrNull(6)?.trim() ?: ""
        val ts = timeParsers.firstNotNullOfOrNull { p ->
            runCatching {
                java.time.LocalDateTime.parse(timeRaw, p)
                    .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }.getOrNull()
        } ?: return "时间无法识别（$timeRaw）"

        val merchantRaw = if (col != null) cell("merchant") else cols.getOrNull(3)?.trim() ?: ""
        val note = if (col != null) cell("note") else cols.getOrNull(5)?.trim() ?: ""
        val merchant = merchantRaw.ifBlank { note.ifBlank { "未知商户" } }
        val catLabel = if (col != null) cell("category") else cols.getOrNull(4)?.trim() ?: ""
        // 三级瀑布：① 账单自带分类列（支付宝）→ ② 商户名/商品名词（微信没有分类列）
        // → ③ 平台词（先扫商品名词的品类词，认不出才回退平台默认）→ 其他（D7）。
        // 商户名是平台词时跳过其关键词级（「美团-药房」里的「外卖」不能抢在商品名「阿莫西林」前面）
        val plat = platformCategory(merchant)
        // 注意：if 不能直接嵌进 Elvis 链（else 分支会吞掉后续 ?:），先落到局部变量
        val merchantCat = if (plat == null) keywordCategory(merchant) else null
        val guessedCategory = catByKey[catLabel]
            ?: (Categories.all + Categories.income).firstOrNull { it.key == catLabel }?.key
            ?: keywordCategory(catLabel)
            ?: merchantCat
            ?: keywordCategory(note)
            ?: plat
            ?: "other"
        // A19：分类集与账单类型必须对齐——收入行不能挂在「餐饮」这种支出分类上，
        // 否则收入统计里会冒出支出分类（alignCategoryToType 把不匹配的收口到 in_other/other）
        val category = alignCategoryToType(type, guessedCategory)
        // ID：有订单号列用它（重导入可去重）；没有则用 商户+金额+时间 指纹，
        // 否则每次导入都是随机 UUID → 重复导入会重复记账
        val idRaw = if (col != null) cell("id") else cols.getOrNull(0)?.trim() ?: ""
        val id = idRaw.ifBlank {
            // D9：同文件内同指纹的第 2 笔缀 -2 消歧，避免同秒拆单被去重吃掉
            val fp = fingerprint("$merchant|${round2(kotlin.math.abs(amount))}|$ts")
            val n = fpSeen.merge(fp, 1, Int::plus) ?: 1
            if (n == 1) "fp_$fp" else "fp_$fp-$n"
        }
        val source = when (if (col != null) cell("source") else cols.getOrNull(7)?.trim() ?: "") {
            "分享" -> "share"
            "周期" -> "recurring"
            else -> "manual"
        }
        // A3：账户列（老 CSV 没有 → 空 → 兜底现金，与旧版行为一致；转账行靠它保留转入转出账户）
        // 账户校验（v1.21）：knownAccountIds 为空 = 调用方没给账户表 → 不校验（旧行为）；
        // 给了就逐列校验——本机没有的账户归到 ""（未指定），并回调计数，由导入确认页提示用户。
        // 注意"空"和"指向不存在的账户"是两回事：空是"这份表格本来就没写账户"（兜底现金），
        // 指向不存在的账户是"写了但本机没有"（归未指定 + 计数），不能混成一种处理。
        val rawAccountId = cell("accountId").trim()
        val rawToAccountId = cell("toAccountId").trim()
        val accountKnown = rawAccountId.isBlank() || knownAccountIds.isEmpty() || rawAccountId in knownAccountIds
        val toAccountKnown = rawToAccountId.isBlank() || knownAccountIds.isEmpty() || rawToAccountId in knownAccountIds
        if (!accountKnown || !toAccountKnown) onUnknownAccount()
        val accountId = when {
            rawAccountId.isBlank() ->
                // 没写账户（支付宝/微信账单都没有账户列）：沿用旧行为兜底现金；
                // 但本机连「现金」账户都删了的话，别再硬塞一个不存在的 id，直接归「未指定」
                if (knownAccountIds.isEmpty() || "acc_cash" in knownAccountIds) "acc_cash" else ""
            accountKnown -> rawAccountId           // 本机有此账户 → 原样
            else -> ""                             // 本机没有 → 未指定，交给 UI 展示，不冒充现金
        }
        val toAccountId = if (toAccountKnown) rawToAccountId else ""
        // 对账账单（adjust）的金额是带符号差额，必须保留正负；其余类型沿用"金额恒为正"的约定
        val finalAmount =
            if (type == "adjust") round2(amount) else round2(kotlin.math.abs(amount))
        txs.add(
            Tx(
                id, type, finalAmount, merchant, category, note, ts, source,
                accountId = accountId, toAccountId = toAccountId, fee = fee
            )
        )
        return null
    }

    /** MD5 前 6 字节：无稳定 ID 时的确定性指纹（同商户同额同分钟 → 同 ID，重导入自动去重） */
    private fun fingerprint(s: String): String =
        java.security.MessageDigest.getInstance("MD5")
            .digest(s.toByteArray()).take(6)
            .joinToString("") { "%02x".format(it) }

    /**
     * 关键词分类瀑布（2.3 修法）：微信账单没有消费分类列，「交易类型」是支付类别，
     * 只能靠商户名/商品名兜底。返回 null 表示认不出，交给下一级。
     * D7：平台词（美团/饿了么/淘宝/抖音…）不在这里——平台名不表达品类，
     * 「美团买药」会被误判成餐饮、「抖音购物」误判成娱乐，改由 platformCategory 第 3 级处理。
     */
    private fun keywordCategory(s: String): String? = when {
        s.isBlank() -> null
        listOf(
            "餐饮", "美食", "外卖", "咖啡", "奶茶", "餐厅", "快餐", "火锅", "茶饮",
            "星巴克", "瑞幸", "麦当劳", "肯德基", "海底捞", "喜茶", "蜜雪", "沪上阿姨",
            "华莱士", "老乡鸡", "真功夫"
        ).any { s.contains(it) } -> "dining"
        listOf(
            "交通", "出行", "骑行", "加油", "地铁", "公交", "打车", "停车",
            "滴滴", "高德", "中石化", "中石油", "铁路", "12306", "航空"
        ).any { s.contains(it) } -> "transport"
        listOf(
            "购物", "服饰", "数码", "美妆", "百货",
            "优衣库", "耐克", "阿迪", "小米", "华为", "名创", "屈臣氏"
        ).any { s.contains(it) } -> "shopping"
        listOf(
            "日用", "生活缴费", "水电", "话费", "充值", "便利店", "盒马", "永辉",
            "沃尔玛", "山姆", "全家", "罗森", "电费", "燃气"
        ).any { s.contains(it) } -> "daily"
        listOf(
            "娱乐", "休闲", "文化", "影视", "游戏", "会员", "爱奇艺", "腾讯视频",
            "网易云", "哔哩哔哩", "B站", "优酷"
        ).any { s.contains(it) } -> "entertainment"
        listOf("医疗", "健康", "医药", "药房", "医院", "诊所").any { s.contains(it) } -> "health"
        listOf("学习", "教育", "图书", "书店", "网课", "培训").any { s.contains(it) } -> "education"
        else -> null
    }

    /**
     * D7 第 3 级：平台词判别。命中平台名时先在商品名词里扫品类词（note 已在上一级扫过，
     * 走到这里说明商品名词也没有品类词），按平台性质回退：外卖平台→餐饮、购物平台→购物。
     * 「苹果」已从商户词表移除（水果苹果/Apple 支付都容易误判）。
     */
    private fun platformCategory(s: String): String? = when {
        s.isBlank() -> null
        listOf("美团", "饿了么").any { s.contains(it) } -> "dining"
        listOf("淘宝", "京东", "拼多多", "天猫", "抖音", "快手").any { s.contains(it) } -> "shopping"
        else -> null
    }

    /** RFC4180 风格拆分：引号内可含逗号/换行/转义双引号 */
    private fun splitCsv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            if (row.size >= 128 || rows.size > 100_000) throw CsvFormatException("表格过大，请按日期分批导入")
            val c = text[i]
            when {
                inQuotes && c == '"' -> {
                    if (i + 1 < text.length && text[i + 1] == '"') { sb.append('"'); i++ }
                    else inQuotes = false
                }
                !inQuotes && c == '"' -> inQuotes = true
                !inQuotes && c == ',' -> { row.add(sb.toString()); sb.setLength(0) }
                !inQuotes && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    row.add(sb.toString()); sb.setLength(0)
                    if (row.any { it.isNotBlank() }) rows.add(row.toList())
                    row.clear()
                }
                else -> sb.append(c)
            }
            i++
        }
        if (inQuotes) throw CsvFormatException("表格中的引号不完整，请重新导出")
        row.add(sb.toString())
        if (row.any { it.isNotBlank() }) rows.add(row.toList())
        return rows
    }

    private fun esc(s: String): String =
        // '\r' 也要包引号：解析端按 \r\n 断行，多行备注（微信/支付宝复制来的很常见）
        // 不包会把这行拆成两行，金额与分类错位
        if (s.contains(',') || s.contains('"') || s.contains('\n') || s.contains('\r'))
            "\"" + s.replace("\"", "\"\"") + "\""
        else s
}

/** 同步与备份共享校验，避免无效日期、非法评分或重复标识进入本地账本。 */
fun PersonalBook.validateForImport() {
    require(watches.distinct().size == watches.size)
    require(watches.all { w ->
        w.keyword.length <= 100 && (w.keyword.isNotBlank() || w.category.isNotEmpty()) &&
            (w.category.isEmpty() || Categories.all.any { it.key == w.category })
    })
    val txId = Regex("[!-~]{1,128}")
    require(ratings.all { (id, score) -> txId.matches(id) && score in -1..1 })
    require(possessions.all { txId.matches(it) })
    require(names.all { (id, name) -> id in possessions && name.isNotBlank() && name.length <= 30 })
    val wishIds = hashSetOf<String>()
    val validId = Regex("[A-Za-z0-9-]{1,36}")
    fun date(value: String) = value.length == 10 && LocalDate.parse(value).toString() == value
    require(notes.all { (key, value) -> txId.matches(key) && value.review.length <= 120 && value.reason.length <= 120 })
    require(chapters.distinctBy { it.id }.size == chapters.size && chapters.all {
        validId.matches(it.id) && it.name.isNotBlank() && it.name.length <= 30 && date(it.since)
    })
    require(trials.distinctBy { it.id }.size == trials.size && trials.all {
        validId.matches(it.id) && it.keyword.isNotBlank() && it.keyword.length <= 20 && it.related.length <= 20 &&
            date(it.since) && it.days in listOf(7, 14, 30) && it.limit in 0.0..99999999.0 &&
            (it.until.isEmpty() || date(it.until) && it.end in it.start..it.start.plusDays(it.days - 1L)) &&
            it.verdict in listOf("", "愿意继续", "可以接受", "不太适合")
    })
    pay?.let {
        require(it.salary in 0.01..99999999.0 && it.costs >= 0 && it.costs < it.salary &&
            it.hours in 0.01..744.0 && it.commute >= 0 && it.commute + it.hours <= 744)
    }
    for (wish in wishes) {
        require(wish.id.isEmpty() || (validId.matches(wish.id) && wishIds.add(wish.id)))
        require(wish.name.isNotBlank() && wish.name.length <= 30)
        require(wish.price.isFinite() && wish.price > 0 && wish.price < 100_000_000)
        require(wish.days in listOf(1, 3, 7, 30))
        require(wish.since.length == 10)
        LocalDate.parse(wish.since).plusDays(wish.days.toLong())
    }
}
