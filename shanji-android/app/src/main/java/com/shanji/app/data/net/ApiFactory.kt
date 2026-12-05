package com.shanji.app.data.net

import android.content.Context
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import java.util.concurrent.TimeUnit

/* Retrofit 单例工厂：baseUrl 由构建时 BuildConfig.SERVER_URL 固定注入，
   登录页不再展示/允许修改服务器地址（私有配置 server-url.properties 不入库） */
object ApiFactory {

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

    private fun client(): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            // A16：同步读超时 15s 太紧——新设备首次同步要一次拉全部账单+账户+预算+固定支出，
            // 几千行在慢网下 15s 直接被自己判死。放宽到 30s（服务端 pull 无分页参数，客户端侧续拉）。
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(
                HttpLoggingInterceptor().apply {
                    level = HttpLoggingInterceptor.Level.BASIC
                }
            )
            .build()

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
        cachedAi?.let { return it }
        val url = baseUrl(context)
        val aiClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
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
