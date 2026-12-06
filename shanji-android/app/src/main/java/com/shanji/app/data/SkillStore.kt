package com.shanji.app.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.db.SkillEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Agent 技能 / Playbook（v1.29，调研 §三 机会 5）。
 *
 * 一个技能就是「一句话触发 → 一条可执行流程」：
 * - kind=page：跳到一个已经做好的一键页（月度复盘 / 订阅体检 / 导入后对账）；
 * - kind=agent：把 [prompt] 交给 AI，由服务端 tool loop 多步跑完（读类工具服务端直跑、写类回客户端确认）。
 *
 * 为什么内置技能里页面型和提示词型混着放：调研的结论是「技能的价值在可复用，不在编排语法」，
 * 已经做成专用页的流程（复盘/体检/对账）再包一层 AI 只会更慢，直接跳转才是对的。
 */
data class Skill(
    val id: String,
    val name: String,
    val icon: String,
    val desc: String,
    /** page | agent */
    val kind: String,
    val route: String = "",
    val prompt: String = "",
    /** builtin | user | shared */
    val source: String = "user",
    val trigger: String = "",
    val enabled: Boolean = true,
    val sortOrder: Int = 100,
    val runCount: Int = 0,
    val lastRunAt: Long = 0,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * 内置技能库（调研 §五 机会 5 建议的第一批，以及机会 6 的续费体检）。
 *
 * 页面型：点一下直接进已做好的专用页（一次点击、零等待、结果可核对）。
 * 提示词型：交给 AI 多步算（数据全部来自账本，模型只做汇总与建议）。
 */
object SkillSeeds {

    private fun page(
        id: String, name: String, icon: String, desc: String, route: String,
        trigger: String, order: Int
    ) = Skill(
        id = id, name = name, icon = icon, desc = desc, kind = "page", route = route,
        source = "builtin", trigger = trigger, sortOrder = order
    )

    /**
     * 技能提示词的统一收口（v1.29 实测踩到的坑）。
     *
     * 客户端多步循环最多再跑 3 轮，模型若一直查数据不结题，最后会拿到空回复（用户看到"没听懂"）。
     * 所以所有 agent 技能统一附加两条硬约束：工具调用 ≤2 次、无论如何最后都要用文字给结论。
     */
    private fun agent(
        id: String, name: String, icon: String, desc: String, prompt: String,
        trigger: String, order: Int
    ) = Skill(
        id = id, name = name, icon = icon, desc = desc, kind = "agent",
        prompt = prompt + "\n要求：工具调用最多 2 次；无论数据是否齐全，最后必须用文字给出结论（别只调工具就结束）。",
        source = "builtin", trigger = trigger, sortOrder = order
    )

    val all: List<Skill> = listOf(
        page(
            "sk_monthly_review", "月度复盘", "📆",
            "本月收支、环比、分类变化、大额、预算、订阅、建议，一次出整份",
            "monthly_review", "每月 1 号给我上月复盘", 10
        ),
        page(
            "sk_subscription", "订阅体检", "🔁",
            "列出自动续费，标注近 90 天使用频率，给出该取消/可降档/值得保留的清单",
            "recurring", "每月查一次有没有白交的订阅", 20
        ),
        page(
            "sk_reconcile", "导入后对账", "🧾",
            "选账户填实际余额；解释不了的差额进复核队列，绝不悄悄改数",
            "reconcile", "导入账单后对一下账", 30
        ),
        agent(
            "sk_bigplan", "装修/旅行预算", "🏗",
            "算清可支配空间，给出大额计划的总预算、分期与压缩方案",
            "我要做一笔大额计划支出。先查清我近 6 个月的收入、支出和平均结余，" +
                "再给出：①这个计划最多能花多少（按结余的合理比例）②分几期、每期存多少" +
                "③要从哪几个分类各压多少。结论以「能 / 紧 / 不能」开头，数字必须来自账本。",
            "我想装修 / 出去玩，先算算能花多少", 40
        ),
        agent(
            "sk_festival", "年货与节日预算", "🧧",
            "按去年同期节奏预测节日花费，给出分类预算与超支预警线",
            "帮我准备节日预算。先查我过去 12 个月在节日前后的同类花费（礼盒、年货、聚餐、往来），" +
                "给出今年这个节日大概要花多少、分到哪几个分类、以及一个超支预警线。结论控制在 3 行。",
            "过年前给我算一下要花多少", 50
        ),
        agent(
            "sk_card", "信用卡还款日", "💳",
            "按扣款日排出未来 7 天的扣款合计，并检查余额够不够",
            "查我的固定支出（周期账单 / 会员）里所有按月或按年扣的项目，按扣款日子排好，" +
                "算出未来 7 天要扣的合计金额，再和我默认账户余额比一下，不够就明确说差多少。" +
                "不要替我改任何设置，只给结论。",
            "每个月告诉我哪天要还信用卡 / 扣会员", 60
        ),
        agent(
            "sk_family", "家庭共享与分账", "👪",
            "把共同开支拆出来，按人均算每人应承担多少",
            "按我的账本把本月可能的家庭共同开支拆出来（餐饮、日用、孩子相关、房租水电等），" +
                "给出总额、按人头均摊每人多少，并指出哪几笔可能需要归属调整。只给数字和一句话结论。",
            "算一下这个月家里共同花了多少，一人一半是多少", 70
        ),
        agent(
            "sk_aa", "AA 分摊", "🤝",
            "找出本月可能 AA 的支出，算别人应还给你的金额",
            "找出本月可能属于 AA 的支出（聚餐、娱乐、打车、活动），逐笔按人数均摊，" +
                "算出别人应该还我多少，最后汇总成一笔应收金额。如果账单里没写人数就按 2 人算，并说明这点。",
            "帮我把 AA 的钱算出来", 80
        )
    )
}

/**
 * 自然语言创建技能：一句人话 → 可执行提示词。
 *
 * 不做「编译成工具序列」：把自然语言硬翻译成 DAG 的收益很低（模型本来就会规划），
 * 一旦模型或工具集变化，硬编码的序列反而先失效。这里只做两件事——
 * 保留原文当触发条件（用户能核对），套上固定执行框架（数字必须来自账本、结论要短）。
 */
object SkillCompiler {

    fun compile(sentence: String): Pair<String, String> {
        val trigger = sentence.trim()
        val name = when {
            trigger.length <= 10 -> trigger
            else -> trigger.take(10) + "…"
        }
        val prompt = "按我的账本执行这个技能：$trigger。\n" +
            "步骤：①先用工具把相关数据查清楚（金额、笔数、时间范围都要有）；" +
            "②再给结论，所有数字必须来自账本，不许编；" +
            "③最后给一条可执行的动作建议（能直接照着做的那种）。\n" +
            "结论最多 5 行，不要复述步骤。"
        return name to prompt
    }
}

class SkillStore(context: Context) {
    private val ctx = context.applicationContext
    private val dao = AppDatabase.getInstance(ctx).skillDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    val list = mutableStateListOf<Skill>()

    init {
        scope.launch {
            dao.observeAll().collect { rows ->
                withContext(Dispatchers.Main) {
                    list.clear()
                    list.addAll(rows.map { it.toSkill() })
                }
            }
        }
        // 内置技能：只在库里没有内置技能时补一次（用户删掉的不会被重新塞回来）
        scope.launch { runCatching { seedBuiltins() } }
    }

    /**
     * 内置技能同步：没有就插入；已有但文案变了就更新文案。
     *
     * 更新时必须保住「启停状态 / 使用次数 / 创建时间」——那些是用户的，不是版本的。
     * 不做这步的话，改一版提示词只有新装用户能拿到，老用户永远停在旧文案上。
     */
    private suspend fun seedBuiltins() {
        val now = System.currentTimeMillis()
        for (s in SkillSeeds.all) {
            val cur = dao.getById(s.id)
            when {
                cur == null -> dao.upsert(s.toEntity(now))
                cur.deleted != 0 -> Unit // 用户删过（内置不允许删，留个兜底）就别硬塞回来
                cur.prompt != s.prompt || cur.desc != s.desc || cur.name != s.name ||
                    cur.route != s.route || cur.icon != s.icon || cur.trigger != s.trigger -> {
                    dao.upsert(
                        s.copy(
                            enabled = cur.enabled != 0, sortOrder = cur.sortOrder,
                            runCount = cur.runCount, lastRunAt = cur.lastRunAt,
                            createdAt = cur.createdAt
                        ).toEntity(now)
                    )
                }
            }
        }
    }

    fun add(name: String, desc: String, prompt: String, trigger: String, icon: String = "✨") {
        if (name.isBlank() || prompt.isBlank()) return
        val now = System.currentTimeMillis()
        val s = Skill(
            id = "sk_" + UUID.randomUUID().toString().replace("-", "").take(10),
            name = name.trim().take(20), icon = icon.take(2), desc = desc.trim().take(60),
            kind = "agent", prompt = prompt.trim(), source = "user",
            trigger = trigger.trim(), sortOrder = 200, createdAt = now
        )
        scope.launch { dao.upsert(s.toEntity(now)) }
    }

    fun remove(id: String) {
        val now = System.currentTimeMillis()
        scope.launch { dao.softDelete(id, now) }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        scope.launch { dao.setEnabled(id, if (enabled) 1 else 0, System.currentTimeMillis()) }
    }

    fun markRun(id: String) {
        scope.launch { runCatching { dao.markRun(id, System.currentTimeMillis()) } }
    }

    /** 导出成可粘贴/可分享的一行文本（JSON），别人导入即得同款技能 */
    fun exportText(s: Skill): String = json.encodeToString(
        SkillShare(
            name = s.name, icon = s.icon, desc = s.desc, kind = s.kind,
            route = s.route, prompt = s.prompt, trigger = s.trigger, from = "闪记技能"
        )
    )

    /** 导入分享技能：失败返回 null（调用方给提示），成功返回技能名 */
    fun importText(text: String): String? = runCatching {
        val share = json.decodeFromString(SkillShare.serializer(), text.trim())
        if (share.name.isBlank() || (share.prompt.isBlank())) return null
        val now = System.currentTimeMillis()
        val s = Skill(
            id = "sk_" + UUID.randomUUID().toString().replace("-", "").take(10),
            name = share.name.trim().take(20), icon = share.icon.ifBlank { "✨" }.take(2),
            desc = share.desc.trim().take(60), kind = "agent",
            prompt = share.prompt.trim(), source = "shared",
            trigger = share.trigger.trim(), sortOrder = 300, createdAt = now
        )
        scope.launch { dao.upsert(s.toEntity(now)) }
        s.name
    }.getOrNull()
}

@Serializable
data class SkillShare(
    val name: String = "",
    val icon: String = "✨",
    val desc: String = "",
    val kind: String = "agent",
    val route: String = "",
    val prompt: String = "",
    val trigger: String = "",
    val from: String = ""
)

private fun SkillEntity.toSkill(): Skill = Skill(
    id = id, name = name, icon = icon, desc = desc, kind = kind, route = route,
    prompt = prompt, source = source, trigger = trigger, enabled = enabled != 0,
    sortOrder = sortOrder, runCount = runCount, lastRunAt = lastRunAt, createdAt = createdAt
)

private fun Skill.toEntity(updatedAt: Long): SkillEntity = SkillEntity(
    id = id, name = name, icon = icon, desc = desc, kind = kind, route = route,
    prompt = prompt, source = source, trigger = trigger,
    enabled = if (enabled) 1 else 0, sortOrder = sortOrder, runCount = runCount,
    lastRunAt = lastRunAt, createdAt = createdAt, updatedAt = updatedAt, deleted = 0
)