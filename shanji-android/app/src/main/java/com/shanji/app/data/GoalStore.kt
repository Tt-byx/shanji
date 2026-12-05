package com.shanji.app.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.db.GoalEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** 目标（v1.26）：金额 + 截止日 + 达成进度 */
data class Goal(
    val id: String,
    val name: String,
    val target: Double,
    /** yyyy-MM-dd；空串 = 不设期限 */
    val deadline: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val done: Boolean = false
)

/**
 * 目标达成计算（纯函数，便于测试）。
 *
 * saved：从目标创建日起的累计结余（收入 − 支出；transfer/adjust 不计，与 Ledger.summary 同口径）。
 * 为什么是「结余」而不是「某个分类省下的钱」：目标语义是「我要攒出这笔钱」，
 * 攒钱 = 这段时间净剩多少，这是唯一能直接用账本算出来的口径。
 */
object GoalMath {

    data class Progress(
        val saved: Double,
        val gap: Double,
        /** 距截止日还有几个月（无截止日或已过期 = 0） */
        val monthsLeft: Int,
        /** 缺口按剩余月数摊平后每月需存（无截止日/已达成 = 0） */
        val perMonth: Double,
        val done: Boolean
    )

    fun progress(goal: Goal, txs: List<Tx>, today: LocalDate = LocalDate.now()): Progress {
        val since = goal.createdAt
        val balance = Ledger.summary(txs.filter { it.ts >= since }).balance
        val saved = round2(balance)
        val gap = round2(goal.target - saved)
        val left = monthsLeft(goal.deadline, today)
        val perMonth = if (gap > 0 && left > 0) round2(gap / left) else 0.0
        return Progress(saved, gap, left, perMonth, saved >= goal.target)
    }

    /** 截止日 → 剩余月数（向上取整，最小 0）；空串/已过期 = 0 */
    fun monthsLeft(deadline: String, today: LocalDate = LocalDate.now()): Int {
        if (deadline.isBlank()) return 0
        val d = runCatching { LocalDate.parse(deadline) }.getOrNull() ?: return 0
        if (!d.isAfter(today)) return 0
        val months = (d.year - today.year) * 12 + (d.monthValue - today.monthValue)
        val extra = if (d.dayOfMonth > today.dayOfMonth) 1 else 0
        return (months + extra).coerceAtLeast(1)
    }

    /** 注入给 AI 的一行摘要（Agent 要「知道我要什么」才能规划） */
    fun aiLine(goal: Goal, p: Progress): String {
        val head = "目标「${goal.name}」：需 ¥${fmtAmount(goal.target)}，已存 ¥${fmtAmount(p.saved)}"
        if (p.done) return "$head（已达成）"
        val tail = when {
            p.monthsLeft > 0 -> "，缺口 ¥${fmtAmount(p.gap)}，剩 ${p.monthsLeft} 个月，每月约需存 ¥${fmtAmount(p.perMonth)}"
            goal.deadline.isNotBlank() -> "，缺口 ¥${fmtAmount(p.gap)}，截止日已过"
            else -> "，缺口 ¥${fmtAmount(p.gap)}"
        }
        return head + tail
    }
}

class GoalStore(context: Context) {
    private val ctx = context.applicationContext
    private val dao = AppDatabase.getInstance(ctx).goalDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val list = mutableStateListOf<Goal>()

    init {
        scope.launch {
            dao.observeAll().collect { rows ->
                withContext(Dispatchers.Main) {
                    list.clear()
                    list.addAll(rows.map { it.toDomain() })
                }
            }
        }
    }

    fun add(name: String, target: Double, deadline: String = "") {
        if (name.isBlank() || target <= 0) return
        val now = System.currentTimeMillis()
        val g = Goal(
            id = "goal_" + UUID.randomUUID().toString().take(8),
            name = name.trim().take(30), target = round2(target),
            deadline = deadline.trim(), createdAt = now
        )
        scope.launch {
            dao.upsert(g.toEntity(now))
        }
    }

    fun remove(id: String) {
        scope.launch { dao.softDelete(id, System.currentTimeMillis()) }
    }

    /** 达成后由用户确认归档（不自动删除，保留记录） */
    fun markDone(goal: Goal, done: Boolean) {
        scope.launch {
            dao.upsert(goal.copy(done = done).toEntity(System.currentTimeMillis()))
        }
    }
}

private fun GoalEntity.toDomain(): Goal = Goal(
    id = id, name = name, target = target, deadline = deadline,
    createdAt = createdAt, done = done != 0
)

private fun Goal.toEntity(updatedAt: Long): GoalEntity = GoalEntity(
    id = id, name = name, target = target, deadline = deadline,
    createdAt = createdAt, updatedAt = updatedAt, done = if (done) 1 else 0, deleted = 0
)