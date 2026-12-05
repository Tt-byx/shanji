package com.shanji.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.SyncManager
import com.shanji.app.ui.common.ButtonLabel
import com.shanji.app.ui.theme.Primary
import com.shanji.app.ui.theme.Red
import kotlinx.coroutines.launch

/* 登录/注册页：字段即全部（无说明段落）；错误就地显示且是人话 */
@Composable
fun LoginScreen(onBack: () -> Unit, onLoggedIn: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 表单字段用 rememberSaveable：旋转、切后台、Activity 重建后输入不丢
    // （navigation 侧报告"离开登录页再回来就清空"，根因就是这里原来用 remember，组合一销毁状态就没了）。
    // error/testMsg/busy 仍用 remember：都是瞬时状态，重建后重来一遍更合理，没必要把旧错误也存下来。
    var mode by rememberSaveable { mutableStateOf("login") }   // login | register
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var testMsg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // 用户名回车「下一步」直接把焦点送到密码框，不用手指再点一次
    val passwordFocus = remember { FocusRequester() }

    fun submit() {
        val u = username.trim()
        // 就地校验：提交前拦住，焦点留在问题字段
        when {
            u.isEmpty() -> { error = "请输入用户名"; return }
            u.length < 3 -> { error = "用户名至少 3 个字符"; return }
            password.length < 6 -> { error = "密码至少 6 位"; return }
        }
        error = null; busy = true
        scope.launch {
            val result = runCatching {
                if (mode == "login") SyncManager.login(context, u, password)
                else SyncManager.register(context, u, password)
            }
            busy = false
            result.onSuccess { onLoggedIn() }
                .onFailure { error = SyncManager.friendlyError(it) }
        }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .imePadding() // Android 15+ 键盘不缩窗口：否则密码框会被键盘盖住
            .padding(horizontal = 24.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = MaterialTheme.colorScheme.onSurface)
            }
            Text("云同步", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }

        // 登录 / 注册 切换
        Row(Modifier.padding(bottom = 20.dp)) {
            listOf("login" to "登录", "register" to "注册").forEach { (k, label) ->
                val selected = mode == k
                Text(
                    label, fontSize = 15.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) Primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clickable { mode = k; error = null }
                        .padding(end = 28.dp)
                )
            }
        }

        OutlinedTextField(
            value = username,
            onValueChange = { username = it.take(32); error = null },
            label = { Text("用户名") },
            singleLine = true,
            isError = error?.contains("用户名") == true,
            // 输入法右下角显示「下一步」：手机上是双手打字流程，回车/下一步直接跳密码框
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() }),
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it.take(64); error = null },
            label = { Text("密码") },
            singleLine = true,
            isError = error?.contains("密码") == true,
            // 显隐切换（v1.20 已有，保留）：密码框旁边一眼能看见的图标按钮，
            // 不用再长按或复制到别处确认自己输错没有
            visualTransformation = if (passwordVisible) VisualTransformation.None
                else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                // 最后一个输入框：Done 直接提交，省掉"再点一次登录按钮"
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(onDone = { if (!busy) submit() }),
            trailingIcon = {
                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                    Icon(
                        if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant
            ),
            modifier = Modifier.fillMaxWidth().focusRequester(passwordFocus)
        )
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

        // 错误就地显示（人话，见 SyncManager.friendlyError）
        error?.let {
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
