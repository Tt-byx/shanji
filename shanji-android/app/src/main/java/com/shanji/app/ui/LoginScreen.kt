package com.shanji.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.shanji.app.ui.common.IosBackTitle
import com.shanji.app.ui.common.IosSegmented
import com.shanji.app.ui.common.bringIntoViewOnFocus
import androidx.compose.ui.unit.sp
import com.shanji.app.data.SyncManager
import com.shanji.app.ui.common.ButtonLabel
import com.shanji.app.ui.theme.Primary
import com.shanji.app.ui.theme.Red
import kotlinx.coroutines.launch

/** Cover just the credential window, including a nested Compose dialog. */
@Composable
internal fun ProtectCredentials() {
    val view = LocalView.current
    val window = remember(view) {
        generateSequence(view.parent) { it.parent }
            .filterIsInstance<androidx.compose.ui.window.DialogWindowProvider>().firstOrNull()?.window
            ?: generateSequence(view.context) { (it as? android.content.ContextWrapper)?.baseContext }
                .filterIsInstance<android.app.Activity>().firstOrNull()?.window
    } ?: return
    DisposableEffect(window) {
        val secure = android.view.WindowManager.LayoutParams.FLAG_SECURE
        val alreadySecure = (window.attributes.flags and secure) != 0
        if (!alreadySecure) window.addFlags(secure)
        onDispose { if (!alreadySecure) window.clearFlags(secure) }
    }
}

/* 登录/注册页：字段即全部（无说明段落）；错误就地显示且是人话 */
@Composable
fun LoginScreen(onBack: () -> Unit, onLoggedIn: () -> Unit) {
    ProtectCredentials()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 仅恢复模式和用户名，密码与可见状态不进入 Activity 的保存数据。
    var mode by rememberSaveable { mutableStateOf("login") }   // login | register
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember(mode) { mutableStateOf("") }
    var passwordVisible by remember(mode) { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var testMsg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // 用户名回车「下一步」直接把焦点送到密码框，不用手指再点一次
    val passwordFocus = remember { FocusRequester() }

    // 字段级校验错误就地显示在对应输入行下方（红字，不再用 isError 描边）；
    // 网络/服务端错误（friendlyError）仍留在按钮上方，避免和"至少 3 个字符"混在一起
    val userErr = error?.takeIf { it == "请输入用户名" || it == "用户名至少 3 个字符" }
    val passErr = error?.takeIf { it == "密码至少 6 位" || it == "密码请控制在 72 字节以内" }
    val otherErr = error?.takeIf { userErr == null && passErr == null }

    fun submit() {
        val u = username.trim()
        // 就地校验：提交前拦住，焦点留在问题字段
        when {
            u.isEmpty() -> { error = "请输入用户名"; return }
            u.length < 3 -> { error = "用户名至少 3 个字符"; return }
            password.length < 6 -> { error = "密码至少 6 位"; return }
            mode == "register" && password.encodeToByteArray().size > 72 -> {
                error = "密码请控制在 72 字节以内"
                return
            }
        }
        passwordVisible = false
        error = null; busy = true
        scope.launch {
            val result = runCatching {
                if (mode == "login") SyncManager.login(context, u, password)
                else SyncManager.register(context, u, password)
            }
            busy = false
            result.onSuccess { password = ""; onLoggedIn() }
                .onFailure { error = SyncManager.friendlyError(it) }
        }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .imePadding() // Android 15+ 键盘不缩窗口：否则密码框会被键盘盖住
            .padding(horizontal = 16.dp)
    ) {
        IosBackTitle("云同步", onBack)

        // 登录 / 注册 切换
        Box(Modifier.padding(top = 8.dp, bottom = 20.dp)) {
            IosSegmented(
                listOf("登录", "注册"),
                if (mode == "login") 0 else 1
            ) { idx ->
                if (!busy) mode = if (idx == 0) "login" else "register"
                error = null
            }
        }

        // 用户名：iOS 无框输入行（标签左、值右对齐）；错误用下方红字，不再用 isError 描边
        LoginFieldRow(
            label = "用户名",
            value = username,
            placeholder = "至少 3 个字符",
            onChange = { username = it.take(32); error = null },
            // 输入法右下角显示「下一步」：手机上是双手打字流程，回车/下一步直接跳密码框
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() })
        )
        if (userErr != null) {
            Text(userErr, fontSize = 13.sp, color = Red, modifier = Modifier.padding(top = 2.dp))
        }
        Spacer(Modifier.height(12.dp))
        // 密码：同样的输入行 + 显隐图标；Done 直接提交，省掉"再点一次登录按钮"
        LoginFieldRow(
            label = "密码",
            value = password,
            placeholder = "至少 6 位",
            onChange = { password = it.take(64); error = null },
            // 显隐切换（v1.20 已有，保留）：密码框旁边一眼能看见的图标按钮，
            // 不用再长按或复制到别处确认自己输错没有
            visualTransformation = if (passwordVisible) VisualTransformation.None
                else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                // 最后一个输入框：Done 直接提交
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(onDone = { if (!busy) submit() }),
            focusRequester = passwordFocus,
            trailing = {
                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                    Icon(
                        if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )
        if (passErr != null) {
            Text(passErr, fontSize = 13.sp, color = Red, modifier = Modifier.padding(top = 2.dp))
        }
        Spacer(Modifier.height(20.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = {
                testMsg = "…"
                scope.launch {
                    testMsg = SyncManager.testConnection(context)
                }
            }) { Text("测试连接", color = Primary) }
            testMsg?.let {
                Text(
                    it, fontSize = 13.sp,
                    color = if (it.startsWith("连接成功")) MaterialTheme.colorScheme.secondary else Red
                )
            }
        }

        // 服务端/网络错误就地显示（人话，见 SyncManager.friendlyError）；字段级错误已在各自输入行下方
        otherErr?.let {
            Text(
                it, fontSize = 13.sp, color = Red,
                modifier = Modifier.padding(bottom = 10.dp)
            )
        }

        Button(
            onClick = { submit() },
            enabled = !busy,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Primary),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            ButtonLabel(if (busy) "请稍候…" else if (mode == "login") "登录" else "注册并登录")
        }
    }
}

/**
 * 登录页的 iOS 输入行（无框线、标签左、值右对齐）。
 *
 * 为什么没有直接调 common/IosTextFieldRow：它的签名没有 keyboardOptions / keyboardActions /
 * visualTransformation / focusRequester 的入口。密码框一旦拿不到 visualTransformation 就会
 * 明文显示，拿不到 keyboardActions 则「下一步跳密码框」「Done 直接提交」都没了——这些都是要保留的
 * 原行为；而 AppleUI 不在本次改动范围。所以按它的同一画法就地组合（标签左、值右、占位 45% 灰、
 * 行高 ≥44dp），外观与其它 iOS 表单行一致。
 */
@Composable
internal fun LoginFieldRow(
    label: String,
    value: String,
    placeholder: String,
    onChange: (String) -> Unit,
    keyboardOptions: KeyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    focusRequester: FocusRequester? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.End
            ),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            visualTransformation = visualTransformation,
            modifier = Modifier
                .widthIn(min = 100.dp, max = 200.dp)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .bringIntoViewOnFocus(),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterEnd) {
                    if (value.isEmpty()) {
                        Text(
                            placeholder,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                            textAlign = TextAlign.End
                        )
                    }
                    inner()
                }
            }
        )
        if (trailing != null) trailing()
    }
}
