package com.shanji.app.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 撤销快照（v1.21）：一次写操作的可重放快照。
 *
 * 升级点：撤销窗口从"仅内存快照"升级为 **落盘 + 5 分钟过期**。
 * v1.20 的撤销是各页面里的 `var snapshot: List<Tx>?`（只存内存），进程被系统杀掉/用户划掉后台，
 * 回来时 Snackbar 早没了、快照也没了，撤销彻底失效。现在写进 SharedPreferences：
 * 进程被杀后重进 App 仍能在 5 分钟窗口内撤销。
 *
 * kind 取值（约定，UI 侧按它决定重放方式）：
 * - txAdd        新增账单      → 撤销 = 删掉刚存的那笔
 * - txEdit       编辑账单      → 撤销 = 写回旧值
 * - txDelete     删除账单      → 撤销 = restore 墓碑
 * - bulkCategory 批量改分类    → 撤销 = 逐条写回旧分类
 * - bulkAccount  批量改账户    → 撤销 = 逐条写回旧账户
 * - import       CSV/备份导入  → 撤销 = 批量软删这批 id
 * - restore      恢复备份      → 撤销 = replaceAll 回恢复前快照
 * - clear        清空全部      → 撤销 = replaceAll 回清空前快照
 *
 * payload 存的是**可重放的 JSON**（比如被删的 Tx 列表、导入的 id 列表），
 * 本对象只负责存取、不解释内容——解释权在调用方。绝大多数场景用 [UndoStore.encodeTxs] /
 * [UndoStore.encodeIds] 系列就够了。
 */
@Serializable
data class UndoEntry(
    /** txAdd / txEdit / txDelete / bulkCategory / bulkAccount / import / restore / clear */
    val kind: String,
    /** 给用户看的文案，如「已删除「瑞幸咖啡 ¥18.00」」 */
    val label: String,
    /** 可重放的 JSON，由调用方解释 */
    val payload: String,
    /**
     * 生成时刻（毫秒）：5 分钟过期判断 + 幂等标识（同一毫秒内两条快照靠 kind/label 区分）。
     *
     * v1.39：**不能带默认值**。原来写成 `at: Long = System.currentTimeMillis()`，
     * 而 kotlinx.serialization 在 encodeDefaults=false 下会把"值等于默认表达式"的字段整个省掉——
     * 创建快照与序列化是同两行相邻代码、常落在同一毫秒，于是 `at` 被省略；
     * 反序列化时又用默认值（= 解码那一刻的 now）填上，TTL 永远算成"刚发生"：
     * 隔夜重进 App 仍会弹「撤销」，点下去能把账改回用户早已不要的旧状态。
     */
    val at: Long,
    /**
     * v1.29：这条撤销对应的工具调用 id（AI 执行的动作才有）。
     * 撤销时要把审计行改成 undone —— 否则"可追溯"只追溯了执行、没追溯翻案。
     * 默认空串：老的 JSON 快照没有这个字段也能读（Json ignoreUnknownKeys + 默认值）。
     */
    val toolCallId: String = ""
)

/**
 * 撤销快照存取。纯本地 SharedPreferences（JSON），无网络。
 * 同一时刻只保留最近一条：撤销永远只针对"刚发生的那件事"，
 * 连着记两笔时后一笔覆盖前一笔是预期行为（Snackbar 也只会显示最后一条）。
 */
object UndoStore {

    private const val PREFS = "shanji_undo"
    private const val KEY_PENDING = "pending"        // 当前可撤销快照
    private const val KEY_CONSUMED = "consumed_at"   // 最近一次已被执行掉的快照指纹（只增不清）

    /**
     * 撤销窗口：5 分钟。
     * 超时的快照视为过期——用户去干别的再回来，早忘了当时点了啥，
     * 这时还弹"撤销"反而危险（可能把数据改回一个他已经不想要的旧状态）。
     */
    private const val TTL_MS = 5 * 60 * 1000L

