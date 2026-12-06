package com.shanji.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AppStore
import com.shanji.app.data.Skill
import com.shanji.app.data.SkillCompiler
import com.shanji.app.ui.theme.Green
import com.shanji.app.ui.theme.Red

/**
 * Agent 技能页（v1.29，调研 §三 机会 5）。
 *
 * 一个技能 = 一句话触发 → 一键跑完的流程：
 * - 页面型（月度复盘 / 订阅体检 / 导入后对账）：点「运行」直接进专用页，零等待；
 * - 提示词型：点「运行」切到 AI 页自动发出提示词，由服务端 tool loop 多步跑。
 *
 * 技能可导出成一行文本（JSON）发给别人，别人粘贴导入即得同款 —— 这是"技能可分享"的最小闭环，
 * 不做市场/审核/账号体系：分享成本比社区冷启动低得多，也不会把工具变成导流渠道。
 */
@Composable
fun SkillScreen(
    onBack: () -> Unit,
    onRunPage: (String) -> Unit,
    onRunAgent: (String) -> Unit
) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val store = AppStore.skills
    val skills = store.list

    var showAdd by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var sentence by remember { mutableStateOf("") }
    var importText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<Skill?>(null) }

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

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
            }
            Text(
                "Agent 技能",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { showAdd = true }) {
                Icon(Icons.Filled.Add, "新建技能")
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp)) {
                Text(
                    "技能 = 一句话触发 + 一条可执行流程。点「运行」它就自己去查账、算数、给结论。",
                    fontSize = 12.sp, lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "自己建的技能、别人分享的技能，都可以在这里导入导出。",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = { showImport = true }) {
                        Text("导入技能", fontSize = 13.sp)
                    }
                    TextButton(onClick = { showAdd = true }) {
                        Text("一句话新建", fontSize = 13.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        if (skills.isEmpty()) {
            Text(
                "还没有技能（内置技能正在装载）",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 24.dp)
            )
        }

        skills.forEach { s ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s.icon, fontSize = 20.sp)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(s.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                if (s.source == "shared") {
                                    Text(
                                        "  分享",
                                        fontSize = 10.sp,
                                        color = Green
                                    )
                                }
                            }
                            Text(
                                if (s.kind == "page") "一键页 · 直接出结果" else "AI 多步执行",
                                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (s.enabled) {
                            TextButton(onClick = {
                                store.markRun(s.id)
                                if (s.kind == "page") onRunPage(s.route) else onRunAgent(s.prompt)
                            }) { Text("运行", fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                        } else {
                            Text("已停用", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (s.desc.isNotBlank()) {
                        Text(
                            s.desc, fontSize = 12.sp, lineHeight = 17.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                    if (s.trigger.isNotBlank() && s.kind == "agent") {
                        Text(
                            "触发条件：${s.trigger}", fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        if (s.runCount > 0) {
                            Text(
                                "用过 ${s.runCount} 次",
                                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.CenterVertically).weight(1f)
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        TextButton(onClick = { store.setEnabled(s.id, !s.enabled) }) {
                            Text(if (s.enabled) "停用" else "启用", fontSize = 12.sp)
                        }
                        TextButton(onClick = { export(s) }) { Text("导出", fontSize = 12.sp) }
                        if (s.source != "builtin") {
                            TextButton(onClick = { deleteTarget = s }) {
                                Text("删除", fontSize = 12.sp, color = Red)
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(30.dp))
    }

    if (showAdd) {
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("一句话新建技能", fontSize = 16.sp) },
            text = {
                Column {
                    Text(
                        "说清「什么时候、要做什么」，它会变成一条可执行流程。",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = sentence,
                        onValueChange = { sentence = it },
                        placeholder = { Text("例：以后每笔超过 200 的餐饮都标给我看", fontSize = 13.sp) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = sentence.isNotBlank(),
                    onClick = {
                        val (name, prompt) = SkillCompiler.compile(sentence)
                        store.add(name = name, desc = sentence.trim().take(60), prompt = prompt, trigger = sentence)
                        sentence = ""; showAdd = false
                    }
                ) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("取消") } }
        )
    }

    if (showImport) {
        AlertDialog(
            onDismissRequest = { showImport = false },
            title = { Text("导入技能", fontSize = 16.sp) },
            text = {
                Column {
                    Text(
                        "粘贴别人分享的技能文本（一行 JSON），导入后就是你的。",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = importText,
                        onValueChange = { importText = it },
                        placeholder = { Text("{\"name\":\"…\"}", fontSize = 12.sp) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = importText.isNotBlank(),
                    onClick = {
                        val ok = store.importText(importText) != null
                        importText = ""; showImport = false
                        android.widget.Toast.makeText(
                            ctx, if (ok) "技能已导入" else "这段文本不是技能", android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                ) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { showImport = false }) { Text("取消") } }
        )
    }

    deleteTarget?.let { t ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除技能", fontSize = 16.sp) },
            text = { Text("删除「${t.name}」？内置技能不能删，自建的删了就没了。", fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = { store.remove(t.id); deleteTarget = null }) {
                    Text("删除", color = Red)
                }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } }
        )
    }
}

/** 供其他地方复用的入口判断：这条路是不是本 App 的页面型技能目标 */
fun isKnownSkillRoute(route: String): Boolean =
    route in setOf("monthly_review", "recurring", "reconcile")

/** 技能页里运行提示词型技能时需要的跳转回调（MainActivity 注入，走 AI 页自动发送） */
typealias RunSkillAgent = (prompt: String) -> Unit

@Suppress("unused")
private fun noop(ctx: Context) = Unit