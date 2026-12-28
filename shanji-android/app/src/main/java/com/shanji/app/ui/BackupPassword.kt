package com.shanji.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.shanji.app.data.EncryptedBackup

/** Never save the text in a Bundle, ViewModel or preferences. The caller clears the one-time array. */
@Composable
internal fun BackupPassword(
    restoring: Boolean,
    failure: String?,
    onCancel: () -> Unit,
    onConfirm: (CharArray) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var error by remember(failure) { mutableStateOf(failure) }
    var submitted by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onCancel, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(21.dp)) {
                Icon(Icons.Outlined.Lock, null, Modifier.size(26.dp))
                Spacer(Modifier.height(14.dp))
                Text(if (restoring) "解锁备份" else "加密备份", fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (restoring) "输入导出时设置的密码。核对并确认后，才会恢复到当前账本。"
                    else "仅备份当前账本。请妥善保管密码，遗忘后无法找回。储蓄目标、月结锁定与应用设置不包含在内。",
                    fontSize = 14.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                PasswordField(
                    if (restoring) "备份密码" else "密码（10 至 128 个字符）",
                    password, if (restoring) ImeAction.Done else ImeAction.Next
                ) { password = it; error = null }
                if (!restoring) {
                    Spacer(Modifier.height(6.dp))
                    PasswordField("再次输入密码", confirmation, ImeAction.Done) {
                        confirmation = it
                        error = null
                    }
                }
                error?.let {
                    Text(it, fontSize = 14.sp, color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp))
                }
                Spacer(Modifier.height(18.dp))
                Button(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                    shape = RoundedCornerShape(14.dp),
                    enabled = !submitted && password.isNotEmpty() && (restoring || confirmation.isNotEmpty()),
                    onClick = {
                        val secret = password.toCharArray()
                        when {
                            !EncryptedBackup.validPassword(secret) -> error = "请输入 10 至 128 个字符，不能全为空格"
                            !restoring && confirmation != password -> error = "两次输入的密码不一致"
                            else -> {
                                submitted = true
                                password = ""
                                confirmation = ""
                                onConfirm(secret)
                                return@Button
                            }
                        }
                        secret.fill('\u0000')
                    }
                ) { Text(if (restoring) "解锁并核对" else "加密并选择位置", fontSize = 16.sp) }
                TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("取消") }
            }
        }
    }
}

@Composable
private fun PasswordField(label: String, value: String, action: ImeAction, update: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = update,
        label = { Text(label, fontSize = 14.sp) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = action),
        visualTransformation = PasswordVisualTransformation()
    )
}
