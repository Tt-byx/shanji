package com.shanji.app.data

import android.content.Context
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.db.ToolCallEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * v1.32 P2（调研 §六 机会 3）：**采纳率驱动自动关工具**。
 *
 * 为什么要有：审计表里已经有 accepted/rejected/undone 三态，如果只是把它当"数字看板"，
 * 那 AI 一直给错的工具就会一直弹、一直烦人。调研原文的口径是「低于 70% 说明该关掉该工具」，
 * 这里把它做成真动作：样本足够（>= [MIN_SAMPLE]）且采纳率低于 [THRESHOLD] 时，
 * 下一轮请求就不再把这个工具的 schema 发给模型——不是 UI 上打个标签，是模型真的看不到。
 *
 * 边界：
 * - 只统计**写类/会打扰用户的工具**（记账、改账、删账、设预算、订阅扫描）。
 *   查账/趋势是只读的，用户不需要"采纳"，拿它们算采纳率只会误伤。
 * - 自动关掉后，用户可以在「我的 → AI 助手 → 工具健康度」里手动恢复；手动恢复记入
 *   [KEY_MANUAL]，之后不再被自动关（否则用户刚恢复又被关，像个死循环）。
 * - 采纳率口径：accepted / (accepted + rejected + undone)；pending 未决定不计入分母，
 *   auto 是只读/自动执行，也不计入。撤销是"用户后来反悔"，必须算不采纳。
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

    private const val PREFS = "shanji_tool_health"
    private const val KEY_DISABLED = "disabled"
    private const val KEY_AUTO = "auto_disabled"
    private const val KEY_MANUAL = "manual_enabled"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 下一轮请求不该带的工具名 */
    fun disabled(ctx: Context): Set<String> =
        prefs(ctx).getStringSet(KEY_DISABLED, emptySet())?.toSet() ?: emptySet()

    fun isAutoDisabled(ctx: Context, name: String): Boolean =
        prefs(ctx).getStringSet(KEY_AUTO, emptySet())?.contains(name) == true

    fun isManuallyEnabled(ctx: Context, name: String): Boolean =
        prefs(ctx).getStringSet(KEY_MANUAL, emptySet())?.contains(name) == true

    /** 全量统计（读库，调用方在 IO 线程） */
    suspend fun stats(ctx: Context): List<Stat> = withContext(Dispatchers.IO) {
        val rows = runCatching {
            AppDatabase.getInstance(ctx).toolCallDao().all()
        }.getOrDefault(emptyList())
        val byName = rows.groupBy { it.toolName }
        WRITE_TOOLS.map { (name, label) ->
            val list = byName[name].orEmpty()
            Stat(
                name = name,
                label = label,
                total = list.size,
                accepted = list.count { it.userDecision == "accepted" },
                rejected = list.count { it.userDecision == "rejected" },
                undone = list.count { it.userDecision == "undone" }
            )
        }
    }

    /**
     * 自动评估并关闭低采纳工具。返回本次新关掉的名字（给 ChatScreen 记一条本地提示用）。
     * 幂等：已经关掉的不会重复报告；手动恢复过的不会被再关。
     */
    suspend fun refresh(ctx: Context): List<String> {
        val list = stats(ctx)
        val p = prefs(ctx)
        val disabled = p.getStringSet(KEY_DISABLED, emptySet())?.toMutableSet() ?: mutableSetOf()
        val auto = p.getStringSet(KEY_AUTO, emptySet())?.toMutableSet() ?: mutableSetOf()
        val manual = p.getStringSet(KEY_MANUAL, emptySet())?.toMutableSet() ?: mutableSetOf()
        val newly = mutableListOf<String>()
        for (s in list) {
            if (!s.lowAdoption) continue
            if (s.name in manual) continue
            if (disabled.add(s.name)) {
                auto.add(s.name)
                newly.add(s.label)
            }
        }
        p.edit()
            .putStringSet(KEY_DISABLED, disabled)
            .putStringSet(KEY_AUTO, auto)
            .putStringSet(KEY_MANUAL, manual)
            .apply()
        return newly
    }

    /**
     * 手动开/关。
     * 恢复时同时写入 manual_enabled —— 用户明确说了"我还要用它"，自动评估就该让位。
     */
    fun setEnabled(ctx: Context, name: String, enabled: Boolean) {
        val p = prefs(ctx)
        val disabled = p.getStringSet(KEY_DISABLED, emptySet())?.toMutableSet() ?: mutableSetOf()
        val auto = p.getStringSet(KEY_AUTO, emptySet())?.toMutableSet() ?: mutableSetOf()
        val manual = p.getStringSet(KEY_MANUAL, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (enabled) {
            disabled.remove(name)
            auto.remove(name)
            manual.add(name)
        } else {
            disabled.add(name)
            auto.remove(name) // 手动关 ≠ 自动关，UI 要能区分
            manual.remove(name)
        }
        p.edit()
            .putStringSet(KEY_DISABLED, disabled)
            .putStringSet(KEY_AUTO, auto)
            .putStringSet(KEY_MANUAL, manual)
            .apply()
    }

    /** 把 tool_calls 里的实体转成统计（测试/调试用，保持纯函数便于单测） */
    fun statsOf(rows: List<ToolCallEntity>): List<Stat> {
        val byName = rows.groupBy { it.toolName }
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
}
