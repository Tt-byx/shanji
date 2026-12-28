package com.shanji.app.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 规则学习：记住 用户最终保存的 完整规则（商户 + 金额区间 + 时段 + 账户）→ 分类。
 * 下次命中同条件时优先用学到的分类（覆盖 AI 建议），命中次数越多置信度越高，越用越准。
 * 纯本地 SharedPreferences（JSON），无网络；规则摘要会随 /api/ai/parse 一起发给 AI。
 */
@Serializable
data class CatRule(
    val m: String,          // 商户归一化（小写去空格）
    val aLo: Double,        // 金额下限（元）
    val aHi: Double,        // 金额上限（元）
    val hLo: Int,           // 时段下限（0~23 点）
    val hHi: Int,           // 时段上限（0~23 点）
    val acc: String,        // 账户 id；"" 表示不限账户
    val c: String,          // 分类 key
    val n: Int,             // 命中次数（置信度）
    /**
     * 用户手动暂停（T-3「AI 记忆」管理页）：暂停后 predict/aiRules 都不再使用这条规则，
     * 但规则本身保留——用户随时可以恢复，不用重新教一遍。
     */
    val paused: Boolean = false,
    /**
     * 最后学习时间（C-5）。同一商户改分类时不再把旧规则的 n 压到 0（那会让稳定老规则彻底失效），
     * 改为"最近一次显式保存优先"：predict 先比 t 再比 n。旧版本 JSON 没有这个字段，默认 0。
     */
    val t: Long = 0L
)

object CategoryLearner {

    private const val PREFS = "shanji_category_learner"
    private const val KEY = "rules"
    private const val MAX_RULES = 300
    private val json = Json { ignoreUnknownKeys = true }

    private fun norm(merchant: String): String =
        merchant.trim().lowercase().replace(Regex("\\s+"), "")

    private fun load(context: Context): List<CatRule> {
        val sp = context.getSharedPreferences(com.shanji.app.data.Ledgers.key(context, PREFS), Context.MODE_PRIVATE)
        val raw = sp.getString(KEY, null)
        if (raw == null) {
            // 迁移旧版「商户 → 分类」扁平存法（key=商户，value=分类）
            val legacy = sp.all.mapNotNull { (k, v) ->
                if (k == KEY || v !is String) null
                else CatRule(k, 0.0, 999999.0, 0, 23, "", v, 1)
            }
            if (legacy.isEmpty()) return emptyList()
            sp.edit().clear().putString(KEY, json.encodeToString(legacy)).apply()
            return legacy
        }
        return runCatching { json.decodeFromString<List<CatRule>>(raw) }.getOrDefault(emptyList())
    }

    private fun save(context: Context, rules: List<CatRule>) {
        context.getSharedPreferences(com.shanji.app.data.Ledgers.key(context, PREFS), Context.MODE_PRIVATE).edit()
            .putString(KEY, json.encodeToString(rules.sortedByDescending { it.n }.take(MAX_RULES)))
            .apply()
    }

    /**
     * 预测分类：商户 → 金额区间 → 时段 → 账户，逐级收敛。
     * 金额是硬条件：有金额规则但一条都没命中就返回 null，交给 AI 判——
     * 原来不命中也 `.ifEmpty { same }` 硬兜底一条，本地误判会压掉更可靠的 AI 建议。
     * 时段/账户是软条件：没命中不否定，只在命中时收敛。
     */
    fun predict(
        context: Context,
        merchant: String,
        amount: Double = 0.0,
        hour: Int = -1,
        accountId: String = ""
    ): String? {
        val m = norm(merchant)
        if (m.isEmpty()) return null
        // 暂停的规则不参与预测（T-3）：用户按了暂停就是"这次别用它"，不是删掉
        var candidates = load(context).filter { it.m == m && !it.paused }
        if (candidates.isEmpty()) return null

        if (amount > 0) {
            val hit = candidates.filter { amount >= it.aLo && amount <= it.aHi }
            if (hit.isEmpty()) return null
            candidates = hit
        }
        if (hour in 0..23) {
            candidates = candidates.filter { hour >= it.hLo && hour <= it.hHi }
                .ifEmpty { candidates }
        }
        if (accountId.isNotEmpty()) {
            candidates = candidates.filter { it.acc.isEmpty() || it.acc == accountId }
                .ifEmpty { candidates }
        }

        // C-5：最近一次显式保存优先（t），同等新旧的才比置信度（n）。
        // 原来只按 n 排，且 learn 会把别的分类压到 0：用户把「星巴克」从餐饮改成购物后，
        // 老规则被压死；反过来如果老规则 n=5、新规则 n=1，又永远改不过来。t 才是"用户刚刚说了算"。
        return candidates.maxWithOrNull(compareBy<CatRule> { it.t }.thenBy { it.n })?.c
    }

