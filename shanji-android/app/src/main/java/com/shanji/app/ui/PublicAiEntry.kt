package com.shanji.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.shanji.app.BuildConfig
import com.shanji.app.data.PrivacyChoice
import com.shanji.app.ui.common.*
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Isolated preview only. No ledger, private login, tool permissions or persistent session. */
private class PublicClient {
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(90, TimeUnit.SECONDS).build()

    suspend fun call(path: String, token: String = "", input: JSONObject? = null): JSONObject = withContext(Dispatchers.IO) {
        check(BuildConfig.PUBLIC_PREVIEW)
        val builder = Request.Builder().url(BuildConfig.SERVER_URL + "api/" + path)
        if (token.isNotEmpty()) builder.header("Authorization", "Bearer $token")
        if (input != null) builder.post(input.toString().toRequestBody("application/json".toMediaType()))
        if (path == "ai/chat") builder.header("Idempotency-Key", UUID.randomUUID().toString())
        http.newCall(builder.build()).execute().use {
            if (!it.isSuccessful) throw PublicFailure(when (it.code) {
                401 -> "请检查账号与密码，或重新登录"
                403 -> "服务未开放或验证未通过"
                409 -> "账号或请求已存在"
                429 -> "已达次数限制，请稍后再试"
                else -> "请求未完成，请检查输入或服务状态"
            })
            JSONObject(it.body!!.string()).getJSONObject("data")
        }
    }

    fun stop() { http.dispatcher.cancelAll() }
}

private class PublicFailure(message: String) : Exception(message)

@Composable
internal fun PublicAiEntry() {
    var open by remember { mutableStateOf(false) }
    IosRow("AI 体验", subtitle = "独立测试服务 · 不读取账本", chevron = true) { open = true }
    if (!open) return
    Dialog({ open = false }, properties = DialogProperties(usePlatformDefaultWidth = false,
        securePolicy = SecureFlagPolicy.SecureOn)) {
        val ctx = LocalContext.current
        val client = remember { PublicClient() }
        val scope = rememberCoroutineScope()
        var user by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var token by remember { mutableStateOf("") }
        var prompt by remember { mutableStateOf("") }
        var result by remember { mutableStateOf("") }
        var quota by remember { mutableStateOf("") }
        var delete by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var consent by remember { mutableStateOf(false) }
        DisposableEffect(Unit) { onDispose { client.stop() } }
        fun runCall(work: suspend () -> Unit) {
            if (busy || !PrivacyChoice.optional(ctx)) return
            busy = true
            scope.launch {
                try { work() }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { result = (e as? PublicFailure)?.message ?: "暂时无法连接测试服务" }
                finally { password = ""; busy = false }
            }
        }
        suspend fun refresh() {
            val data = client.call("ai/quota", token)
            quota = data.getString("model") + "  ·  今日剩余 " + data.getInt("remaining") + " / " + data.getInt("limit")
        }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState())
                .padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                IosNavBar("AI 体验", { open = false }, leadingText = "关闭")
                Text("仅供内部测试，请勿输入真实凭据或敏感信息。关闭面板后需重新登录。")
                if (token.isEmpty()) {
                    OutlinedTextField(user, { user = it.take(48) }, label = { Text("测试用户名") }, singleLine = true)
                    OutlinedTextField(password, { password = it }, label = { Text("测试密码") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation())
                    IosSwitchRow("同意发送测试凭据到独立服务", consent) { consent = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        for ((route, label) in listOf("login" to "登录", "register" to "注册")) {
                            Button(enabled = !busy && consent && password.isNotBlank() && user.isNotBlank(), onClick = {
                                runCall {
                                    val body = JSONObject().put("username", user.trim()).put("password", password)
                                    token = client.call("auth/$route", input = body).getString("token")
                                    result = ""
                                    refresh()
                                }
                            }) { Text(label) }
                        }
                    }
                } else {
                    Text(quota, style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(prompt, { prompt = it.take(1000) }, label = { Text("问题或反馈内容") },
                        modifier = Modifier.fillMaxWidth(), minLines = 3)
                    Text("提问时仅将上方文字经测试服务发送给模型。反馈只交给服务端。")
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(enabled = !busy && prompt.isNotBlank(), onClick = {
                            runCall {
                                val messages = JSONArray().put(JSONObject().put("role","user").put("content", prompt))
                                val reply = client.call("ai/chat", token, JSONObject().put("messages", messages))
                                result = "AI 生成 · 请核对\n" + reply.getString("reply")
                                refresh()
                            }
                        }) { Text("发送问题") }
                        OutlinedButton(enabled = !busy && prompt.isNotBlank(), onClick = {
                            runCall { result = "反馈已受理 " + client.call("ai/feedback", token,
                                JSONObject().put("message", prompt)).getString("ticket") }
                        }) { Text("提交反馈") }
                    }
                    TextButton({ delete = !delete; password = "" }, enabled = !busy) { Text("注销测试账号") }
                    if (delete) {
                        Text("将永久删除服务端测试账号和关联数据。本机账本保留。")
                        OutlinedTextField(password, { password = it }, label = { Text("再次输入密码") },
                            singleLine = true, visualTransformation = PasswordVisualTransformation())
                        Button(enabled = !busy && password.isNotBlank(), onClick = {
                            runCall {
                                check(client.call("auth/delete", token, JSONObject().put("password", password)).getBoolean("deleted"))
                                token = ""; user = ""; prompt = ""; result = "账号已注销"; delete = false; consent = false
                            }
                        }) { Text("确认永久注销") }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (result.isNotEmpty()) Text(result)
            }
        }
    }
}
