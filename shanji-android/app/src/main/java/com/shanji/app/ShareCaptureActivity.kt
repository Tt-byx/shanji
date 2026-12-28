package com.shanji.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.content.IntentCompat
import androidx.compose.material3.Button
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.AiClient
import com.shanji.app.data.AiResult
import com.shanji.app.ui.RecordSheet
import com.shanji.app.data.AppStore
import com.shanji.app.ui.ShoppingSheet
import com.shanji.app.ui.theme.Primary
import com.shanji.app.ui.theme.ShanJiTheme
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 分享入口：在微信/支付宝等 App 截图后，点系统分享 → 闪记。
 * 付款截图进记账表单，未付款商品进入购买分析。无法确认时可重试或手动选择。
 */
class ShareCaptureActivity : ComponentActivity() {

    private enum class AiState { OFF, READING, PREVIEW, LOADING, DONE, INVALID, FAILED }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val gate = AppLockGate(this)
        var payload by mutableStateOf<Pair<String, Uri?>?>(null)
        gate.onUnlocked {
            val shared = runCatching { extractFromIntent(intent) }.getOrNull()
            if (shared == null) {
                Toast.makeText(this, "仅支持分享文本或可读取的图片", Toast.LENGTH_SHORT).show()
                finish()
            } else {
                AppStore.init(this)
                payload = shared
            }
        }

        setContent {
            ShanJiTheme {
                gate.Content {
                    val (textPreset, image) = payload ?: return@Content
                    val state = com.shanji.app.ui.personalState()
                    androidx.compose.runtime.CompositionLocalProvider(com.shanji.app.ui.LocalPersonal provides state) {
                        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                            ShareFlow(textPreset, image) { finish() }
                        }
                    }
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun ShareFlow(textPreset: String, image: Uri?, onClose: () -> Unit) {
        var preview by remember { mutableStateOf<Bitmap?>(null) }
        var aiState by remember { mutableStateOf(if (image == null) AiState.OFF else AiState.READING) }
        var aiResult by remember { mutableStateOf<AiResult?>(null) }
        var purchasedName by remember { mutableStateOf<String?>(null) }

        // An exported share entry point cannot infer consent to send an image to a remote model.
        LaunchedEffect(image, aiState) {
            if (image == null) return@LaunchedEffect
            if (aiState == AiState.READING) {
                val bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { readImage(image) }
                if (aiState == AiState.READING) {
                    preview = bitmap
                    aiState = if (bitmap == null) AiState.INVALID else AiState.PREVIEW
                }
                return@LaunchedEffect
            }
            if (aiState != AiState.LOADING) return@LaunchedEffect
            try {
                val bitmap = requireNotNull(preview)
                val jpeg = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { compressForAi(bitmap) }
                val recognized = AiClient.vision(this@ShareCaptureActivity, jpeg)
                if (aiState != AiState.LOADING) return@LaunchedEffect
                preview = null
                aiResult = recognized
                aiState = AiState.DONE
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (aiState == AiState.LOADING) aiState = AiState.FAILED
            }
        }

        val result = aiResult
        when {
            aiState != AiState.DONE && aiState != AiState.OFF -> {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(36.dp))
                    Text("闪记 · 分享截图", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(24.dp))
                    preview?.let { bmp ->
                        Image(bmp.asImageBitmap(), "分享的截图", contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().height(260.dp))
                    }
                    Spacer(Modifier.height(24.dp))
                    when (aiState) {
                        AiState.READING -> CircularProgressIndicator(color = Primary)
                        AiState.PREVIEW -> {
                            Text("识别时将把压缩后的图片通过服务器发给 AI。请先检查是否含验证码、卡号等信息。",
                                fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(16.dp))
                            Button({ aiState = AiState.LOADING }, Modifier.fillMaxWidth()) { Text("用 AI 识别") }
                        }
                        AiState.LOADING -> {
                            CircularProgressIndicator(color = Primary)
                            Spacer(Modifier.height(16.dp))
                            Text("正在识别账单或商品…", fontSize = 14.sp)
                        }
                        AiState.FAILED -> com.shanji.app.ui.common.AiFailBanner(
                            message = "未识别到明确的付款或商品信息", onRetry = { aiState = AiState.LOADING })
                        else -> Text("图片无法读取或过大，请裁剪后重新分享，或手动填写。")
                    }
                    TextButton(onClick = { preview = null; aiState = AiState.OFF }) { Text("手动记账") }
                    TextButton(onClick = {
                        preview = null
                        aiResult = AiResult(null, null, null, product = true)
                        aiState = AiState.DONE
                    }) { Text("手动分析商品") }
                }
            }
            result?.product == true && purchasedName == null ->
                ShoppingSheet(AppStore.store.txs, onClose, result.productName.orEmpty(), result.productPrice ?: 0.0,
                    onRecord = { purchasedName = it })
            else -> RecordSheet(
                editing = null,
                onDismiss = onClose,
                source = "share",
                presetMerchant = purchasedName ?: result?.merchant ?: textPreset,
                // 商品报价不能作为实付金额。用户选择记账后需另填金额。
                presetAmount = result?.amount,
                presetCategory = if (purchasedName != null) "shopping" else result?.category.orEmpty(),
                presetDateTime = result?.time?.let {
                    runCatching { LocalDateTime.parse(it, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) }.getOrNull()
                }
            )
        }

    }

    private fun extractFromIntent(intent: Intent?): Pair<String, Uri?>? {
        if (intent == null) return null
        val type = intent.type ?: return null
        if (type.startsWith("image/")) {
            val uri = when (intent.action) {
                Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                Intent.ACTION_SEND_MULTIPLE ->
                    IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.firstOrNull()
                else -> null
            } ?: return null
            if (!SharePrivacy.readableSource(uri.scheme, uri.authority)) return null
            return "" to uri
        }
        if (type == "text/plain" && intent.action == Intent.ACTION_SEND) {
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() ?: return null
            return (text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(30) ?: return null) to null
        }
        return null
    }

    /** Keep only a sampled preview in memory. Reject files, resources and oversized streams. */
    private fun readImage(uri: Uri): Bitmap? = try {
        val bytes = contentResolver.openInputStream(uri)?.use { SharePrivacy.readBounded(it) }
        if (bytes == null) null else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val sample = SharePrivacy.sample(bounds.outWidth, bounds.outHeight)
            if (sample == null) null else {
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.let { bmp ->
                    scaled(bmp, 720, 1800).also { if (bmp !== it) bmp.recycle() }
                }
            }
        }
    } catch (_: Exception) {
        null
    }

    /** Re-encode only image pixels. The preview can be displayed or retried concurrently. */
    private fun compressForAi(preview: Bitmap): ByteArray {
        val image = scaled(preview, 480, 1600)
        return try {
            val stream = ByteArrayOutputStream()
            check(image.compress(Bitmap.CompressFormat.JPEG, 60, stream))
            stream.toByteArray()
        } finally {
            if (image !== preview) image.recycle()
        }
    }

    private fun scaled(bmp: Bitmap, width: Int, height: Int): Bitmap {
        val ratio = minOf(width.toDouble() / bmp.width, height.toDouble() / bmp.height)
        if (ratio >= 1.0) return bmp
        return Bitmap.createScaledBitmap(bmp, (bmp.width * ratio).toInt().coerceAtLeast(1),
            (bmp.height * ratio).toInt().coerceAtLeast(1), true)
    }
}
