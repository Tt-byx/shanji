package com.shanji.app.ui

import com.shanji.app.data.Ledgers

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AppStore
import com.shanji.app.data.SyncManager

/** v1.34 未同步提示覆盖的数据类别（账单已有记账页自己的提示） */
enum class PendingSyncKind(val noun: String) {
    ACCOUNT("个账户"),
    BUDGET("项预算"),
    FIXED("项固定支出")
}

/**
 * 账户/预算/固定支出的「未同步」提示（v1.34）。
 *
 * 为什么需要：账单有 dirty 位，记账页能准确提示；而账户/预算/固定支出是每次同步全量推，
 * 没有 dirty 位。用户改了余额/预算后如果云端还没收到，页面上显示的是本机数字，
 * 换一台设备或过一会儿再看会"对不上"。提前说一句"数字以本机为准"比事后解释便宜得多。
 *
 * 口径：已登录 + 本地 updatedAt > 上次成功同步水位（见 SyncManager.pendingAll）。
 * 未登录不显示——没有云端账号就没有"未同步"这个概念。
 */
@Composable
fun PendingSyncHint(kind: PendingSyncKind, modifier: Modifier = Modifier) {
    if (Ledgers.offline) return
    val ctx = LocalContext.current
    // 读两个版本号：数据行变化（AppStore.version）与同步水位变化（SyncManager.revision）都要重算
    val dataVersion = AppStore.version.value
    val syncVersion = SyncManager.revision.value
    var count by remember { mutableStateOf(0) }

    LaunchedEffect(kind, dataVersion, syncVersion) {
        val all = SyncManager.pendingAll(ctx)
        count = when (kind) {
            PendingSyncKind.ACCOUNT -> all.accounts
            PendingSyncKind.BUDGET -> all.budgets
            PendingSyncKind.FIXED -> all.fixeds
        }
    }

    if (count > 0) {
        Text(
            "含 $count ${kind.noun}未同步，数字以本机为准",
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.padding(top = 2.dp, bottom = 6.dp)
        )
    }
}
