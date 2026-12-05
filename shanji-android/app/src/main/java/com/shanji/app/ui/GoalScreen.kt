package com.shanji.app.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AppStore
import com.shanji.app.data.Goal
import com.shanji.app.data.GoalMath
import com.shanji.app.data.fmtAmount
import com.shanji.app.ui.theme.Green
import com.shanji.app.ui.theme.Red
import java.time.LocalDate

/**
 * v1.26 目标实体页（调研 §三 机会 7）。
 * 把「我要存 5000」变成可计算的数据：进度条 + 缺口 + 每月需存。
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
            .padding(horizontal = 20.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = MaterialTheme.colorScheme.onSurface)
            }
            Text("目标", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { showAdd = true }) {
                Icon(Icons.Filled.Add, "新建目标", tint = MaterialTheme.colorScheme.primary)
            }
        }

        if (goals.isEmpty()) {
            Spacer(Modifier.height(40.dp))
            Text(
                "还没有目标。点右上角 + 新建一个：\n「3 个月存 5000」「换手机 6000，11 月底前」",
                fontSize = 13.sp, lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            goals.forEach { g ->
                val p = GoalMath.progress(g, txs)
                GoalCard(g, p)
                Spacer(Modifier.height(10.dp))
            }
        }
        Spacer(Modifier.height(80.dp))
    }

    if (showAdd) {
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("新建目标") },
            text = {
                Column {
                    OutlinedTextField(
                        value = newName, onValueChange = { newName = it },
                        label = { Text("目标名，如 换手机") }, singleLine = true
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = newTarget, onValueChange = { newTarget = it },
                        label = { Text("目标金额") }, singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = KeyboardType.Decimal
                        )
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = newDeadline, onValueChange = { newDeadline = it },
                        label = { Text("截止日 yyyy-MM-dd（可留空）") }, singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = newTarget.trim().toDoubleOrNull()
                    if (newName.isBlank() || target == null || target <= 0) {
                        Toast.makeText(ctx, "目标名/金额无效", Toast.LENGTH_SHORT).show()
                    } else {
                        AppStore.goals.add(newName, target, newDeadline)
                        newName = ""; newTarget = ""; newDeadline = ""
                        showAdd = false
                    }
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun GoalCard(g: Goal, p: GoalMath.Progress) {
    val pct = if (g.target <= 0) 0f else (p.saved / g.target).coerceIn(0.0, 1.0).toFloat()
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(g.name, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                TextButton(onClick = { AppStore.goals.remove(g.id) }) {
                    Text("删除", fontSize = 12.sp, color = Red)
                }
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { pct },
                modifier = Modifier.fillMaxWidth().height(6.dp)
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "已存 ¥${fmtAmount(p.saved)} / 目标 ¥${fmtAmount(g.target)}",
                fontSize = 13.sp
            )
            if (p.done) {
                Text("已达成", fontSize = 13.sp, color = Green, fontWeight = FontWeight.SemiBold)
            } else {
                Text(
                    "缺口 ¥${fmtAmount(p.gap)}" +
                        if (p.monthsLeft > 0) " · 剩 ${p.monthsLeft} 个月 · 每月需存 ¥${fmtAmount(p.perMonth)}"
                        else "",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}