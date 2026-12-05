package com.shanji.server.mcp;

import jakarta.persistence.*;
import lombok.*;

/**
 * v1.27 MCP Server 接入凭证（V5 迁移）。
 *
 * <p>只存 SHA-256(token) 哈希，明文只在生成时返回一次；revoked=1 立即失效。
 */
@Entity(name = "McpToken")
@Table(name = "mcp_token")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class McpTokenEntity {

    @Id
    @Column(name = "token_hash", length = 64)
    private String tokenHash;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(length = 64)
    private String label = "";

    @Column(name = "created_at", nullable = false)
    private long createdAt;

    @Column(name = "last_used_at", nullable = false)
    private long lastUsedAt;

    @Column(nullable = false)
    private int revoked;
}
