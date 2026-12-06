package com.shanji.server.ai;

import jakarta.persistence.*;
import lombok.*;

/**
 * 读类工具审计（v1.29，调研 §七「工具调用可追溯率 100%」）。
 *
 * <p>写类工具回客户端执行、由客户端 {@code tool_calls} 表落审计；读类工具（query_tx / trend …）
 * 在服务端直跑，客户端完全看不到这次调用，所以必须在服务端落一行。
 *
 * <p>只存实参摘要与结果长度，不存结果正文：审计是为了「可追溯」，不是把用户账单再抄一份。
 */
@Entity(name = "AiToolAudit")
@Table(name = "ai_tool_audit")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class AiToolAuditEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "tool_name", length = 64, nullable = false)
    private String toolName;

    @Column(length = 500, nullable = false)
    private String args = "";

    @Column(name = "result_len", nullable = false)
    private int resultLen;

    @Column(nullable = false)
    private long at;
}