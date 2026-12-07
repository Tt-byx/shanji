package com.shanji.app.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.shanji.app.data.AppStore
import com.shanji.app.data.Goal
import com.shanji.app.data.GoalMath
import com.shanji.app.data.fmtAmount
import com.shanji.app.ui.common.IosBackTitle
import com.shanji.app.ui.common.IosDivider
import com.shanji.app.ui.common.IosFormSheetOverlay
import com.shanji.app.ui.common.IosGroup
import com.shanji.app.ui.common.IosNumberRow
import com.shanji.app.ui.common.IosProgressBar
import com.shanji.app.ui.common.IosSectionHeader
import com.shanji.app.ui.common.IosTextFieldRow
import com.shanji.app.ui.common.IosTextButton
import com.shanji.app.ui.theme.Green
import com.shanji.app.ui.theme.Red

/**
 * v1.26 目标实体页：进度条 + 缺口 + 每月需存。
 * 进度 = 从目标创建日起的累计结余（收入 − 支出），不是某个分类省下的钱。
 */
@Composable
fun GoalScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val goals = AppStore.goals.list
    val txs = AppStore.store.txs

    var showAdd by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newTarget by remember { mutableStateOf("") }
    var newDeadline by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
    ) {
        Box(Modifier.padding(horizontal = 8.dp)) {
            IosBackTitle("目标", onBack) {
                IosTextButton("添加") { showAdd = true }
            }
        }

        if (goals.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 64.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("还没有目标", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                IosTextButton("新建目标") { showAdd = true }
            }
        } else {
            goals.forEach { g ->
                val p = GoalMath.progress(g, txs)
                GoalCard(g, p)
                Spacer(Modifier.height(12.dp))
            }
        }
        Spacer(Modifier.height(80.dp))
    }

    if (showAdd) {
        IosFormSheetOverlay(
            title = "新建目标",
            onDismiss = { showAdd = false },
            trailingText = "保存",
            onTrailing = {
                val target = newTarget.trim().toDoubleOrNull()
                if (newName.isBlank() || target == null || target <= 0) {
                    Toast.makeText(ctx, "目标名/金额无效", Toast.LENGTH_SHORT).show()
                } else {
                    AppStore.goals.add(newName, target, newDeadline)
                    newName = ""; newTarget = ""; newDeadline = ""
                    showAdd = false
                }
            }
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                IosSectionHeader("目标")
                IosGroup {
                    IosTextFieldRow("名称", newName, "如 换手机") { newName = it.take(24) }
                    IosDivider()
                    IosNumberRow("金额", newTarget, { newTarget = it })
                    IosDivider()
                    IosTextFieldRow("截止日", newDeadline, "yyyy-MM-dd") {
                        newDeadline = it.take(10)
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun GoalCard(g: Goal, p: GoalMath.Progress) {
    val pct = if (g.target <= 0) 0f else (p.saved / g.target).coerceIn(0.0, 1.0).toFloat()
    // v1.38：删除原来是一键永久删除、无确认无撤销，且按钮就在标题右侧——
    // 误触代价是目标连同进度一起消失。全 App 其它删除都走二次确认，这里补齐。
    var confirmDelete by remember { mutableStateOf(false) }
    IosGroup {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    g.name,
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.weight(1f)
                )
                IosTextButton("删除", color = Red) { confirmDelete = true }
            }
            Spacer(Modifier.height(10.dp))
            IosProgressBar(
                progress = pct,
                color = if (p.done) Green else MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.outline,
                height = 6.dp
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth()) {
                Text(
                    "已存 ¥${fmtAmount(p.saved)}",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "目标 ¥${fmtAmount(g.target)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(6.dp))
            if (p.done) {
                Text(
                    "已达成",
                    style = MaterialTheme.typography.bodySmall,
                    color = Green
                )
            } else {
                val tail = if (p.monthsLeft > 0)
                    " · 剩 ${p.monthsLeft} 个月 · 每月 ¥${fmtAmount(p.perMonth)}"
                else ""
                Text(
                    "缺口 ¥${fmtAmount(p.gap)}" + tail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    if (confirmDelete) {
        ConfirmDeleteDialog(
            title = "删除这个目标？",
            message = "「${g.name}」的进度记录会一起消失",
            onConfirm = {
                confirmDelete = false
                AppStore.goals.remove(g.id)
            },
            onDismiss = { confirmDelete = false }
        )
    }
}