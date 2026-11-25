package com.shanji.app.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.db.toDomain
import com.shanji.app.data.db.toEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** 预算（月度循环）：scope=total 总预算；scope=category 分类预算（@Serializable：v2 备份要导出，A2） */
@Serializable
data class Budget(
    val scope: String,
    val category: String,
    val amount: Double
)

class BudgetStore(context: Context) {
    private val dao = AppDatabase.getInstance(context).budgetDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val list = mutableStateListOf<Budget>()

    init {
        scope.launch {
            dao.observeAll().collect { entities ->
                withContext(Dispatchers.Main) {
                    list.clear()
                    list.addAll(entities.map { it.toDomain() })
                }
            }
        }
    }

    fun total(): Double = list.firstOrNull { it.scope == "total" }?.amount ?: 0.0

    fun ofCategory(cat: String): Double =
        list.firstOrNull { it.scope == "category" && it.category == cat }?.amount ?: 0.0

    /** amount <= 0 表示删除该预算 */
    fun set(scope: String, category: String, amount: Double) {
        val budget = Budget(scope, category, amount)
        // G13：写库走 scope（IO），不再 runBlocking 卡主线程（注意：scope 参数遮蔽了属性，用 this@）
        // D2：notifyChanged 放到写库完成之后，否则小组件读到旧预算
        this@BudgetStore.scope.launch {
            if (amount <= 0) {
                dao.softDelete(
                    if (scope == "total") "total" else "cat_$category",
                    System.currentTimeMillis()
                )
            } else {
                dao.upsert(budget.toEntity())
            }
            AppStore.notifyChanged()
        }
    }

    /** 恢复备份（A2）：按 id upsert——本地已有同 id 覆盖、没有则插入；备份之外的预算一律不动 */
    fun restoreAll(items: List<Budget>) {
        if (items.isEmpty()) return
        this@BudgetStore.scope.launch {
            val now = System.currentTimeMillis()
            items.forEach { dao.upsert(it.toEntity(now)) }
            AppStore.notifyChanged()
        }
    }

    /** 撤销恢复（A7）：以恢复前快照整体回滚——快照外的预算软删（墓碑供同步传播），快照内覆盖写回 */
    fun replaceAll(items: List<Budget>) {
        this@BudgetStore.scope.launch {
            val now = System.currentTimeMillis()
            val entities = items.map { it.toEntity(now) }
            val keep = entities.mapTo(HashSet()) { it.id }
            dao.listAll().forEach { if (it.id !in keep) dao.softDelete(it.id, now) }
            entities.forEach { dao.upsert(it) }
            AppStore.notifyChanged()
        }
    }
}
