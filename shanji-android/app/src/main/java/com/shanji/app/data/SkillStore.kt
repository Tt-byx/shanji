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
    val createdAt: Long = System.currentTimeMillis(),
    /** 每天自动执行的时刻；-1 = 未设定时（页面型技能恒为 -1） */
    val schedHour: Int = -1,
    val schedMinute: Int = 0
)

/**
 * 编辑/新建技能的表单草稿（v1.36）。
 *
 * 为什么单独一个 data class：编辑与新建复用同一张表单，UI 只持有草稿，
 * 落库时由 [SkillStore] 统一保住 runCount / lastRunAt / createdAt 这些用户数据。
 */
data class SkillDraft(
    val id: String? = null,
    val name: String = "",
    val icon: String = "✨",
    val desc: String = "",
    val kind: String = "agent",
    val route: String = "",
    val prompt: String = "",
    val trigger: String = "",
    val source: String = "user"
)

/** 页面型技能的目标页：这些 route 在本版本里存在，导入时才允许建成 page */
fun isKnownSkillRoute(route: String): Boolean =
    route in setOf("monthly_review", "recurring", "reconcile")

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
 * 技能市场：现成模板，一键加到「我的技能」。
 *
 * 为什么市场只做「内置模板列表」而不做在线市场：模板的提示词就是本地账本上的几条固定分析，
 * 离线可用、可审计（用户能直接读到它会查什么）；上在线市场要先有审核、版本和账号体系，
 * 对当前阶段是纯成本。加进来的技能 == 用户自建技能，能改能停用能删除，不做特殊锁定。
 *
 * 与 [SkillSeeds] 的区别只在 source（market）和排序段（250）：内置技能不允许删，
 * 市场技能是用户自己加的，必须能删，所以不能混进 builtin。
 */
object SkillMarket {

    /**
     * 模板提示词统一收口：约束和内置 agent 技能一致。
     * 定时执行没人盯着，模型若不结题会拿到空回复（只能发一条空通知），
     * 所以「工具最多 2 次 + 最后必须给文字结论」这两条在定时场景下比手动更硬。
     */
    private fun agent(
        id: String, name: String, icon: String, desc: String, prompt: String, trigger: String
    ) = Skill(
        id = id, name = name, icon = icon, desc = desc, kind = "agent",
        prompt = prompt + "\n要求：工具调用最多 2 次；无论数据是否齐全，最后必须用文字给出结论（别只调工具就结束）。",
        source = "market", trigger = trigger, sortOrder = 250
    )

