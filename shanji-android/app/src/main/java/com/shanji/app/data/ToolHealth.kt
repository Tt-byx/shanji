package com.shanji.app.data

import android.content.Context
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.db.ToolCallEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * v1.32 P2（调研 §六 机会 3）：**采纳率驱动自动关工具**。
 * v1.33 补齐两处边界：
 *  - **自动恢复**：被自动关掉的工具，若关闭之后的新样本足够且采纳率回升，自动重新打开；
 *  - **观察期**：用户手动恢复的工具不再永久钉住，新样本合格后自动回归「按采纳率评估」。
 *
 * 为什么要自动恢复：v1.32 的口径是"关了就得手动开"。但工具"当时不行"不等于"以后不行"——
 * 模型换版本、提示词改了、账本结构变化，都会让同一个工具从废变成有用。永远手动开等于
 * 把一次历史故障变成永久残疾，用户根本不会回来点。
 *
 * 为什么不会抖动（这是自动恢复最大的风险）：
 *  ① 两个方向用不同阈值：关 < [THRESHOLD]（70%）、开 ≥ [RESTORE_THRESHOLD]（75%）；
 *  ② 两个方向都要求"新的"已决定样本 ≥ [RESTORE_SAMPLE]（5 次）——只看关闭/恢复之后产生的决定，
 *     历史样本不参与，避免"关完立刻又满足开"的自我抵消；
 *  ③ 手动关掉的工具永不自动开（那是用户的明确意志），只有"自动关"的才参与自动恢复。
 *
 * 边界：
 * - 只统计**写类/会打扰用户的工具**（记账、改账、删账、设预算、订阅扫描）。
 *   查账/趋势是只读的，用户不需要"采纳"，拿它们算采纳率只会误伤。
 * - 采纳率口径：accepted / (accepted + rejected + undone)；pending 未决定不计入分母，
 *   auto 是只读/自动执行，也不计入。撤销是"用户后来反悔"，必须算不采纳。
 * - 外部 MCP 工具由服务端自动执行，客户端没有"采纳"这一拍，用**成功率**在服务端熔断，
 *   本类只负责把服务端的健康度取回来展示（见 [external]）。
 */
object ToolHealth {

    data class Stat(
        val name: String,
        val label: String,
        val total: Int,
        val accepted: Int,
        val rejected: Int,
        val undone: Int
    ) {
        /** 已决定样本（pending 不算） */
        val sample: Int get() = accepted + rejected + undone
        /** 采纳率 0~100；样本为 0 时按 100 处理（不误伤） */
        val rate: Int get() = if (sample == 0) 100 else (accepted * 100.0 / sample).roundToInt()
        val lowSample: Boolean get() = sample < MIN_SAMPLE
        val lowAdoption: Boolean get() = !lowSample && rate < THRESHOLD
    }

    /**
     * 一次评估的结果。
     * 分开报三类，是因为它们的用户动作不同：关掉要提示"可以恢复"，恢复要提示"又能用了"，
     * 观察期结束不需要打扰用户（本来就是后台过渡），只记日志即可。
     */
    data class RefreshResult(
        /** 本次新关掉（展示名） */
        val newlyDisabled: List<String> = emptyList(),
        /** 本次自动恢复（展示名） */
        val restored: List<String> = emptyList(),
        /** 本次观察期结束、回归自动评估（展示名） */
        val unpinned: List<String> = emptyList()
    ) {
        val hasNews: Boolean get() = newlyDisabled.isNotEmpty() || restored.isNotEmpty()
    }

    /** 会打扰用户的写类工具（顺序即 UI 展示顺序） */
    val WRITE_TOOLS: List<Pair<String, String>> = listOf(
        "add_tx" to "记账",
        "update_tx" to "改账单",
        "delete_tx" to "删账单",
        "set_budget" to "设预算",
        "subscribe_scan" to "订阅扫描"
    )

    const val MIN_SAMPLE = 5
    const val THRESHOLD = 70

    /** 自动恢复的门槛：比关闭阈值高 5 个点，制造"关得容易、开得谨慎"的迟滞带 */
    const val RESTORE_THRESHOLD = 75
    /** 自动恢复需要的**新增**已决定样本数（只看关闭之后产生的） */
    const val RESTORE_SAMPLE = 5

    /**
     * v1.39 **时间窗自愈**：自动关闭满 7 天即自动解除（手动关掉的永不解除）。
     *
     * 为什么必须有这道时间闸：自动关掉的工具不再下发 schema（见 [disabled] 的过滤），
     * 模型就再没有机会产生这条工具的新样本 → [decidedAfter] 恒为 null →
     * v1.33 的自动恢复条件（新样本 ≥ [RESTORE_SAMPLE] 且采纳率回升）**永远不成立**。
     * 也就是说「样本够才恢复」在自动关闭这条路径上是自相矛盾的：一旦关了，样本永远不够。
     * 一次历史故障（模型旧版本、旧提示词、当时的账本结构）因此变成永久残疾，用户根本不会回来手动开。
     *
     * 7 天是权衡：足够跨过「模型换版本 / 提示词调整」的时间尺度，又短到用户不会觉得某个工具永远废了。
     */
    const val AUTO_HEAL_MS = 7L * 24 * 60 * 60 * 1000

