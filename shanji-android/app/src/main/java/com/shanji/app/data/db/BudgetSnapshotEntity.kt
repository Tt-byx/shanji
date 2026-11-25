package com.shanji.app.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * 预算按月快照（A20）：原来预算表只有一个"当前值"，改一次就把历史覆盖掉，
 * 于是"上月预算 ¥3000、实际花 ¥2800"这种对比永远做不出来，也无法做结转。
 *
 * 语义：每个 (ym, scope, category) 存一条**当时生效的**预算额；
 * id = "ym|scope|category"（如 2026-11|category|dining / 2026-11|total|）。
 * BudgetStore 在读取某月预算时先查快照、查不到才回落到当前值（并顺手补一条快照）。
 * 不做云同步：可随时由当前值重建，同步它只会增加冲突面。
 */
@Serializable
@Entity(
    tableName = "budget_snapshot",
    indices = [Index("ym")]
)
data class BudgetSnapshotEntity(
    @PrimaryKey val id: String,
    val ym: String,                 // yyyy-MM
    val scope: String,              // total | category
    val category: String = "",
    val amount: Double,
    val updatedAt: Long,
    val deleted: Int = 0
)

/** 快照 id 生成：同一月同一目标只允许一行 */
fun budgetSnapshotId(ym: String, scope: String, category: String): String =
    "$ym|$scope|${if (scope == "total") "" else category}"
