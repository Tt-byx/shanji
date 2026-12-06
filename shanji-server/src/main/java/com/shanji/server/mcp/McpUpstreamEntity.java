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

    /** 上游要求的 Authorization token（明文，仅本服务端使用；不含闪记的任何凭证） */
    @Column(length = 200)
    private String token = "";

    @Column(nullable = false)
    private int enabled;

    /**
     * v1.30 D7：这个上游是不是只读的（1 = 只读，0 = 允许写）。
     *
     * 默认 1：不能假设第三方 MCP 的工具都是读的。非只读的上游工具**不下发给模型**——
     * 客户端没有代它执行的能力，服务端也不能替用户按写操作。
     */
    @Column(name = "read_only", nullable = false)
    private int readOnly = 1;

    @Column(name = "created_at", nullable = false)
    private long createdAt;
}
