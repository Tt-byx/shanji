package com.shanji.app.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AppStore
import com.shanji.app.data.Skill
import com.shanji.app.data.SkillCompiler
import com.shanji.app.data.SkillDraft
import com.shanji.app.data.SkillMarket
import com.shanji.app.data.SkillScheduler
import com.shanji.app.data.isKnownSkillRoute
import com.shanji.app.ui.common.IosAlert
import com.shanji.app.ui.common.IosBackTitle
import com.shanji.app.ui.common.IosDivider
import com.shanji.app.ui.common.IosFormSheetOverlay
import com.shanji.app.ui.common.IosGroup
import com.shanji.app.ui.common.IosRow
import com.shanji.app.ui.common.IosSearchField
import com.shanji.app.ui.common.IosSectionHeader
import com.shanji.app.ui.common.IosSegmented
import com.shanji.app.ui.common.IosSwitchRow
import com.shanji.app.ui.common.IosTextArea
import com.shanji.app.ui.common.IosTextFieldRow
import com.shanji.app.ui.common.IosWheel
import com.shanji.app.ui.theme.Green
import com.shanji.app.ui.theme.Primary
import com.shanji.app.ui.theme.Red
import kotlinx.coroutines.launch

/**
 * Agent 技能页（v1.36 重构）。
 *
 * 一个技能 = 一句话触发 → 一键跑完的流程：
 * - 页面型（月度复盘 / 订阅体检 / 导入后对账）：点运行直接进专用页，零等待；
 * - 提示词型：点运行进入这条技能的固定会话，由服务端 tool loop 多步跑。
 *
 * 为什么改成「分组列表 + 详情」：技能是有状态的东西（启停、定时、用过几次、上次结论），
 * 旧版把五个文字按钮摊在卡片上，既看不出状态，也改不了提示词；现在列表只给状态与运行，
 * 其余收进详情，编辑走同一张表单。
 */
