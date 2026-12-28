package com.shanji.app.data.net

import com.shanji.app.data.db.AccountEntity
import com.shanji.app.data.db.BudgetEntity
import com.shanji.app.data.db.RecurringEntity
import com.shanji.app.data.db.TxEntity
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/* ---- 与后端 ApiResponse 包装对齐的 DTO ---- */

@Serializable
data class ApiResponse<T>(
    val code: Int,
    val message: String = "",
    val data: T? = null
)

@Serializable
data class AuthRequest(
    val username: String,
    val password: String,
    val channel: String = "account",
    val code: String? = null   // 预留：手机号验证码
)

@Serializable
data class AuthData(
    val token: String,
    val expiresAt: Long = 0,
    val username: String = ""
)

@Serializable
data class PushRequest(
    val txs: List<TxEntity> = emptyList(),
    val accounts: List<AccountEntity> = emptyList(),
    val budgets: List<BudgetEntity> = emptyList(),
    val fixeds: List<RecurringEntity> = emptyList()   // 固定支出（订阅+周期规则），F8 进云同步
)

@Serializable
data class PushData(
    val serverTime: Long = 0,
    val accepted: Int = 0
)

@Serializable
data class PullData(
    val serverTime: Long = 0,
    val txs: List<TxEntity> = emptyList(),
    val accounts: List<AccountEntity> = emptyList(),
    val budgets: List<BudgetEntity> = emptyList(),
    val fixeds: List<RecurringEntity> = emptyList()
)

@Serializable
data class HealthData(
    val status: String = "",
    val service: String = "",
    val time: Long = 0
)

/* ---- Retrofit 接口 ---- */

interface AuthApi {
    @POST("api/auth/register")
    suspend fun register(@Body req: AuthRequest): ApiResponse<AuthData>

    @POST("api/auth/login")
    suspend fun login(@Body req: AuthRequest): ApiResponse<AuthData>
}

@Serializable
data class PersonalItem(val kind: String, val key: String, val payload: String, val updatedAt: Long, val deleted: Int)

@Serializable
data class PersonalRequest(val items: List<PersonalItem>)

@Serializable
data class PersonalResponse(val items: List<PersonalItem>, val serverTime: Long)

interface SyncApi {
    @POST("api/sync/personal/v2")
    suspend fun personal(
        @Header("Authorization") bearer: String,
        @Body req: PersonalRequest
    ): ApiResponse<PersonalResponse>

    @GET("api/sync/pull")
    suspend fun pull(
        @Header("Authorization") bearer: String,
        @Query("since") since: Long
    ): ApiResponse<PullData>

    @POST("api/sync/push")
    suspend fun push(
        @Header("Authorization") bearer: String,
        @Body req: PushRequest
    ): ApiResponse<PushData>

    @GET("api/health")
    suspend fun health(): HealthData
}


/* ---- v1.27 MCP 接入 ---- */

@Serializable
data class McpTokenReq(val label: String = "")

@Serializable
data class McpSnippets(
    val claudeCode: String = "",
    val cursor: String = "",
    val claudeDesktop: String = ""
)

@Serializable
data class McpTokenCreated(
    val token: String = "",
    val id: String = "",
    val label: String = "",
    val createdAt: Long = 0,
    val endpoint: String = "",
    val snippets: McpSnippets = McpSnippets()
)

@Serializable
data class McpTokenItem(
    val id: String = "",
    val label: String = "",
    val createdAt: Long = 0,
    val lastUsedAt: Long = 0,
    val revoked: Boolean = false
)

@Serializable
data class McpRevoked(val revoked: Boolean = false)

@Serializable
data class McpUpstreamReq(
    val name: String = "",
    val url: String = "",
    val token: String = "",
    /**
     * v1.31 D7：这个上游是否只读。默认 true —— 协议里没有 per-tool 只读标记，
     * 服务端无法判断哪个工具会写，只能按上游粒度由用户显式声明。
     * 少了这个字段时服务端也默认 true（老客户端不会因此放开写权限）。
     */
    val readOnly: Boolean = true
)

@Serializable
data class McpUpstreamItem(
    val id: String = "",
    val name: String = "",
    val url: String = "",
    val enabled: Boolean = true,
    val readOnly: Boolean = true,
    val createdAt: Long = 0
)

@Serializable
data class McpUpstreamAdded(val id: String = "", val name: String = "", val url: String = "")

/** v1.33：试连时每个工具的只读来源（上游只读 / 工具自带 readOnlyHint） */
@Serializable
data class McpUpstreamTool(
    val name: String = "",
    val originalName: String = "",
    val readOnly: Boolean = true,
    val readOnlyHint: Boolean = false
)

@Serializable
data class McpTrippedTool(val name: String = "", val rate: Int = 0)

/**
 * v1.33：试连结果不再是「可用：N 个工具」这一句。
 * - ok=false + error：连不上/上游报错，原因原样透出（v1.31 遗留：被拒和空目录原来长得一样）；
 * - hint：面向用户的一句话解释为什么是 0 个工具；
 * - toolDetails：每个工具是否只读、只读是来自上游声明还是工具自带 readOnlyHint。
 */
@Serializable
data class McpUpstreamTest(
    val ok: Boolean = false,
    val count: Int = 0,
    val tools: List<String> = emptyList(),
    val toolDetails: List<McpUpstreamTool> = emptyList(),
    val error: String = "",
    val hint: String = "",
    val readOnlyUpstream: Boolean = true,
    val tripped: List<McpTrippedTool> = emptyList()
)

interface McpApi {
    @POST("api/mcp/tokens")
    suspend fun createToken(
        @Header("Authorization") bearer: String,
        @Body req: McpTokenReq
    ): ApiResponse<McpTokenCreated>

    @GET("api/mcp/tokens")
    suspend fun listTokens(
        @Header("Authorization") bearer: String
    ): ApiResponse<List<McpTokenItem>>

    @DELETE("api/mcp/tokens/{id}")
    suspend fun revokeToken(
        @Header("Authorization") bearer: String,
        @Path("id") id: String
    ): ApiResponse<McpRevoked>

    @GET("api/mcp/upstreams")
    suspend fun listUpstreams(
        @Header("Authorization") bearer: String
    ): ApiResponse<List<McpUpstreamItem>>

    @POST("api/mcp/upstreams")
    suspend fun addUpstream(
        @Header("Authorization") bearer: String,
        @Body req: McpUpstreamReq
    ): ApiResponse<McpUpstreamAdded>

    @DELETE("api/mcp/upstreams/{id}")
    suspend fun removeUpstream(
        @Header("Authorization") bearer: String,
        @Path("id") id: String
    ): ApiResponse<McpRevoked>

    @POST("api/mcp/upstreams/{id}/test")
    suspend fun testUpstream(
        @Header("Authorization") bearer: String,
        @Path("id") id: String
    ): ApiResponse<McpUpstreamTest>
}
