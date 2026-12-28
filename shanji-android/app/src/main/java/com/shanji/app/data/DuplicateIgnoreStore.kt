package com.shanji.app.data

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf

/**
 * 「不是重复」的持久忽略（v1.22.1）。
 *
 * 背景：疑似重复页原来只有「删除」和「保留全部（仅清空勾选）」两条路——
 * 用户判断某组其实是两次真实消费、点了「保留全部」后，下次进页面这组仍然原样出现，
 * 看起来就像"处理了没生效"。
 *
 * 语义：
 * - 忽略的是**这一组账单的组合**（按账单 id 排序后的 key），不是商户/金额规则——
 *   以后同商户同金额的新账单仍会正常被检测；
 * - 不存在任何自动删除：忽略只是不再打扰，账本一笔不动；
 * - 只存本机 SharedPreferences，最多保留 500 组（超出丢最早的由 takeLast 控制）。
 */
object DuplicateIgnoreStore {

    private const val PREFS = "shanji_dup_ignore"
    private const val KEY = "keys"
    private const val MAX = 500

    /** 进程内版本号：忽略/清空后自增，首页角标与重复页列表据此重算（SharedPreferences 不是 Compose 状态） */
    val version = mutableIntStateOf(0)

    /** 一组账单的稳定 key：id 排序后拼接。账单被删/被改到不重复时这组自然消失。 */
    fun groupKey(ids: List<String>): String = ids.sorted().joinToString(",")

    fun load(context: Context): Set<String> =
        context.getSharedPreferences(com.shanji.app.data.Ledgers.key(context, PREFS), Context.MODE_PRIVATE)
            .getStringSet(KEY, emptySet())
            ?.toSet()
            .orEmpty()

    fun add(context: Context, keys: Collection<String>) {
        if (keys.isEmpty()) return
        val merged = (load(context) + keys).toList().takeLast(MAX).toSet()
        context.getSharedPreferences(com.shanji.app.data.Ledgers.key(context, PREFS), Context.MODE_PRIVATE)
            .edit().putStringSet(KEY, merged).apply()
        version.intValue++
    }

    fun clear(context: Context) {
        context.getSharedPreferences(com.shanji.app.data.Ledgers.key(context, PREFS), Context.MODE_PRIVATE).edit().remove(KEY).apply()
        version.intValue++
    }
}