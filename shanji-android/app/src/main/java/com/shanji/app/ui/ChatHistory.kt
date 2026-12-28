package com.shanji.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.ChatStore
import com.shanji.app.data.TraceLinks
import com.shanji.app.data.db.ConversationEntity
import com.shanji.app.data.db.HistoryRow
import java.time.*
import java.time.format.DateTimeFormatter

private val clock = DateTimeFormatter.ofPattern("HH:mm")
private val date = DateTimeFormatter.ofPattern("M月d日")
private val links = Regex("""\[([^\]]+)]\([^)]+\)""")

private fun excerpt(message: String?, term: String): String {
    if (message == null) return if (term.isBlank()) "还没有消息" else "标题匹配"
    val clean = links.replace(TraceLinks.collapseTrace(message), "$1")
        .replace("**", "").replace('\n', ' ').trim().ifEmpty { "查看回复卡片" }
    val start = clean.indexOf(term, ignoreCase = true) - 6
    return if (start > 0) "…" + clean.drop(start) else clean
}

@Composable
internal fun ChatHistory(
    modifier: Modifier, activeId: String?, onClose: () -> Unit, onNew: () -> Unit,
    onSelect: (String) -> Unit, onRename: (ConversationEntity) -> Unit,
    onDelete: (ConversationEntity) -> Unit
) {
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    val term = query.trim()
    val rows by remember(ctx, term) { ChatStore.history(ctx, term) }.collectAsState(initial = null)
    val today = LocalDate.now()
    val zone = ZoneId.systemDefault()
    val groups = remember(rows, today, zone) {
        rows.orEmpty().groupBy {
            val day = Instant.ofEpochMilli(it.conversation.updatedAt).atZone(zone).toLocalDate()
            when {
                day == today -> "今天"
                day == today.minusDays(1) -> "昨天"
                day > today.minusDays(7) -> "近七天"
                day.year == today.year -> "${day.monthValue} 月"
                else -> "${day.year} 年 ${day.monthValue} 月"
            }
        }
    }
    Surface(modifier, shape = RoundedCornerShape(topEnd = 26.dp, bottomEnd = 26.dp), color = colors.surface) {
        Column(Modifier.fillMaxSize().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 10.dp, top = 16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("历史对话", Modifier.weight(1f), fontSize = 25.sp, fontWeight = FontWeight.Bold)
                IconButton(onClose) {
                    Box(Modifier.size(32.dp).background(colors.surfaceVariant, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Close, "关闭历史对话", Modifier.size(18.dp))
                    }
                }
            }
            BasicTextField(query, { query = it }, singleLine = true,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp).fillMaxWidth()
                    .background(colors.surfaceVariant, RoundedCornerShape(15.dp)),
                textStyle = TextStyle(color = colors.onSurface, fontSize = 15.sp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                decorationBox = { inner ->
                    Row(Modifier.heightIn(min = 48.dp).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Search, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                        Box(Modifier.weight(1f).padding(horizontal = 9.dp)) {
                            if (query.isEmpty()) Text("搜索标题或消息", color = colors.onSurfaceVariant, fontSize = 14.sp)
                            inner()
                        }
                        if (query.isNotEmpty()) IconButton({ query = "" }) {
                            Icon(Icons.Default.Cancel, "清空搜索", Modifier.size(18.dp))
                        }
                    }
                })
            key(term) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 14.dp)) {
                    if (rows?.isEmpty() == true) item {
                        Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Outlined.Forum, null, Modifier.size(30.dp), tint = colors.onSurfaceVariant)
                            Spacer(Modifier.height(12.dp))
                            Text(if (term.isEmpty()) "还没有对话" else "没有找到相关对话", fontWeight = FontWeight.Medium)
                            if (term.isNotEmpty()) TextButton({ query = "" }) { Text("查看全部对话") }
                        }
                    }
                    groups.forEach { (label, entries) ->
                        item(key = label) {
                            Text(label, Modifier.padding(start = 8.dp, top = 16.dp, bottom = 8.dp),
                                fontSize = 13.sp, color = colors.onSurfaceVariant, fontWeight = FontWeight.Medium)
                        }
                        items(entries, key = { it.conversation.id }) { row ->
                            HistoryItem(row, row.conversation.id == activeId, term, today, zone, onSelect, onRename, onDelete)
                        }
                    }
                }
            }
            Button(onNew, Modifier.padding(18.dp).fillMaxWidth().heightIn(min = 50.dp),
                colors = ButtonDefaults.buttonColors(containerColor = colors.onSurface, contentColor = colors.surface),
                shape = RoundedCornerShape(17.dp)) {
                Icon(Icons.Outlined.EditNote, null, Modifier.size(19.dp))
                Spacer(Modifier.width(9.dp))
                Text("新对话", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun HistoryItem(
    row: HistoryRow, active: Boolean, term: String, today: LocalDate, zone: ZoneId,
    onSelect: (String) -> Unit, onRename: (ConversationEntity) -> Unit, onDelete: (ConversationEntity) -> Unit
) {
    // Expand old 12-character automatic titles consistently in the list and action dialogs.
    val original = row.conversation
    val c = row.firstQuestion?.takeIf { it.startsWith(original.title) }
        ?.let { original.copy(title = it.take(20)) } ?: original
    val colors = MaterialTheme.colorScheme
    val time = Instant.ofEpochMilli(c.updatedAt).atZone(zone)
    val muted = if (active) colors.surface.copy(alpha = .73f) else colors.onSurfaceVariant
    var menu by remember { mutableStateOf(false) }
    Surface(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        color = if (active) colors.onSurface else colors.surface,
        contentColor = if (active) colors.surface else colors.onSurface,
        shape = RoundedCornerShape(18.dp)) {
        Row(Modifier.clickable { onSelect(c.id) }.padding(start = 15.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (active) {
                        Box(Modifier.size(6.dp).background(colors.surface, CircleShape))
                        Text("当前对话  ·  ", Modifier.padding(start = 6.dp), fontSize = 12.sp, color = muted)
                    }
                    Text(time.format(if (time.toLocalDate() >= today.minusDays(1)) clock else date),
                        fontSize = 12.sp, color = muted)
                }
                Text(c.title, fontSize = 16.sp, lineHeight = 22.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(remember(row.preview, term) { excerpt(row.preview, term) }, fontSize = 13.sp,
                    color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Default.MoreHoriz, "更多操作，${c.title}", Modifier.size(21.dp)) }
                DropdownMenu(menu, { menu = false }, containerColor = colors.surface,
                    shape = RoundedCornerShape(16.dp), tonalElevation = 0.dp, shadowElevation = 6.dp) {
                    DropdownMenuItem(text = { Text("重命名") }, leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                        onClick = { menu = false; onRename(c) })
                    DropdownMenuItem(text = { Text("删除对话", color = colors.error) },
                        leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = colors.error) },
                        onClick = { menu = false; onDelete(c) })
                }
            }
        }
    }
}
