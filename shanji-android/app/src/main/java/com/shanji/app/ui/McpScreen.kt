package com.shanji.app.ui

import android.widget.Toast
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.SyncManager
import com.shanji.app.data.net.ApiFactory
import com.shanji.app.data.net.McpTokenCreated
import com.shanji.app.data.net.McpTokenItem
import com.shanji.app.data.net.McpUpstreamItem
import com.shanji.app.data.net.McpUpstreamReq
import com.shanji.app.data.net.McpTokenReq
import kotlinx.coroutines.launch

/**
 * v1.27 MCP 接入页（调研 §三 机会 1 形态 A 的客户端半边）。
 *
 * 服务端已有 `/mcp`（streamable-http + sjm_ token）。这页负责：
 * ① 生成 / 吊销接入 token（明文只显示一次）；
 * ② 给 Claude Code / Cursor / Claude Desktop 三份可粘贴的配置；
 * ③ 说清楚边界：外部 Agent 写账走云同步，手机下次同步才可见；token 只代表当前账号。
 */
@Composable
fun McpScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val logged = remember { SyncManager.isLoggedIn(ctx) }

    var tokens by remember { mutableStateOf<List<McpTokenItem>>(emptyList()) }
    var created by remember { mutableStateOf<McpTokenCreated?>(null) }
    var showLabel by remember { mutableStateOf(false) }
    var label by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    // v1.27.2 外部 MCP server（闪记 Agent 调外部工具）
    var upstreams by remember { mutableStateOf<List<McpUpstreamItem>>(emptyList()) }
    var showUp by remember { mutableStateOf(false) }
    var upName by remember { mutableStateOf("") }
    var upUrl by remember { mutableStateOf("") }
    var upToken by remember { mutableStateOf("") }
    // v1.31 D7：只读开关默认开。
    // v1.33：支持 MCP 标准的 per-tool 只读声明（tools/list 里的 annotations.readOnlyHint）——
    // 上游标为可写时，只有工具自己声明只读的才会下发给 AI，比只看上游粒度更准。
    var upReadOnly by remember { mutableStateOf(true) }
    var upBusy by remember { mutableStateOf(false) }
    var upTest by remember { mutableStateOf<String?>(null) }

    fun bearer(): String = "Bearer " + (SyncManager.token(ctx) ?: "")

    fun refresh() {
        if (!logged) return
        scope.launch {
            runCatching { ApiFactory.mcp(ctx).listTokens(bearer()) }
                .onSuccess { if (it.code == 0) tokens = it.data ?: emptyList() }
        }
    }

    fun refreshUp() {
        if (!logged) return
        scope.launch {
            runCatching { ApiFactory.mcp(ctx).listUpstreams(bearer()) }
                .onSuccess { if (it.code == 0) upstreams = it.data ?: emptyList() }
        }
    }

    LaunchedEffect(Unit) { refresh() }
    LaunchedEffect(Unit) { refreshUp() }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = MaterialTheme.colorScheme.onSurface)
            }
            Text("MCP 接入", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        }

        if (!logged) {
            Spacer(Modifier.height(30.dp))
            Text(
                "先登录云同步账号，才能给外部 Agent 开接入 token。\n" +
                    "MCP 走的是你的云同步账本，未登录时没有可开放的数据。",
                fontSize = 13.sp, lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(80.dp))
            return@Column
        }

        Text(
            "把闪记接进 Claude Code / Cursor：它们能查账、记账、改分类。\n" +
                "写操作走云同步，手机下次同步就能看到。",
            fontSize = 12.sp, lineHeight = 18.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))

        // 生成入口
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("接入令牌", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "令牌等同密码。每台设备/每个客户端建议各建一枚，不用就吊销。",
                    fontSize = 11.sp, lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Button(onClick = { label = ""; showLabel = true }, enabled = !busy) {
                    Text(if (busy) "生成中…" else "生成新令牌")
                }
            }
        }

        // 新生成的 token + 配置片段
        created?.let { c ->
            Spacer(Modifier.height(12.dp))
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("令牌（只显示这一次）", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(c.token, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(c.token))
                        Toast.makeText(ctx, "已复制", Toast.LENGTH_SHORT).show()
                    }) { Text("复制令牌") }
                    HorizontalDivider(color = MaterialTheme.colorScheme.background)
                    Spacer(Modifier.height(8.dp))
                    Text("端点", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(c.endpoint, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(12.dp))
                    Text("Claude Code", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    SnippetBlock(c.snippets.claudeCode) {
                        clipboard.setText(AnnotatedString(c.snippets.claudeCode)); toast(ctx, "已复制")
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Cursor（~/.cursor/mcp.json）", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    SnippetBlock(c.snippets.cursor) {
                        clipboard.setText(AnnotatedString(c.snippets.cursor)); toast(ctx, "已复制")
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Claude Desktop（走 mcp-remote 代理）", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    SnippetBlock(c.snippets.claudeDesktop) {
                        clipboard.setText(AnnotatedString(c.snippets.claudeDesktop)); toast(ctx, "已复制")
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("已生成的令牌", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                if (tokens.isEmpty()) {
                    Text("还没有令牌", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    tokens.forEachIndexed { i, t ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.background)
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    (t.label.ifBlank { "未命名" }) + if (t.revoked) "（已吊销）" else "",
                                    fontSize = 13.sp, fontWeight = FontWeight.Medium
                                )
                                Text(
                                    "尾号 ${t.id.take(6)} · 建于 ${fmtDay(t.createdAt)}" +
                                        if (t.lastUsedAt > 0) " · 最近 ${fmtDay(t.lastUsedAt)}" else " · 未使用",
                                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (!t.revoked) {
                                TextButton(onClick = {
                                    scope.launch {
                                        busy = true
                                        runCatching { ApiFactory.mcp(ctx).revokeToken(bearer(), t.id) }
                                            .onSuccess { toast(ctx, if (it.code == 0) "已吊销" else it.message) }
                                            .onFailure { toast(ctx, "吊销失败：${it.message}") }
                                        busy = false
                                        refresh()
                                    }
                                }) { Text("吊销", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("外部工具（MCP Client）", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "登记外部 MCP server 后，闪记 Agent 可以在对话里调用它们的工具。只在你发起对话时读取。",
                    fontSize = 11.sp, lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                if (upstreams.isEmpty()) {
                    Text("还没有外部服务", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    upstreams.forEachIndexed { i, u ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.background)
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    u.name + if (u.readOnly) "  🔒只读" else "  ⚠可写",
                                    fontSize = 13.sp, fontWeight = FontWeight.Medium
                                )
                                Text(u.url, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = {
                                scope.launch {
                                    upTest = "测试中…"
                                    runCatching { ApiFactory.mcp(ctx).testUpstream(bearer(), u.id) }
                                        .onSuccess {
                                            upTest = if (it.code == 0 && it.data != null) {
                                                val d = it.data
                                                when {
                                                    !d.ok -> "失败：" + d.error.ifBlank { it.message }
                                                    else -> {
                                                        val parts = mutableListOf(
                                                            if (d.count == 0) "可用：0 个工具" else "可用：${d.count} 个工具"
                                                        )
                                                        if (d.hint.isNotBlank()) parts += d.hint
                                                        if (d.tripped.isNotEmpty()) {
                                                            parts += "已熔断 ${d.tripped.size} 个（成功率过低）"
                                                        }
                                                        val hinted = d.toolDetails.count { it.readOnlyHint }
                                                        if (hinted > 0) parts += "其中 $hinted 个由工具自带只读声明"
                                                        parts.joinToString("；")
                                                    }
                                                }
                                            } else "失败：${it.message}"
                                        }
                                        .onFailure { upTest = "失败：${it.message}" }
                                }
                            }) { Text("测试", fontSize = 12.sp) }
                            TextButton(onClick = {
                                scope.launch {
                                    runCatching { ApiFactory.mcp(ctx).removeUpstream(bearer(), u.id) }
                                        .onSuccess { refreshUp() }
                                }
                            }) { Text("删除", color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                        }
                    }
                }
                upTest?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(6.dp))
                Button(onClick = {
                    upName = ""; upUrl = ""; upToken = ""; upReadOnly = true; showUp = true
                }) { Text("登记外部 MCP 服务") }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            "安全边界：token 只代表当前账号，可随时吊销；服务端只存哈希。\n" +
                "外部 Agent 的写操作和 App 内一样进账本，不做「绕过校验」的捷径。",
            fontSize = 11.sp, lineHeight = 17.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(80.dp))
    }

    if (showLabel) {
        AlertDialog(
            onDismissRequest = { if (!busy) showLabel = false },
            title = { Text("生成接入令牌") },
            text = {
                Column {
                    Text("给这枚令牌起个名字，方便以后认出是哪台设备。", fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it },
                        label = { Text("名称（可留空）") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            runCatching {
                                ApiFactory.mcp(ctx).createToken(bearer(), McpTokenReq(label.trim()))
                            }.onSuccess {
                                if (it.code == 0 && it.data != null) {
                                    created = it.data
                                    showLabel = false
                                    refresh()
                                } else {
                                    toast(ctx, it.message)
                                }
                            }.onFailure { toast(ctx, "生成失败：${it.message}") }
                            busy = false
                        }
                    }
                ) { Text(if (busy) "生成中…" else "生成") }
            },
            dismissButton = { TextButton(onClick = { showLabel = false }) { Text("取消") } }
        )
    }

    if (showUp) {
        AlertDialog(
            onDismissRequest = { if (!upBusy) showUp = false },
            title = { Text("登记外部 MCP 服务") },
            text = {
                Column {
                    OutlinedTextField(
                        value = upName, onValueChange = { upName = it },
                        label = { Text("名称，如 weather") }, singleLine = true
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = upUrl, onValueChange = { upUrl = it },
                        label = { Text("MCP 端点 URL") }, singleLine = true
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = upToken, onValueChange = { upToken = it },
                        label = { Text("Authorization token（可留空）") }, singleLine = true
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Switch(
                            checked = upReadOnly,
                            onCheckedChange = { upReadOnly = it }
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("只读（推荐）", fontSize = 13.sp)
                            Text(
                                if (upReadOnly) "该上游的工具都会下发给 AI（按只读对待）；写类工具默认不下发。"
                                else "⚠ 上游标为可写：只有自带 readOnlyHint=true 的工具会下发，其余一律不下发。",
                                fontSize = 11.sp, lineHeight = 15.sp,
                                color = if (upReadOnly) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !upBusy, onClick = {
                    scope.launch {
                        upBusy = true
                        runCatching {
                            ApiFactory.mcp(ctx).addUpstream(
                                bearer(),
                                McpUpstreamReq(upName.trim(), upUrl.trim(), upToken.trim(), upReadOnly)
                            )
                        }.onSuccess {
                            if (it.code == 0) { showUp = false; refreshUp() } else toast(ctx, it.message)
                        }.onFailure { toast(ctx, "登记失败：${it.message}") }
                        upBusy = false
                    }
                }) { Text(if (upBusy) "保存中…" else "保存") }
            },
            dismissButton = { TextButton(onClick = { showUp = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun SnippetBlock(text: String, onCopy: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Text(
            text, fontSize = 11.sp, lineHeight = 16.sp, fontFamily = FontFamily.Monospace,
            modifier = Modifier.fillMaxWidth().background(
                MaterialTheme.colorScheme.background, RoundedCornerShape(8.dp)
            ).padding(10.dp)
        )
        TextButton(onClick = onCopy) { Text("复制", fontSize = 12.sp) }
    }
}

private fun toast(ctx: android.content.Context, msg: String) {
    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
}

private fun fmtDay(ts: Long): String =
    if (ts <= 0) "" else java.time.Instant.ofEpochMilli(ts)
        .atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
