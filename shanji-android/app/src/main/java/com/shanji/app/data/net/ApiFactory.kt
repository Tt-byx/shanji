package com.shanji.app.data.net

import android.content.Context
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ConnectionSpec
import retrofit2.Retrofit
import java.util.concurrent.TimeUnit

/* Retrofit 单例工厂：baseUrl 由构建时 BuildConfig.SERVER_URL 固定注入，
   登录页不再展示/允许修改服务器地址（私有配置 server-url.properties 不入库） */
object ApiFactory {

    /** AI 端点路径 → AiUsage 的端点 key（与 AiUsage.label 一一对应） */
    private fun aiEndpoint(path: String): String = when {
        path.contains("/parse") -> "parse"
        path.contains("/vision") -> "vision"
        path.contains("/chat") -> "chat"
        path.contains("/insight") -> "insight"
        path.contains("/subscribe-scan") -> "subscribe"
        path.contains("/duplicate-scan") -> "duplicate"
        path.contains("/classify-batch") -> "classify"
        path.contains("/search-plan") -> "search"
        else -> "other"
    }


    val DEFAULT_URL: String = com.shanji.app.BuildConfig.SERVER_URL

    // encodeDefaults=true：accountId 等默认值字段必须上送，否则服务端收到 null 违反非空约束
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var cachedUrl: String? = null
    private var cachedRetrofit: Retrofit? = null
    private var cachedAuth: AuthApi? = null
    private var cachedSync: SyncApi? = null
    private var cachedAi: AiApi? = null
    private var cachedMcp: McpApi? = null

    fun baseUrl(context: Context): String = DEFAULT_URL

    // Never forward authentication to a redirect target or retry over plaintext.
    internal fun client(timeout: Long = 30): OkHttpClient {
        check(!com.shanji.app.BuildConfig.LOCAL_EDITION) { "本地版不提供网络服务" }
        return OkHttpClient.Builder()
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(timeout, TimeUnit.SECONDS)
            .build()
    }

    private fun retrofit(context: Context): Retrofit {
        val url = baseUrl(context)
        cachedRetrofit?.let { if (url == cachedUrl) return it }
        cachedUrl = url
        cachedAuth = null
        cachedSync = null
        cachedAi = null
        cachedMcp = null
        return Retrofit.Builder()
            .baseUrl(url)
            .client(client())
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .also { cachedRetrofit = it }
    }

    fun auth(context: Context): AuthApi =
        cachedAuth ?: retrofit(context).create(AuthApi::class.java).also { cachedAuth = it }

    fun sync(context: Context): SyncApi =
        cachedSync ?: retrofit(context).create(SyncApi::class.java).also { cachedSync = it }

    /** v1.27 MCP 接入管理（生成/吊销 token） */
    fun mcp(context: Context): McpApi =
        cachedMcp ?: retrofit(context).create(McpApi::class.java).also { cachedMcp = it }

    /**
     * AI 中转：读超时放宽。
     * A-13：服务端最坏路径（含 rewrite 重试 + 上游排队）实测可达 75s，
     * 客户端原来 70s 会把还在跑的请求自己判死、白付一次调用费。抬到 90s 留足余量。
     */
    fun ai(context: Context): AiApi {
        check(!com.shanji.app.data.Ledgers.offline) { "本机账本不提供联网服务" }
        cachedAi?.let { return it }
        val url = baseUrl(context)
        val aiClient = client(90).newBuilder()
            // v1.25 补：读服务端回传的 token 用量（非流式端点走响应头）
            .addInterceptor { chain ->
                val request = chain.request()
                if (com.shanji.app.data.Ledgers.offline) throw java.io.IOException("账本已切换")
                val resp = chain.proceed(if (request.method == "POST") request.newBuilder()
                    .header("Idempotency-Key", java.util.UUID.randomUUID().toString()).build() else request)
                val pt = resp.header("X-Ai-Prompt-Tokens")?.toLongOrNull()
                val ct = resp.header("X-Ai-Completion-Tokens")?.toLongOrNull()
                if (pt != null || ct != null) {
                    com.shanji.app.data.AiUsage.recordTokens(
                        context, aiEndpoint(chain.request().url.encodedPath), pt ?: 0L, ct ?: 0L
                    )
                }
                resp
            }
            .build()
        return Retrofit.Builder()
            .baseUrl(url)
            .client(aiClient)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(AiApi::class.java)
            .also { cachedAi = it }
    }
}
