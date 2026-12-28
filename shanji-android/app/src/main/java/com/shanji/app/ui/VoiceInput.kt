package com.shanji.app.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * 语音记账：调用系统 SpeechRecognizer（可能联网）识别出一句话，
 * 再走已有的 /api/ai/parse 解析成账单字段——语音只负责「把话变成字」。
 *
 * 回调都发生在主线程（SpeechRecognizer 必须在主线程创建/调用）。
 * 回调字段是 var，调用方每次重组时重新赋值，避免闭包捕获过期状态。
 */
class VoiceInput(private val context: Context) {

    /** 识别出的完整句子 */
    var onResult: (String) -> Unit = {}

    /** 录音状态变化（true=正在听） */
    var onStateChange: (Boolean) -> Unit = {}

    /** 处理中状态变化（true=已停止收音、等识别结果）：UI 显示「识别中」 */
    var onProcessingChange: (Boolean) -> Unit = {}

    /** 识别失败（已翻成人话） */
    var onFail: (String) -> Unit = {}

    var listening = false
        private set

    var processing = false
        private set

    private var recognizer: SpeechRecognizer? = null

    /** 系统有没有装语音识别服务（部分模拟器没有） */
    fun available(): Boolean =
        runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

    fun start() {
        if (listening || processing) return
        if (!available()) { onFail("这台设备没有语音识别服务"); return }
        try {
            val r = SpeechRecognizer.createSpeechRecognizer(context)
            recognizer = r
            r.setRecognitionListener(listener(r))
            listening = true
            onStateChange(true)
            r.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "说一句要记的账")
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
            )
        } catch (e: RuntimeException) {
            stop()
            onFail("无法启动语音服务，请检查麦克风权限或改用手动输入")
        }
    }

    // 用户取消、离开页面或应用进入后台时，先作废本轮回调，再断开系统服务。
    fun stop() {
        val old = recognizer ?: return
        recognizer = null
        runCatching { old.cancel() }
        runCatching { old.destroy() }
        finish()
    }

    private fun finish() {
        val old = recognizer
        recognizer = null
        runCatching { old?.destroy() }
        listening = false
        processing = false
        onStateChange(false)
        onProcessingChange(false)
    }

    private fun listener(owner: SpeechRecognizer) = object : RecognitionListener {
        override fun onResults(results: Bundle?) {
            if (recognizer !== owner) return
            finish()
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()?.trim().orEmpty()
            if (text.isNotEmpty()) onResult(text) else onFail("没听清，再说一次")
        }

        override fun onError(errorCode: Int) {
            if (recognizer !== owner) return
            finish()
            onFail(msgOf(errorCode))
        }

        override fun onEndOfSpeech() {
            if (recognizer !== owner) return
            // 正常顺序是 onEndOfSpeech →（网络延迟）→ onResults。
            // 保持 listening（UI 显示录音中），另置 processing=「识别中」；
            // 收音结束后按钮暂时禁用，离开页面仍可取消。
            processing = true
            onProcessingChange(true)
        }

        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
        override fun onPartialResults(partialResults: Bundle?) {}
    }

    private fun msgOf(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "录音出错了，检查一下麦克风"
        SpeechRecognizer.ERROR_CLIENT -> "语音服务忙，再试一次"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "没有麦克风权限"
        SpeechRecognizer.ERROR_NETWORK -> "网络不通，稍后再试"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "网络太慢，稍后再试"
        SpeechRecognizer.ERROR_NO_MATCH -> "没听清，再说一次"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "识别服务忙，再试一次"
        SpeechRecognizer.ERROR_SERVER -> "语音服务不可用"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "没听到声音，再说一次"
        else -> "没识别出来，再试一次"
    }
}