    // encodeDefaults=true：快照必须自描述，任何字段都不许因为"恰好等于默认值"被省掉（见 UndoEntry.at）
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** v1.39：过期判定收口。缺失/未来时间（时钟回拨）一律当过期，宁可少给一次撤销也不误放旧快照 */
    private fun expired(entry: UndoEntry, now: Long = System.currentTimeMillis()): Boolean =
        entry.at <= 0L || entry.at > now + 60_000L || now - entry.at > TTL_MS

    private fun prefs(context: Context) =
        context.getSharedPreferences(com.shanji.app.data.Ledgers.key(context, PREFS), Context.MODE_PRIVATE)

    /** 覆盖写入一条撤销快照（同一时刻只保留最近一次） */
    fun put(context: Context, entry: UndoEntry) {
        prefs(context).edit().putString(KEY_PENDING, json.encodeToString(entry)).apply()
    }

    /**
     * 取当前快照；不存在或已超过 5 分钟返回 null。
     * 过期的那条要顺手清掉，否则重进 App 还能撤销"昨天"的操作（正是内存快照做不到的地方，但别做过头）。
     * 脏数据（字段不兼容/被写坏）也直接清掉，避免撤销按钮永远点不动。
     */
    fun peek(context: Context): UndoEntry? {
        val raw = prefs(context).getString(KEY_PENDING, null) ?: return null
        val entry = runCatching { json.decodeFromString<UndoEntry>(raw) }.getOrNull()
        if (entry == null) {
            clear(context)
            return null
        }
        if (expired(entry)) {
            clear(context)
            return null
        }
        return entry
    }

    /** 清掉当前快照（用户点了撤销、点了别处，或被下一次写操作覆盖前主动作废） */
    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_PENDING).apply()
    }

    /**
     * 幂等保护：同一条撤销只能执行一次。
     *
     * 返回 true = 本次可以执行（已登记消费、快照同时作废）；false = 这条早被执行过，直接忽略。
     * 为什么必须有：Snackbar 的撤销回调可能被连点，Activity 重建 / 进程恢复后同一份快照也可能被重放；
     * 撤销是"把数据改回去"，重放一次就是"改回去又改回来"，用户会看到账目莫名变化。
     *
     * 注意：消费标记（consumed_at）不随 [clear] 清掉（只占一个 long）——
     * 否则"清掉快照 → 重放同一条"又能绕过幂等。
     */
    fun markRestored(context: Context, entry: UndoEntry): Boolean {
        val sp = prefs(context)
        val fp = fingerprint(entry)
        if (sp.getLong(KEY_CONSUMED, Long.MIN_VALUE) == fp) return false
        // TTL 在 peek 里判过一次，这里必须再判：有的入口 peek 后手持 entry 很久
        // （按钮回调），过期快照仍会被重放，把账改回用户早已不想要的旧状态。
        if (expired(entry)) return false
        // 登记 + 作废快照一次提交：避免只登记没清，下一次又弹出同样的撤销
        sp.edit().putLong(KEY_CONSUMED, fp).remove(KEY_PENDING).apply()
        return true
    }

    /** 快照指纹：at + kind + label。只用来判"是不是同一条"，不追求密码学强度 */
    private fun fingerprint(e: UndoEntry): Long =
        e.at * 31 + e.kind.hashCode() * 17 + e.label.hashCode()

    /* ---------------- payload 编解码快捷方法 ----------------
     * 撤销 payload 九成是「Tx 列表」或「id 列表」，统一走这里，免得各页面各写一份序列化。 */

    fun encodeTxs(list: List<Tx>): String = json.encodeToString(list)

    /** 解析失败返回空列表（撤销时快照坏了就当没有，不要抛异常炸到 Snackbar 回调里） */
    fun decodeTxs(raw: String): List<Tx> =
        runCatching { json.decodeFromString<List<Tx>>(raw) }.getOrDefault(emptyList())

    fun encodeIds(ids: List<String>): String = json.encodeToString(ids)

    fun decodeIds(raw: String): List<String> =
        runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
}
