package com.shanji.app.ui

import android.app.ActivityManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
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
import com.shanji.app.R
import com.shanji.app.data.PrivacyChoice
import com.shanji.app.ui.common.*

private const val POLICY = "隐私政策"
private const val TERMS = "用户协议"
private const val SELF = "自用版数据说明"

@Composable
private fun Document(title: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val text = remember(title) {
        val res = when (title) {
            TERMS -> R.raw.store_terms
            SELF -> R.raw.personal_data
            else -> R.raw.store_privacy
        }
        ctx.resources.openRawResource(res).bufferedReader().use { it.readText() }
            .replace("{{operatorName}}", BuildConfig.OPERATOR_NAME.ifBlank { "待确认（预览）" })
            .replace("{{contactEmail}}", BuildConfig.CONTACT_EMAIL.ifBlank { "公开邮箱待确认（预览）" })
    }
    IosFormSheetOverlay(title = title, leadingText = "返回", onDismiss = onBack) {
        SelectionContainer {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp)) {
                text.lineSequence().filter(String::isNotBlank).forEachIndexed { i, line ->
                    val heading = line.startsWith("## ")
                    Text(line.removePrefix("## "), color = MaterialTheme.colorScheme.onBackground,
                        fontSize = if (i == 0) 23.sp else if (heading) 18.sp else 16.sp,
                        lineHeight = 26.sp, fontWeight = if (i == 0 || heading) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.padding(top = if (heading) 22.dp else 8.dp))
                }
                Spacer(Modifier.height(26.dp))
            }
        }
    }
}

@Composable
private fun DocumentLinks(open: (String) -> Unit) {
    IosGroup {
        IosRow(POLICY, chevron = true) { open(POLICY) }
        IosDivider()
        IosRow(TERMS, chevron = true) { open(TERMS) }
    }
}

/** A full-screen choice is reachable without a network connection or a database. */
@Composable
fun PrivacyWelcome(choose: (Boolean) -> Unit) {
    var doc by rememberSaveable { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
            .padding(vertical = 22.dp), verticalArrangement = Arrangement.Center) {
            Column(Modifier.padding(horizontal = 22.dp)) {
                Box(Modifier.size(54.dp).background(colors.primary, RoundedCornerShape(17.dp)),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Lock, null, Modifier.size(26.dp), tint = colors.onPrimary)
                }
                Spacer(Modifier.height(24.dp))
                Text("欢迎使用闪记", fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Text(if (BuildConfig.PUBLIC_PREVIEW) "AI 内部联调版。账本在本机，登录后可主动发送问题和反馈。请只用测试数据。" else "账本只保存在这台设备。你输入的金额、商户和备注用于记账、统计和本机分类。无需登录，应用没有联网权限。",
                    fontSize = 16.sp, lineHeight = 25.sp)
                Spacer(Modifier.height(12.dp))
                Text("账本提醒默认关闭。开启提醒或添加桌面组件后，金额等内容可能出现在应用外。不同意时仍可记账、查统计和备份。",
                    fontSize = 15.sp, lineHeight = 23.sp, color = colors.onSurfaceVariant)
            }
            Spacer(Modifier.height(22.dp))
            DocumentLinks { doc = it }
            Spacer(Modifier.height(30.dp))
            Column(Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button({ choose(true) }, Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    shape = RoundedCornerShape(16.dp)) { Text("同意并继续", fontSize = 16.sp) }
                OutlinedButton({ choose(false) }, Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    shape = RoundedCornerShape(16.dp)) { Text("不同意，使用基本模式", fontSize = 16.sp) }
            }
        }
    }
    doc?.let { Document(it) { doc = null } }
}

