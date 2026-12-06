package com.shanji.server.mcp;

import jakarta.persistence.*;
import lombok.*;

/** v1.27.2 外部 MCP server 登记（V6 迁移）。 */
@Entity(name = "McpUpstream")
@Table(name = "mcp_upstream")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class McpUpstreamEntity {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(length = 32, nullable = false)
    private String name;

    @Column(length = 200, nullable = false)
    private String url;

    /**
     * 上游要求的 Authorization token（明文，仅本服务端使用；不含闪记的任何凭证）
     *
     * v1.30 #11：@Builder.Default 必须加——Lombok 的 @Builder 默认忽略字段初始化器，
     * builder() 不显式传 token 时会得到 null 而不是这里的 ""。列是 NOT NULL DEFAULT ''，
     * 一旦 null 落库就报约束错误；而且下游到处用 token.isBlank()，null 会直接 NPE。
     */
    @Builder.Default
    @Column(length = 200)
    private String token = "";

    @Column(nullable = false)
    private int enabled;

    /**
     * v1.30 D7：这个上游是不是只读的（1 = 只读，0 = 允许写）。
     *
     * 默认 1：不能假设第三方 MCP 的工具都是读的。非只读的上游工具**不下发给模型**——
     * 客户端没有代它执行的能力，服务端也不能替用户按写操作。
     *
     * v1.30 #11：@Builder.Default 必须加。否则 Lombok builder 会用 int 默认值 0 覆盖这里的初始化器，
     * 结果是「用 builder 建出来的实体默认允许写」，D7 的只读兜底在最关键处失效（验证过的坑）。
     * 注意 AllArgsConstructor 不受影响，DB 侧还有 V9 的 DEFAULT 1 兜底。
     */
    @Builder.Default
    @Column(name = "read_only", nullable = false)
    private int readOnly = 1;

    @Column(name = "created_at", nullable = false)
    private long createdAt;
}