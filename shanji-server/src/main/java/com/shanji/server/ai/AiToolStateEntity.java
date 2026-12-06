package com.shanji.server.ai;

import jakarta.persistence.*;
import lombok.*;

/**
 * v1.33 外部工具熔断状态（V11 迁移）。
 *
 * <p>每个 (user_id, tool_name) 最多一行：工具被熔断时 upsert，用户手动恢复时 upsert，
 * 没触发过的工具不落行——避免每拉一次工具列表就写一批空状态。
 */
@Entity(name = "AiToolState")
@Table(name = "ai_tool_state")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class AiToolStateEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "tool_name", length = 64, nullable = false)
    private String toolName;

    /** 触发熔断的时刻；null 表示当前未熔断（可为空，所以这里不能加 @Builder.Default） */
    @Column(name = "tripped_at")
    private Long trippedAt;

    /**
     * 熔断原因（给用户在 App 里看，不是给日志看）。
     *
     * @Builder.Default 必须保留：列是 NOT NULL DEFAULT ''，而 Lombok builder 会绕过字段初始化器，
     * builder 不传 tripReason 时得到 null，落库直接违反约束——熔断写入失败，工具却还在继续被调用。
     */
    @Builder.Default
    @Column(name = "trip_reason", length = 200, nullable = false)
    private String tripReason = "";

    /** 最近一次手动恢复的时刻，同时是健康度统计窗口的起点；null 表示从未恢复（可为空） */
    @Column(name = "reset_at")
    private Long resetAt;
}