@Composable
fun SkillScreen(
    onBack: () -> Unit,
    onRunPage: (String) -> Unit,
    onRunAgent: (skillId: String, name: String, prompt: String) -> Unit,
    onOpenSkillChat: (skillId: String, name: String) -> Unit = { _, _ -> }
) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val store = AppStore.skills
    val skills = store.list
    val uiScope = rememberCoroutineScope()

    var filter by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }
    var detailId by remember { mutableStateOf<String?>(null) }
    var editorDraft by remember { mutableStateOf<SkillDraft?>(null) }
    var editorIsNew by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<Skill?>(null) }
    var schedTarget by remember { mutableStateOf<Skill?>(null) }

    fun toast(text: String) {
        Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show()
    }

    fun startRun(s: Skill) {
        if (!s.enabled) {
            toast("「${s.name}」已停用")
            return
        }
        store.markRun(s.id)
        if (s.kind == "page") {
            if (isKnownSkillRoute(s.route)) onRunPage(s.route) else toast("目标页不可用")
        } else {
            onRunAgent(s.id, s.name, s.prompt)
        }
    }

    fun openNew() {
        editorDraft = SkillDraft(icon = "✨")
        editorIsNew = true
    }

    fun openEdit(s: Skill) {
        editorDraft = SkillDraft(
            id = s.id, name = s.name, icon = s.icon, desc = s.desc,
            kind = s.kind, route = s.route, prompt = s.prompt,
            trigger = s.trigger, source = s.source
        )
        editorIsNew = false
    }

    fun export(s: Skill) {
        val text = store.exportText(s)
        clipboard.setText(AnnotatedString(text))
        runCatching {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            ctx.startActivity(Intent.createChooser(send, "分享技能").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    val q = query.trim()
    val filtered = skills.filter { s ->
        val hitFilter = when (filter) {
            1 -> s.kind == "page"
            2 -> s.kind == "agent"
            3 -> s.schedHour in 0..23
            else -> true
        }
        hitFilter && (
            q.isBlank() || (s.name + s.desc + s.trigger + s.prompt).contains(q, ignoreCase = true)
            )
    }
    val marketVisible = SkillMarket.all.filter { m ->
        q.isBlank() || (m.name + m.desc).contains(q, ignoreCase = true)
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
    ) {
        Box(Modifier.padding(horizontal = 8.dp)) {
            IosBackTitle("Agent 技能", onBack) {
                Box(
                    Modifier.size(44.dp).clickable(role = Role.Button) { openNew() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Add, contentDescription = "新建技能",
                        tint = Primary, modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Box(Modifier.padding(horizontal = 16.dp)) {
            IosSegmented(listOf("全部", "一键", "AI", "定时"), filter) { filter = it }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.padding(horizontal = 16.dp)) {
            IosSearchField(query, "搜索技能", { query = it })
        }

        IosSectionHeader("我的技能")
        IosGroup {
            when {
                skills.isEmpty() -> {
                    IosRow("新建技能", chevron = true, onClick = { openNew() })
                }
                filtered.isEmpty() -> {
                    IosRow(
                        "没有匹配的技能",
                        titleColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                else -> filtered.forEachIndexed { i, s ->
                    if (i > 0) IosDivider()
                    IosRow(
                        title = s.name,
                        subtitle = subtitleOf(s),
                        leading = { SkillIcon(s.icon) },
                        trailing = { SkillTrailing(s) { startRun(s) } },
                        onClick = { detailId = s.id }
                    )
                }
            }
            // 导入常驻在列表末端：列表非空时也要有入口，不能只在空态出现
            IosDivider()
            IosRow("导入技能", chevron = true, onClick = { showImport = true })
        }

        IosSectionHeader("模板")
        IosGroup {
            if (marketVisible.isEmpty()) {
                IosRow(
                    "没有匹配的模板",
                    titleColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                marketVisible.forEachIndexed { i, m ->
                    val added = skills.any { it.name.trim() == m.name.trim() }
                    if (i > 0) IosDivider()
                    IosRow(
                        title = m.name,
                        subtitle = m.desc,
                        leading = { SkillIcon(m.icon) },
                        trailing = {
                            if (added) {
                                Text("✓", fontSize = 17.sp, color = Green)
                            } else {
                                Icon(
                                    Icons.Filled.Add, contentDescription = null,
                                    tint = Primary, modifier = Modifier.size(18.dp)
                                )
                            }
                        },
                        onClick = {
                            if (added) {
                                toast("已经在用了")
                            } else if (store.addFromMarket(m)) {
                                toast("已添加「${m.name}」")
                            } else {
                                toast("已经在用了")
                            }
                        }
                    )
                }
            }
        }

        Spacer(Modifier.height(96.dp))
    }

    // ---------------- 详情 ----------------
    val detail = detailId?.let { id -> skills.firstOrNull { it.id == id } }
    if (detail != null) {
        val canEdit = detail.source != "builtin"
        IosFormSheetOverlay(
            title = detail.name,
            onDismiss = { detailId = null },
            trailingText = if (canEdit) "编辑" else null,
            onTrailing = { openEdit(detail) }
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                IosSectionHeader("概览")
                IosGroup {
                    IosSwitchRow("启用", detail.enabled) { on ->
                        store.setEnabled(detail.id, on)
                    }
                    IosDivider()
                    IosRow("类型", value = if (detail.kind == "page") "一键页" else "AI 多步")
                    IosDivider()
                    IosRow("来源", value = sourceLabel(detail.source))
                    if (detail.runCount > 0) {
                        IosDivider()
                        IosRow("使用", value = "${detail.runCount} 次 · ${ago(detail.lastRunAt)}")
                    }
                }

                if (detail.trigger.isNotBlank()) {
                    IosSectionHeader("触发词")
                    IosGroup {
                        IosTextArea(
                            detail.trigger, "", {}, minHeight = 0.dp, readOnly = true
                        )
                    }
                }

                if (detail.kind == "agent" && detail.prompt.isNotBlank()) {
                    IosSectionHeader("提示词")
                    IosGroup {
                        IosTextArea(
                            detail.prompt, "", {}, minHeight = 0.dp, readOnly = true
                        )
                    }
                }

                if (detail.kind == "agent") {
                    IosSectionHeader("每天自动执行")
                    IosGroup {
                        IosSwitchRow("定时执行", detail.schedHour in 0..23) { on ->
                            if (on) {
                                schedTarget = detail
                            } else {
                                uiScope.launch {
                                    store.setSchedule(detail.id, -1, 0)
                                    SkillScheduler.rescheduleAsync(ctx)
                                    toast("已关闭定时")
                                }
                            }
                        }
                        if (detail.schedHour in 0..23) {
                            IosDivider()
                            IosRow(
                                "执行时间",
                                value = "${pad2(detail.schedHour)}:${pad2(detail.schedMinute)}",
                                chevron = true
                            ) { schedTarget = detail }
                        }
                    }

                    IosSectionHeader("记录")
                    IosGroup {
                        IosRow("运行记录", value = "${detail.runCount} 次", chevron = true) {
                            detailId = null
                            onOpenSkillChat(detail.id, detail.name)
                        }
                    }
                }

                IosSectionHeader("操作")
                IosGroup {
                    IosRow("立即运行", chevron = true) {
                        detailId = null
                        startRun(detail)
                    }
                    IosDivider()
                    IosRow("导出技能", chevron = true) { export(detail) }
                    if (detail.source == "builtin") {
                        IosDivider()
                        IosRow("复制为我的技能", chevron = true) {
                            val c = store.copyAsUser(detail)
                            toast(if (c != null) "已复制为「${c.name}」" else "复制失败")
                        }
                    }
                    if (canEdit) {
                        IosDivider()
                        IosRow("删除技能", titleColor = Red) {
                            detailId = null
                            deleteTarget = detail
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // ---------------- 新建 / 编辑 ----------------
    editorDraft?.let { draft ->
        var name by remember(draft) { mutableStateOf(draft.name) }
        var icon by remember(draft) { mutableStateOf(draft.icon) }
        var trigger by remember(draft) { mutableStateOf(draft.trigger) }
        var prompt by remember(draft) { mutableStateOf(draft.prompt) }
        var sentence by remember(draft) { mutableStateOf("") }

        IosFormSheetOverlay(
            title = if (editorIsNew) "新建技能" else "编辑技能",
            onDismiss = { editorDraft = null },
            trailingText = if (editorIsNew) "创建" else "保存",
            trailingEnabled = name.isNotBlank() && prompt.isNotBlank(),
            onTrailing = {
                val d = draft.copy(name = name, icon = icon, trigger = trigger, prompt = prompt)
                if (editorIsNew) {
                    val s = store.create(d)
                    toast(if (s != null) "已创建「${s.name}」" else "名称和提示词不能为空")
                } else {
                    store.update(d)
                    toast("已保存")
                }
                editorDraft = null
            }
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                if (editorIsNew) {
                    IosSectionHeader("一句话")
                    IosGroup {
                        IosTextArea(
                            sentence,
                            "例：每笔超过 200 的餐饮都标给我看",
                            { sentence = it },
                            minHeight = 96.dp
                        )
                        IosDivider()
                        IosRow("生成提示词", chevron = true) {
                            if (sentence.isBlank()) {
                                toast("先写一句话")
                            } else {
                                val (n, p) = SkillCompiler.compile(sentence)
                                name = n
                                prompt = p
                                trigger = sentence.trim()
                            }
                        }
                    }
                }

                IosSectionHeader("名称与图标")
                IosGroup {
                    IosTextFieldRow("名称", name, "技能名") { name = it.take(20) }
                    IosDivider()
                    IosTextFieldRow("图标", icon, "✨") { icon = it.take(2) }
                }

                IosSectionHeader("触发词")
                IosGroup {
                    IosTextArea(
                        trigger, "一句话触发（可留空）", { trigger = it }, minHeight = 72.dp
                    )
                }

                IosSectionHeader("提示词")
                IosGroup {
                    IosTextArea(
                        prompt, "让 AI 做什么、查哪些数据、结论要什么格式",
                        { prompt = it }, minHeight = 160.dp
                    )
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // ---------------- 导入 ----------------
    if (showImport) {
        IosFormSheetOverlay(
            title = "导入技能",
            onDismiss = { showImport = false },
            trailingText = "导入",
            trailingEnabled = importText.isNotBlank(),
            onTrailing = {
                val s = store.importText(importText)
                importText = ""
                showImport = false
                toast(if (s != null) "已导入「${s.name}」" else "这段文本不是技能")
            }
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                IosSectionHeader("技能文本")
                IosGroup {
                    IosTextArea(
                        importText, "{\"name\":\"…\"}", { importText = it }, minHeight = 180.dp
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // ---------------- 定时（滚轮） ----------------
    schedTarget?.let { s ->
        val nowCal = java.util.Calendar.getInstance()
        var hour by remember(s.id) {
            mutableStateOf(if (s.schedHour in 0..23) s.schedHour else nowCal.get(java.util.Calendar.HOUR_OF_DAY))
        }
        var minute by remember(s.id) {
            mutableStateOf(if (s.schedHour in 0..23) s.schedMinute else 0)
        }
        val hours = remember { (0..23).map { pad2(it) } }
        val minutes = remember { (0..59).map { pad2(it) } }

        IosFormSheetOverlay(
            title = "每天执行「${s.name}」",
            onDismiss = { schedTarget = null },
            trailingText = "保存",
            onTrailing = {
                schedTarget = null
                uiScope.launch {
                    store.setSchedule(s.id, hour, minute)
                    SkillScheduler.rescheduleAsync(ctx)
                    toast("每天 ${pad2(hour)}:${pad2(minute)} 自动执行")
                }
            }
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(
                        "小时", fontSize = 13.sp, textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "分钟", fontSize = 13.sp, textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(Modifier.fillMaxWidth()) {
                    Box(Modifier.weight(1f)) { IosWheel(hours, hour) { hour = it } }
                    Box(Modifier.weight(1f)) { IosWheel(minutes, minute) { minute = it } }
                }
                IosSectionHeader("操作")
                IosGroup {
                    IosRow("关闭定时", titleColor = MaterialTheme.colorScheme.onSurfaceVariant) {
                        schedTarget = null
                        uiScope.launch {
                            store.setSchedule(s.id, -1, 0)
                            SkillScheduler.rescheduleAsync(ctx)
                            toast("已关闭定时")
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // ---------------- 删除 ----------------
    deleteTarget?.let { t ->
        IosAlert(
            title = "删除「${t.name}」？",
            confirmText = "删除",
            destructive = true,
            onConfirm = {
                store.remove(t.id)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null }
        )
    }
}

/** 列表行图标：34dp 浅底圆角方块 + 一个 emoji（比图标字体轻，跨设备一致） */
@Composable
private fun SkillIcon(icon: String) {
    Box(
        Modifier.size(34.dp)
            .background(
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                RoundedCornerShape(9.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(icon, fontSize = 18.sp)
    }
}

/** 行尾：启用时是运行按钮（Shortcuts 式），停用时是状态文字 */
@Composable
private fun SkillTrailing(s: Skill, onRun: () -> Unit) {
    if (s.enabled) {
        Box(
            Modifier.size(32.dp).background(Primary, CircleShape)
                .clickable(role = Role.Button, onClick = onRun),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.PlayArrow, contentDescription = "运行",
                tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp)
            )
        }
    } else {
        Text("已停用", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun pad2(n: Int): String = n.toString().padStart(2, '0')

private fun sourceLabel(source: String): String = when (source) {
    "builtin" -> "内置"
    "market" -> "模板"
    "shared" -> "分享"
    else -> "自建"
}

/** 相对时间：列表里只给「几分钟前 / 几天前」，不铺完整时间戳 */
private fun ago(ts: Long): String {
    if (ts <= 0) return "未运行"
    val diff = System.currentTimeMillis() - ts
    if (diff < 60_000) return "刚刚"
    val min = diff / 60_000
    return when {
        min < 60 -> "${min} 分钟前"
        min < 24 * 60 -> "${min / 60} 小时前"
        min < 7 * 24 * 60 -> "${min / (24 * 60)} 天前"
        else -> {
            val cal = java.util.Calendar.getInstance().apply { timeInMillis = ts }
            "${cal.get(java.util.Calendar.MONTH) + 1} 月 ${cal.get(java.util.Calendar.DAY_OF_MONTH)} 日"
        }
    }
}

/** 列表副标题：状态一眼可读，顺序按「是否在跑 → 何时跑 → 用过几次」 */
private fun subtitleOf(s: Skill): String {
    val parts = mutableListOf(if (s.kind == "page") "一键页" else "AI 多步")
    if (!s.enabled) parts.add(0, "已停用")
    if (s.schedHour in 0..23) parts += "每天 ${pad2(s.schedHour)}:${pad2(s.schedMinute)}"
    if (s.runCount > 0) parts += "用过 ${s.runCount} 次 · ${ago(s.lastRunAt)}"
    return parts.joinToString(" · ")
}