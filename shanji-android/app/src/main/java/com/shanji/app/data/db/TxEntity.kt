package com.shanji.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.shanji.app.data.Tx
import kotlinx.serialization.Serializable

/* 账单表：字段与领域模型 Tx 一一对应，另加同步预留列（M6 云同步用）
 * @Serializable：兼作云同步 DTO，与后端 user_tx 字段对齐 */
@Serializable
@Entity(tableName = "txs")
data class TxEntity(
    @PrimaryKey val id: String,
    val type: String,          // expense | income | transfer | adjust
    val amount: Double,
    val merchant: String,
    val category: String,
    val note: String,
    val ts: Long,
    val source: String,
    @ColumnInfo(defaultValue = "acc_cash") val accountId: String = "acc_cash",
    @ColumnInfo(defaultValue = "") val toAccountId: String = "",
    /** 手续费（A9）：转账/提现/购汇时另扣的那笔钱。挂在主账单上而不是另记一笔「其他」，
     *  这样统计里不会把它算成消费，账户余额也能一起扣准。单位元，0 = 无手续费。 */
    @ColumnInfo(defaultValue = "0") val fee: Double = 0.0,
    val updatedAt: Long,       // 本地最后修改时间（毫秒），云同步 LWW 依据
    val deleted: Int = 0,      // 软删标记：0 正常 1 已删
    val dirty: Int = 1         // 待同步标记：1 未同步 0 已同步
)

fun TxEntity.toDomain(): Tx = Tx(
    id = id, type = type, amount = amount, merchant = merchant,
    category = category, note = note, ts = ts, source = source,
    accountId = accountId, toAccountId = toAccountId, fee = fee
)

fun Tx.toEntity(updatedAt: Long = System.currentTimeMillis(), dirty: Int = 1): TxEntity =
    TxEntity(
        id = id, type = type, amount = amount, merchant = merchant,
        category = category, note = note, ts = ts, source = source,
        accountId = accountId, toAccountId = toAccountId, fee = fee,
        updatedAt = updatedAt, deleted = 0, dirty = dirty
    )