    val all: List<Skill> = listOf(
        agent(
            "mk_week_review", "每周消费复盘", "📊",
            "按上周支出、环比上周、最大分类，给 3 条可执行的节省项",
            "做一次每周消费复盘。先查上周（周一到周日）的总支出、笔数，和再前一周对比，" +
                "再按分类列出上周花得最多的 3 类；然后给出 3 条具体可执行的节省项" +
                "（每条要指明砍哪一类、大概能省多少）。不要罗列流水，数字必须来自账本。",
            "每周日晚上给我复盘一下这周花了多少"
        ),
        agent(
            "mk_bill_anomaly", "账单异常体检", "🔍",
            "找出本月金额明显偏离历史同类均值的账单，逐笔解释为什么可疑",
            "做一次账单异常体检。查本月每一笔支出，和该商户（或同类目）过去 6 个月的平均金额比较，" +
                "把明显偏高（比如超过历史均值 3 倍、或金额突然多一个零）的账单逐笔列出来，" +
                "说明原金额、历史均值、偏离倍数，并给一句判断（真涨价 / 重复扣款 / 记错金额）。",
            "帮我查查这个月有没有记错的账单"
        ),
        agent(
            "mk_subscription", "订阅续费体检", "🔁",
            "列出近 90 天的自动续费，标注该取消 / 该降档 / 可以保留",
            "做一次订阅续费体检。查近 90 天所有周期扣款（视频会员、云盘、软件、话费套餐等），" +
                "按商户列出扣款金额、周期、最近一次扣款日，判断使用频率值不值（看不出来就说明依据不足），" +
                "最后分成「该取消 / 可降档 / 值得保留」三组，并给出每月能省下的合计金额。",
            "每月查一次有没有白交的订阅"
        ),
        agent(
            "mk_big_spend", "大额支出预警", "⚠",
            "把本月单笔超过上月日均 5 倍的支出逐笔列出，并给判断",
            "做大额支出预警。先算上月平均每天花多少，本月凡是单笔超过这个日均 5 倍的支出，" +
                "逐笔列出日期、商户、金额、分类，并和该分类历史常态对比，给一句判断" +
                "（计划内 / 可疑 / 值得复盘）。最后给一条最该注意的提醒。",
            "这个月有没有花得特别狠的几笔"
        ),
        agent(
            "mk_social_ledger", "人情往来台账", "🧧",
            "统计本月礼金 / 红包 / 请客支出与对象，给出下月预算建议",
            "统计本月的人情往来支出。把礼金、红包、请客吃饭、送礼相关的支出一笔笔找出来，" +
                "按对象（商户/备注里的人名或场合）汇总金额与次数，给出本月合计；" +
                "再根据最近几个月的同样口径，给出下个月这类支出建议预留多少预算。",
            "这个月人情花了多少，下个月该留多少"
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
                            createdAt = cur.createdAt,
                            // 定时是用户设的，内置技能换文案不能把它覆盖成「未设定时」
                            schedHour = cur.schedHour, schedMinute = cur.schedMinute
                        ).toEntity(now)
                    )
                }
            }
        }
    }

    private fun newId(): String = "sk_" + UUID.randomUUID().toString().replace("-", "").take(10)

    /**
     * 新建技能（一句话 / 表单）。名称与提示词为空时不落库，返回 null 让 UI 提示。
     * 返回的是内存对象：调用方可以立刻拿到 id 做后续定位，不必等 Room 观察流回灌。
     */
    fun create(draft: SkillDraft): Skill? {
        val name = draft.name.trim()
        val prompt = draft.prompt.trim()
        if (name.isBlank() || prompt.isBlank()) return null
        val now = System.currentTimeMillis()
        val s = Skill(
            id = newId(), name = name.take(20),
            icon = draft.icon.ifBlank { "✨" }.take(2),
            desc = draft.desc.trim().take(60).ifBlank { prompt.take(60) },
            kind = "agent", prompt = prompt, source = "user",
            trigger = draft.trigger.trim(), sortOrder = 200, createdAt = now
        )
        scope.launch { dao.upsert(s.toEntity(now)) }
        return s
    }

    /**
     * 保存编辑。只改文案四件套，运行次数 / 上次运行 / 创建时间 / 定时 / 来源全部沿用原行。
     *
     * 内置技能拒绝写入：seedBuiltins 每次启动都会按内置文案覆盖，允许编辑只会让用户
     * 改完下次打开又变回去；想改内置技能走「复制为我的技能」。
     */
    fun update(draft: SkillDraft) {
        val id = draft.id ?: return
        val cur = list.firstOrNull { it.id == id } ?: return
        if (cur.source == "builtin") return
        val name = draft.name.trim()
        val prompt = draft.prompt.trim()
        if (name.isBlank() || prompt.isBlank()) return
        val now = System.currentTimeMillis()
        val s = cur.copy(
            name = name.take(20),
            icon = draft.icon.ifBlank { cur.icon }.take(2),
            desc = draft.desc.trim().take(60).ifBlank { cur.desc },
            prompt = prompt,
            trigger = draft.trigger.trim()
        )
        scope.launch { dao.upsert(s.toEntity(now)) }
    }

    /** 把内置 / 模板技能复制成自己的可编辑副本；同名副本自动加序号 */
    fun copyAsUser(s: Skill): Skill? {
        val base = s.name.trim().take(16)
        var name = "$base 副本"
        var i = 2
        while (list.any { it.name.trim() == name }) {
            name = "$base 副本 $i"
            i++
        }
        val now = System.currentTimeMillis()
        val copy = s.copy(
            id = newId(), name = name.take(20), source = "user", sortOrder = 200,
            enabled = true, runCount = 0, lastRunAt = 0, createdAt = now,
            schedHour = -1, schedMinute = 0
        )
        scope.launch { dao.upsert(copy.toEntity(now)) }
        return copy
    }

    /**
     * 从技能市场添加模板：同名（trim 后）已在用就不重复添加，返回 false 让 UI 提示。
     *
     * 判重读内存里的 [list]（Room 观察流实时同步）而不是查库：点击回调要同步拿布尔值去弹 Toast，
     * 做成 suspend 就得把整个点击链改成协程，收益为零。竞态窗口只有连点两下的几十毫秒，可接受。
     * id 沿用模板 id：用户删掉（软删）后再添加会命中同一主键 REPLACE，等于把这条恢复，不会留僵尸行。
     */
    fun addFromMarket(s: Skill): Boolean {
        val name = s.name.trim()
        if (name.isBlank() || s.prompt.isBlank()) return false
        if (list.any { it.name.trim() == name }) return false
        val now = System.currentTimeMillis()
        val row = s.copy(
            id = if (s.id.isBlank()) "sk_" + UUID.randomUUID().toString().replace("-", "").take(10) else s.id,
            name = name.take(20), source = "market", sortOrder = 250, createdAt = now
        )
        scope.launch { dao.upsert(row.toEntity(now)) }
        return true
    }

    fun remove(id: String) {
        val now = System.currentTimeMillis()
        scope.launch {
            dao.softDelete(id, now)
            // v1.38：删除后必须重排闹钟。软删行不在 listAll() 里，调度器的 cancel 扫不到它，
            // 残留闹钟会每天准点唤醒进程、再查库发现已删才退出（白耗电）。
            runCatching { SkillScheduler.rescheduleAsync(ctx) }
        }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        scope.launch {
            dao.setEnabled(id, if (enabled) 1 else 0, System.currentTimeMillis())
            // 关掉的技能同样要撤掉闹钟
            if (!enabled) runCatching { SkillScheduler.rescheduleAsync(ctx) }
        }
    }

    /**
     * 设定 / 关闭每天自动执行（[hour] < 0 表示关闭）。
     *
     * 为什么是 suspend 而不是像上面几个方法那样自己开 scope：调用方改完必须紧接着重排闹钟，
     * 顺序不能含糊——先落库再扫描，闹钟才排得对；自己开 scope 的话 reschedule 可能先跑、读到旧值。
     */
    suspend fun setSchedule(id: String, hour: Int, minute: Int) {
        val h = if (hour in 0..23) hour else -1
        val m = if (h >= 0 && minute in 0..59) minute else 0
        dao.setSchedule(id, h, m, System.currentTimeMillis())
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

    /** 导入分享技能：失败返回 null（调用方给提示），成功返回落库的技能 */
    fun importText(text: String): Skill? = runCatching {
        val share = json.decodeFromString(SkillShare.serializer(), text.trim())
        if (share.name.isBlank()) return null
        // 页面型必须命中本版本存在的目标页；否则按提示词型导入，提示词为空就判失败。
        // v1.36 之前页面型技能导出后 prompt 为空，导入一律被拒——分享闭环在这里是断的。
        val asPage = share.kind == "page" && isKnownSkillRoute(share.route)
        if (!asPage && share.prompt.isBlank()) return null
        val now = System.currentTimeMillis()
        val s = Skill(
            id = newId(), name = share.name.trim().take(20),
            icon = share.icon.ifBlank { "✨" }.take(2),
            desc = share.desc.trim().take(60),
            kind = if (asPage) "page" else "agent",
            route = if (asPage) share.route else "",
            prompt = if (asPage) "" else share.prompt.trim(),
            source = "shared", trigger = share.trigger.trim(),
            sortOrder = 300, createdAt = now
        )
        scope.launch { dao.upsert(s.toEntity(now)) }
        s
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
    sortOrder = sortOrder, runCount = runCount, lastRunAt = lastRunAt, createdAt = createdAt,
    schedHour = schedHour, schedMinute = schedMinute
)

private fun Skill.toEntity(updatedAt: Long): SkillEntity = SkillEntity(
    id = id, name = name, icon = icon, desc = desc, kind = kind, route = route,
    prompt = prompt, source = source, trigger = trigger,
    enabled = if (enabled) 1 else 0, sortOrder = sortOrder, runCount = runCount,
    lastRunAt = lastRunAt, createdAt = createdAt, updatedAt = updatedAt, deleted = 0,
    schedHour = schedHour, schedMinute = schedMinute
)