    /** 保存账单时学习（以用户最终保存的为准）。同商户同分类合并，区间取并集，置信度累加 */
    fun learn(
        context: Context,
        merchant: String,
        category: String,
        amount: Double = 0.0,
        hour: Int = -1,
        accountId: String = ""
    ) {
        val m = norm(merchant)
        if (m.isEmpty() || category.isBlank()) return
        val rules = load(context).toMutableList()
        val same = rules.filter { it.m == m && it.c == category }
        val rest = rules.filterNot { it.m == m && it.c == category }

        val now = System.currentTimeMillis()
        val merged = same.reduceOrNull { a, b ->
            CatRule(
                m = m, aLo = minOf(a.aLo, b.aLo), aHi = maxOf(a.aHi, b.aHi),
                hLo = minOf(a.hLo, b.hLo), hHi = maxOf(a.hHi, b.hHi),
                acc = if (a.acc == b.acc) a.acc else "", c = category, n = a.n + b.n,
                paused = false, t = now
            )
        }
        val updated = if (merged == null) {
            CatRule(
                m = m,
                aLo = if (amount > 0) amount else 0.0,
                aHi = if (amount > 0) amount else 999999.0,
                hLo = if (hour in 0..23) hour else 0,
                hHi = if (hour in 0..23) hour else 23,
                acc = accountId, c = category, n = 1, paused = false, t = now
            )
        } else merged.copy(
            n = merged.n + 1,
            t = now,
            aLo = if (amount > 0) minOf(merged.aLo, amount) else merged.aLo,
            aHi = if (amount > 0) maxOf(merged.aHi, amount) else merged.aHi,
            hLo = if (hour in 0..23) minOf(merged.hLo, hour) else merged.hLo,
            hHi = if (hour in 0..23) maxOf(merged.hHi, hour) else merged.hHi,
            acc = when {
                merged.acc.isEmpty() || merged.acc == accountId -> merged.acc
                else -> ""   // 同规则出现过不同账户 → 放宽为不限账户
            }
        )
        // C-5：不再动同商户其它分类的 n。以前会把它们压成 0，用户把分类改回来后
        // 老规则已经完全失效；现在靠 updated.t 排到最前（预测先比 t），旧规则保留置信度随时可回退。
        save(context, rest + updated)
    }

    /**
     * 给 AI 的规则摘要（随 /api/ai/parse 一起发，让 AI 知道用户的历史习惯）。
     * 只发命中 2 次以上的、按最近使用 + 置信度取前 N 条，控制请求体积。
     */
    fun aiRules(context: Context, limit: Int = 12): List<String> =
        load(context)
            .filter { it.n >= 2 && !it.paused && Categories.all.any { c -> c.key == it.c } }
            .sortedWith(compareByDescending<CatRule> { it.t }.thenByDescending { it.n })
            .take(limit)
            .map { r ->
                val cond = buildList {
                    // 区间收窄过才发：全宽区间（999999）等于没条件，发了只会误导
                    if (r.aHi - r.aLo <= 200.0 && r.aHi < 999999.0) {
                        add("¥${fmtAmount(r.aLo)}-${fmtAmount(r.aHi)}")
                    }
                    if (r.hHi - r.hLo <= 8 && (r.hLo > 0 || r.hHi < 23)) {
                        add("${r.hLo}-${r.hHi}点")
                    }
                }
                val head = r.m + if (cond.isEmpty()) "" else "（${cond.joinToString("，")}）"
                head + " → ${r.c}"
            }

    // ---------------- T-3「AI 记忆」管理 API ----------------
    // 这一组只给管理页用：读全部（含暂停）、暂停/恢复、改分类、删除。
    // 规则没有独立 id，用「条件全等」定位一条（商户+金额区间+时段+账户+分类）——
    // 同商户不同分类是两条独立规则，必须能分别管理。

    /** 全部规则（含已暂停），按最近使用 + 置信度排序。 */
    fun list(context: Context): List<CatRule> =
        load(context).sortedWith(compareByDescending<CatRule> { it.t }.thenByDescending { it.n })

    private fun same(a: CatRule, b: CatRule): Boolean =
        a.m == b.m && a.aLo == b.aLo && a.aHi == b.aHi &&
            a.hLo == b.hLo && a.hHi == b.hHi && a.acc == b.acc && a.c == b.c

    /** 暂停/恢复一条规则：暂停后不再参与 predict 与 aiRules，但保留数据。 */
    fun setPaused(context: Context, rule: CatRule, paused: Boolean) {
        val rules = load(context).toMutableList()
        val idx = rules.indexOfFirst { same(it, rule) }
        if (idx < 0) return
        rules[idx] = rules[idx].copy(paused = paused)
        save(context, rules)
    }

    /** 删除一条规则（下次不再命中；已经记进账本的账单不受影响）。 */
    fun delete(context: Context, rule: CatRule) {
        save(context, load(context).filterNot { same(it, rule) })
    }

    /** 改分类：只改这一条，n 归 1、t 置为现在（新分类从此优先）；其它同商户规则保留。 */
    fun reclassify(context: Context, rule: CatRule, category: String) {
        if (category.isBlank()) return
        val rules = load(context).toMutableList()
        val idx = rules.indexOfFirst { same(it, rule) }
        if (idx < 0) return
        rules[idx] = rules[idx].copy(c = category, n = 1, paused = false, t = System.currentTimeMillis())
        save(context, rules)
    }

    /** 清空全部学习记录（管理页的「全部清空」，需二次确认）。 */
    fun clear(context: Context) {
        context.getSharedPreferences(com.shanji.app.data.Ledgers.key(context, PREFS), Context.MODE_PRIVATE).edit().clear().apply()
    }
}