    private const val PREFS = "shanji_tool_health"
    private const val KEY_DISABLED = "disabled"
    private const val KEY_AUTO = "auto_disabled"
    private const val KEY_MANUAL = "manual_enabled"
    /** 自动关闭时刻：自动恢复只统计这之后的新决定 */
    private const val KEY_DIS_AT = "dis_at_"
    /** 手动恢复时刻：观察期只统计这之后的新决定 */
    private const val KEY_MAN_AT = "man_at_"
    /**
     * 自愈时刻（v1.39）：时间窗解除之后，只统计这之后产生的**新**决定。
     * 没有它，自愈下一秒就会被「全部历史采纳率低」再关回去，等于没自愈。
     */
    private const val KEY_HEAL_AT = "heal_at_"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * 下一轮请求不该带的工具名。
     *
     * v1.39：这里就是「判定 disabled 的入口」，所以**时间窗自愈放在这里**——
     * 请求链路（ChatScreen 首轮 / 二轮 follow-up / SkillRunner）全都从这个函数取集合，
     * 一处剔除，所有入口同时生效；剔除后立刻回写，避免再读到旧集合。
     */
    fun disabled(ctx: Context): Set<String> {
        val p = prefs(ctx)
        val raw = p.getStringSet(KEY_DISABLED, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (raw.isEmpty()) return emptySet()
        val auto = p.getStringSet(KEY_AUTO, emptySet())?.toMutableSet() ?: mutableSetOf()
        val manual = p.getStringSet(KEY_MANUAL, emptySet())?.toSet() ?: emptySet()
        val edit = p.edit()
        val healed = healExpired(p, raw, auto, manual, System.currentTimeMillis(), edit)
        if (healed.isEmpty()) return raw
        edit.putStringSet(KEY_DISABLED, raw).putStringSet(KEY_AUTO, auto).apply()
        return raw
    }

    /**
     * 剔除「自动关闭且关闭时间早于 now-[AUTO_HEAL_MS]」的项，并记下自愈时刻。
     * 手动关闭的不解除：那是用户自己点的，只有他自己能开。
     * 返回本次解除的工具名，调用方用来回写存储、并给本轮/本观察期一个宽限。
     */
    private fun healExpired(
        p: android.content.SharedPreferences,
        disabled: MutableSet<String>,
        auto: MutableSet<String>,
        manual: Set<String>,
        now: Long,
        edit: android.content.SharedPreferences.Editor
    ): Set<String> {
        // 关闭时刻缺失（0）= v1.32 遗留的自动关闭记录：那一版没记 dis_at，
        // 不按「已超期」放过就永远救不回来（它同样属于自愈死锁）。
        val healed = disabled.filter { name ->
            name in auto && name !in manual &&
                now - p.getLong(KEY_DIS_AT + name, 0L) >= AUTO_HEAL_MS
        }.toSet()
        healed.forEach { name ->
            disabled.remove(name)
            auto.remove(name)
            edit.remove(KEY_DIS_AT + name)
            edit.putLong(KEY_HEAL_AT + name, now)
            // 只打工具名（非用户内容），用于验收「到底有没有自愈」
            android.util.Log.d("SHANJI", "tool health self-heal name=$name")
        }
        return healed
    }

    fun isAutoDisabled(ctx: Context, name: String): Boolean =
        prefs(ctx).getStringSet(KEY_AUTO, emptySet())?.contains(name) == true

    fun isManuallyEnabled(ctx: Context, name: String): Boolean =
        prefs(ctx).getStringSet(KEY_MANUAL, emptySet())?.contains(name) == true

    /** 手动恢复的时刻（0 = 不在观察期） */
    fun restoredAt(ctx: Context, name: String): Long =
        if (isManuallyEnabled(ctx, name)) prefs(ctx).getLong(KEY_MAN_AT + name, 0) else 0

    /** 全量统计（读库，调用方在 IO 线程） */
    suspend fun stats(ctx: Context): List<Stat> = statsOf(allRows(ctx))

    private suspend fun allRows(ctx: Context): List<ToolCallEntity> = withContext(Dispatchers.IO) {
        runCatching { AppDatabase.getInstance(ctx).toolCallDao().all() }.getOrDefault(emptyList())
    }

    /**
     * 评估：关低采纳、开回升、结束观察期。返回本次的三类变化，给 UI 决定要不要提示。
     * 幂等：已经关掉的不重复报告；同一时刻已经处理过的不会被同一次调用再处理一遍。
     */
    suspend fun refresh(ctx: Context): RefreshResult = withContext(Dispatchers.IO) {
        val rows = allRows(ctx)
        val list = statsOf(rows)
        val p = prefs(ctx)
        val disabled = p.getStringSet(KEY_DISABLED, emptySet())?.toMutableSet() ?: mutableSetOf()
        val auto = p.getStringSet(KEY_AUTO, emptySet())?.toMutableSet() ?: mutableSetOf()
        val manual = p.getStringSet(KEY_MANUAL, emptySet())?.toMutableSet() ?: mutableSetOf()
        val edit = p.edit()
        val now = System.currentTimeMillis()
        val out = RefreshResultBuilder()
        // v1.39：先做时间窗自愈，再评估。顺序不能反——若先评估，① 会在同一轮里
        // 用**全部历史**把刚自愈的工具又关回去（关闭 → 不下发 schema → 不产生新样本 的死锁仍在）。
        val healed = healExpired(p, disabled, auto, manual, now, edit)

        for (raw in list) {
            // 注意：这里不能直接用 stats 里的 rate/sample —— 它们是**全部历史**口径。
            // 自动恢复必须只看"关闭之后"的新决定，所以下面单独算一次。
            val s = raw
            // 自愈过的工具（以及历史遗留的关闭记录）只认「自愈之后」的新决定：
            // 没攒够新样本前不再自动关，否则自愈等于白给——下一次 refresh 立刻又关回去。
            val healAt = p.getLong(KEY_HEAL_AT + s.name, 0L)
            val badNow = if (healAt > 0) {
                val fresh = decidedAfter(rows, s.name, healAt)
                fresh != null && fresh.sample >= RESTORE_SAMPLE && fresh.rate < THRESHOLD
            } else {
                s.lowAdoption
            }
            // ① 手动关掉的永不自动开（用户的明确意志）；手动恢复过的也不再自动关
            if (badNow && s.name !in manual && s.name !in healed && disabled.add(s.name)) {
                auto.add(s.name)
                edit.putLong(KEY_DIS_AT + s.name, now)
                // 重新关掉：此后按正式评估口径，不再保留自愈宽限
                edit.remove(KEY_HEAL_AT + s.name)
                out.disabled.add(s.label)
            }
            // ② 自动恢复：自动关的、关闭之后新样本够且采纳率回升到恢复阈值
            if (s.name in auto && s.name in disabled && s.name !in manual) {
                val since = p.getLong(KEY_DIS_AT + s.name, 0)
                if (since > 0) {
                    val fresh = decidedAfter(rows, s.name, since)
                    if (fresh != null && fresh.sample >= RESTORE_SAMPLE && fresh.rate >= RESTORE_THRESHOLD) {
                        disabled.remove(s.name)
                        auto.remove(s.name)
                        edit.remove(KEY_DIS_AT + s.name)
                        edit.remove(KEY_HEAL_AT + s.name)
                        out.restored.add(s.label)
                    }
                }
            }
            // ③ 观察期结束：手动恢复后新样本合格 → 解除 pin，回到自动评估（下次再差还能自动关）
            if (s.name in manual && s.name !in disabled) {
                val since = p.getLong(KEY_MAN_AT + s.name, 0)
                if (since > 0) {
                    val fresh = decidedAfter(rows, s.name, since)
                    if (fresh != null && fresh.sample >= RESTORE_SAMPLE && fresh.rate >= THRESHOLD) {
                        manual.remove(s.name)
                        edit.remove(KEY_MAN_AT + s.name)
                        out.unpinned.add(s.label)
                    }
                }
            }
        }
        edit.putStringSet(KEY_DISABLED, disabled)
            .putStringSet(KEY_AUTO, auto)
            .putStringSet(KEY_MANUAL, manual)
            .apply()
        out.build()
    }

    /** 关闭/恢复之后的新决定（只算 accepted/rejected/undone，pending 和 auto 不算） */
    private fun decidedAfter(
        rows: List<ToolCallEntity>,
        name: String,
        since: Long
    ): Stat? {
        // v1.39：旧审计行可能存的是内部动作名（addTx/tx_update），而 name 是协议名；
        // 不过 wireName 的话这批老样本永远算不到「新决定」里，自愈/恢复又变慢。
        val fresh = rows.filter { AiTools.wireName(it.toolName) == name && it.at > since }
        val accepted = fresh.count { it.userDecision == "accepted" }
        val rejected = fresh.count { it.userDecision == "rejected" }
        val undone = fresh.count { it.userDecision == "undone" }
        if (accepted + rejected + undone == 0) return null
        return Stat(name, name, fresh.size, accepted, rejected, undone)
    }

    /**
     * 手动开/关。
     * 恢复时记下时刻并写 manual_enabled：用户明确说了"我还要用它"，自动关闭让位；
     * 但这份"让位"不是永久的——观察期（[RESTORE_SAMPLE] 次新决定且合格）过后自动解除。
     */
    fun setEnabled(ctx: Context, name: String, enabled: Boolean) {
        val p = prefs(ctx)
        val disabled = p.getStringSet(KEY_DISABLED, emptySet())?.toMutableSet() ?: mutableSetOf()
        val auto = p.getStringSet(KEY_AUTO, emptySet())?.toMutableSet() ?: mutableSetOf()
        val manual = p.getStringSet(KEY_MANUAL, emptySet())?.toMutableSet() ?: mutableSetOf()
        val edit = p.edit()
        if (enabled) {
            disabled.remove(name)
            auto.remove(name)
            manual.add(name)
            edit.remove(KEY_DIS_AT + name)
            edit.remove(KEY_HEAL_AT + name) // 用户手动开：清掉自愈宽限，观察期按 man_at 重新算
            edit.putLong(KEY_MAN_AT + name, System.currentTimeMillis())
        } else {
            disabled.add(name)
            auto.remove(name) // 手动关 ≠ 自动关，UI 要能区分
            manual.remove(name)
            edit.remove(KEY_DIS_AT + name)
            edit.remove(KEY_MAN_AT + name)
            edit.remove(KEY_HEAL_AT + name) // 手动关掉永不自动解除，自愈标记也一并清掉
        }
        edit.putStringSet(KEY_DISABLED, disabled)
            .putStringSet(KEY_AUTO, auto)
            .putStringSet(KEY_MANUAL, manual)
            .apply()
    }

    /** 把 tool_calls 里的实体转成统计（测试/调试用，保持纯函数便于单测） */
    fun statsOf(rows: List<ToolCallEntity>): List<Stat> {
        val byName = rows.groupBy { AiTools.wireName(it.toolName) }
        return WRITE_TOOLS.map { (name, label) ->
            val list = byName[name].orEmpty()
            Stat(
                name = name, label = label, total = list.size,
                accepted = list.count { it.userDecision == "accepted" },
                rejected = list.count { it.userDecision == "rejected" },
                undone = list.count { it.userDecision == "undone" }
            )
        }
    }

    /* ---------------- v1.33：外部 MCP 工具（服务端熔断，客户端只读展示 + 恢复） ---------------- */

    /** 外部工具健康度一行（服务端口径：成功率，不是采纳率） */
    data class ExternalStat(
        val name: String,
        val calls: Int,
        val ok: Int,
        val error: Int,
        val rate: Int,
        val tripped: Boolean,
        val resetAt: Long,
        val lastAt: Long,
        /** v1.34：连续熔断次数（自上次手动恢复算起） */
        val tripCount: Int = 0,
        val trippedAt: Long = 0,
        /** 预计自动重试的时刻；0 = 未熔断 */
        val autoRestoreAt: Long = 0,
        /** 本次拉取刚好触发了自动恢复（只在该次响应为 true） */
        val autoRestored: Boolean = false,
        val tripReason: String = ""
    )

    /** 外部工具健康度（含窗口口径，UI 用来说明"近 N 天、低于多少熔断"） */
    data class ExternalHealth(
        val windowDays: Int,
        val minCalls: Int,
        val minRate: Int,
        val tools: List<ExternalStat>
    )

    /** 拉服务端健康度；未登录/没登记上游时是空列表（不是错误） */
    suspend fun external(ctx: Context): ExternalHealth {
        val data = AiClient.externalToolHealth(ctx)
        return ExternalHealth(
            windowDays = data?.windowDays ?: 30,
            minCalls = data?.minCalls ?: 5,
            minRate = data?.minRate ?: 60,
            tools = data?.tools.orEmpty().map {
                ExternalStat(
                    name = it.name, calls = it.calls, ok = it.ok, error = it.error,
                    rate = it.rate, tripped = it.tripped, resetAt = it.resetAt, lastAt = it.lastAt,
                    tripCount = it.tripCount, trippedAt = it.trippedAt,
                    autoRestoreAt = it.autoRestoreAt, autoRestored = it.autoRestored,
                    tripReason = it.tripReason
                )
            }
        )
    }

    /** 恢复被熔断的外部工具：服务端清标记，客户端刷新展示 */
    suspend fun resetExternal(ctx: Context, name: String): Boolean =
        AiClient.resetExternalTool(ctx, name)

    /** 内部小构造器：让 refresh 的可变累加保持可读 */
    private class RefreshResultBuilder {
        val disabled = mutableListOf<String>()
        val restored = mutableListOf<String>()
        val unpinned = mutableListOf<String>()
        fun build() = RefreshResult(disabled.toList(), restored.toList(), unpinned.toList())
    }
}