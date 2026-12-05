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

    @Column(name = "created_at", nullable = false)
    private long createdAt;
}