@Composable
fun PrivacyCenter(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var doc by rememberSaveable { mutableStateOf<String?>(null) }
    var accepted by remember { mutableStateOf(PrivacyChoice.optional(ctx)) }
    var change by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    val local = BuildConfig.LOCAL_EDITION
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().background(colors.background)) {
        IosNavBar("隐私与服务", onBack, leadingText = "返回")
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Column(Modifier.padding(16.dp).fillMaxWidth().background(colors.primary, RoundedCornerShape(21.dp))
                .padding(20.dp)) {
                Icon(Icons.Outlined.Lock, null, Modifier.size(24.dp), tint = colors.onPrimary)
                Spacer(Modifier.height(20.dp))
                Text(if (!local) "闪记自用版" else if (accepted) "本机账本" else "基本模式",
                    color = colors.onPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(if (BuildConfig.PUBLIC_PREVIEW) "独立测试服务  ·  账本仅在本机" else if (local) "无需登录  ·  无联网权限  ·  无广告" else "云同步  ·  AI 助手  ·  本机存储",
                    fontSize = 14.sp, color = colors.onPrimary.copy(alpha = .82f))
            }
            if (local) DocumentLinks { doc = it }
            else IosGroup { IosRow(SELF, chevron = true) { doc = SELF } }
            IosSectionHeader("隐私管理")
            IosGroup {
                com.shanji.app.AppLockSetting()
                IosDivider()
                if (local) {
                    IosRow(if (accepted) "撤回同意" else "同意隐私政策",
                        subtitle = if (accepted) "切换为基本模式，保留已有账本" else "可按需使用提醒和桌面组件",
                        chevron = true) { change = true }
                    IosDivider()
                }
                IosRow("系统权限", chevron = true) { openSettingsSafely(ctx, listOf(appDetails(ctx))) }
                if (local) {
                    IosDivider()
                    IosRow("清除全部本机数据", titleColor = colors.error) { clear = true }
                }
            }
            IosSectionHeader("关于闪记")
            IosGroup {
                IosRow("版本", value = BuildConfig.VERSION_NAME)
                if (local) {
                    IosDivider()
                    IosRow("开发者", subtitle = BuildConfig.OPERATOR_NAME.ifBlank { "预览版 · 待确认" })
                    IosDivider()
                    val email = BuildConfig.CONTACT_EMAIL
                    if (email.isBlank()) IosRow("投诉与反馈", subtitle = "预览版 · 公开邮箱待确认")
                    else IosRow("投诉与反馈", subtitle = email, chevron = true) {
                        val mail = Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", email, null))
                        runCatching { ctx.startActivity(mail) }.onFailure {
                            Toast.makeText(ctx, "请通过邮箱联系  $email", Toast.LENGTH_LONG).show()
                        }
                    }
                    if (BuildConfig.FILING_NUMBER.isNotBlank()) {
                        IosDivider()
                        IosRow("APP 备案号", subtitle = BuildConfig.FILING_NUMBER, chevron = true) {
                            openSettingsSafely(ctx, listOf(Intent(Intent.ACTION_VIEW, Uri.parse("https://beian.miit.gov.cn/"))))
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    doc?.let { Document(it) { doc = null } }
    if (change) IosAlert(
        title = if (accepted) "撤回同意？" else "同意隐私政策？",
        message = if (accepted) "将关闭账本提醒，隐藏桌面组件中的账本信息。明细、统计与备份仍可使用。"
            else "请先阅读本页隐私政策与用户协议。提醒仍需手动开启。",
        confirmText = if (accepted) "撤回同意" else "同意",
        onDismiss = { change = false }, onConfirm = {
            PrivacyChoice.choose(ctx, !accepted)
            accepted = PrivacyChoice.optional(ctx)
            change = false
        }
    )
    if (clear) IosAlert(
        title = "清除全部本机数据？",
        message = "所有账本（含归档）、恢复快照和设置将永久删除，应用会关闭。请先备份。储蓄目标、月结锁定与应用设置无法从备份恢复。已导出文件不受影响。",
        confirmText = "永久清除", destructive = true,
        onDismiss = { clear = false }, onConfirm = {
            clear = false
            val ok = runCatching { ctx.getSystemService(ActivityManager::class.java).clearApplicationUserData() }
                .getOrDefault(false)
            if (!ok) Toast.makeText(ctx, "未能清除，请在系统设置中清除存储", Toast.LENGTH_LONG).show()
        }
    )
}
