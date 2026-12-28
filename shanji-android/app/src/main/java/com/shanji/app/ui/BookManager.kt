package com.shanji.app.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.BuildConfig
import com.shanji.app.data.*
import com.shanji.app.ui.common.*

@Composable
fun BookManagerRow() {
    val ctx = LocalContext.current
    var visible by remember { mutableStateOf(false) }
    var bookList by remember { mutableStateOf(Ledgers.all()) }
    var edit by remember { mutableStateOf<LedgerInfo?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    val current = bookList.first { it.id == Ledgers.id(ctx) }
    fun action(block: () -> Unit) {
        runCatching(block).onSuccess { bookList = Ledgers.all() }.onFailure {
            Toast.makeText(ctx, it.message ?: "操作未完成", Toast.LENGTH_SHORT).show()
        }
    }
    fun start(item: LedgerInfo) { name = item.name; edit = item }
    IosRow("我的账本", value = current.name.take(10), chevron = true, leading = {
        Icon(Icons.Outlined.MenuBook, null, Modifier.size(20.dp))
    }) { visible = true }
    if (!visible) return
    IosFormSheetOverlay(title = "我的账本", leadingText = "完成", onDismiss = { visible = false }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            for (archived in listOf(false, true)) {
                val books = bookList.filter { it.archived == archived }
                if (books.isEmpty()) continue
                IosSectionHeader(if (archived) "已归档" else "切换账本")
                IosGroup {
                    books.forEachIndexed { index, item ->
                        if (index != 0) IosDivider()
                        val active = current.id == item.id
                        IosRow(item.name,
                            subtitle = when {
                                archived -> "已保留，可恢复"
                                item.id == BookNames.MAIN && !BuildConfig.LOCAL_EDITION -> "主账本 · 可同步"
                                else -> "仅本机"
                            },
                            leading = { Icon(if (active) Icons.Outlined.CheckCircle else Icons.Outlined.Book,
                                if (active) "当前账本" else null) },
                            trailing = {
                                IconButton({ start(item) }) { Icon(Icons.Outlined.MoreHoriz, "管理" + item.name) }
                            }
                        ) {
                            if (archived || active) start(item)
                            else action { Ledgers.switch(ctx, item.id) }
                        }
                    }
                    if (!archived && bookList.size < BookNames.MAX) {
                        IosDivider()
                        IosRow("新建账本", leading = { Icon(Icons.Outlined.Add, null) }) { start(LedgerInfo("", "")) }
                    }
                }
            }
            Text("每个账本的收支、账户、预算、目标和手记独立保存。备份和提醒只针对当前账本。",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 28.dp, vertical = 16.dp))
        }
        edit?.let { item ->
            val new = item.id.isEmpty()
            IosFormSheetOverlay(title = if (new) "新建账本" else "管理账本", onDismiss = { edit = null },
                trailingText = if (new) "创建" else "保存", trailingEnabled = name.isNotBlank(),
                onTrailing = {
                    action {
                        if (new) {
                            val added = Ledgers.create(ctx, name)
                            edit = null
                            Ledgers.switch(ctx, added.id)
                        } else {
                            Ledgers.rename(ctx, item.id, name)
                            edit = null
                        }
                    }
                }) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    IosSectionHeader("账本名称")
                    IosGroup { IosTextFieldRow("名称", name, "输入名称") { name = it.take(16) } }
                    if (new) {
                        IosSectionHeader("常用场景")
                        IosGroup {
                            listOf("旅行", "家庭", "校园", "工作").forEachIndexed { i, label ->
                                if (i != 0) IosDivider()
                                IosRow(label, chevron = true) { name = label }
                            }
                        }
                    } else if (item.id != current.id && item.id != BookNames.MAIN) {
                        Spacer(Modifier.height(20.dp))
                        IosGroup {
                            IosRow(if (item.archived) "恢复账本" else "归档账本") {
                                action { Ledgers.archive(ctx, item); edit = null }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BookWelcome(done: () -> Unit) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var amount by rememberSaveable { mutableStateOf("") }
    var account by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("dining") }
    val accounts = AppStore.accounts.list.toList()
    val selected = account.ifEmpty { AppStore.accounts.defaultId() }
    val value = amount.toDoubleOrNull()
    val valid = amount.isBlank() || (value != null && value.isFinite() && value in 0.01..1000000.0)
    BackHandler { done() }
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState())) {
            IosNavBar("", done, leadingText = "跳过")
            Column(Modifier.padding(horizontal = 20.dp).fillMaxWidth().background(colors.primary, RoundedCornerShape(22.dp)).padding(22.dp)) {
                Text(Ledgers.active.name, fontSize = 15.sp, color = colors.onPrimary.copy(alpha = .8f))
                Text("设置第一笔账的偏好", fontSize = 24.sp, fontWeight = FontWeight.Bold,
                    color = colors.onPrimary, modifier = Modifier.padding(top = 10.dp))
                Text("以后也可以在账本里调整", color = colors.onPrimary.copy(alpha = .8f),
                    fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
            }
            IosSectionHeader("每月预算 · 选填")
            IosGroup { IosNumberRow("总预算", amount, { amount = it.take(10) }) }
            if (!valid) Text("预算范围为 0.01 到 100 万元", color = colors.error, modifier = Modifier.padding(start = 26.dp))
            IosSectionHeader("默认付款账户")
            IosGroup {
                accounts.forEachIndexed { index, item ->
                    if (index != 0) IosDivider()
                    IosRow(item.name, trailing = {
                        if (selected == item.id) Icon(Icons.Outlined.Check, "已选择")
                    }) { account = item.id }
                }
            }
            IosSectionHeader("常用支出分类")
            Categories.all.chunked(4).forEach { group ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.forEach { cat ->
                        Box(Modifier.weight(1f).background(if (category == cat.key) colors.primary else colors.surface,
                            RoundedCornerShape(13.dp)).clickable { category = cat.key }.heightIn(min = 46.dp),
                            contentAlignment = Alignment.Center) {
                            Text(cat.label, color = if (category == cat.key) colors.onPrimary else colors.onSurface)
                        }
                    }
                }
            }
            Button(onClick = {
                if (account.isNotBlank() && account != AppStore.accounts.defaultId()) AppStore.accounts.setDefault(account)
                if (value != null) AppStore.budgets.set("total", "", value)
                Ledgers.setCategory(ctx, category)
                done()
            }, enabled = valid && accounts.isNotEmpty(), shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(18.dp).heightIn(min = 52.dp)) {
                Text("打开账本", fontSize = 16.sp)
            }
        }
    }
}
