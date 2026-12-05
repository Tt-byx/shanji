package com.shanji.server.ai;

import jakarta.persistence.*;
import lombok.*;

/**
 * v1.26 服务端 AI 任务态（V7 迁移）。
 *
 * <p>只落「正文 + 动作 + 终态」：SSE 仍然按 offset 续传，重启后已完成的正文不丢。
 * 生成中的任务在重启时会中断（线程没了），读取时明确告知而不是假装还在跑。
 */
@Entity(name = "AiTask")
@Table(name = "ai_task")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class AiTaskEntity {

    @Id
    @Column(length = 32)
    private String id;

    @Column(name = "user_id")
    private Long userId;

    @Lob
    @Column(columnDefinition = "MEDIUMTEXT")
    private String content = "";

    @Lob
    @Column(columnDefinition = "TEXT")
    private String act = "";

    @Column(length = 8)
    private String status = "ok";

    private int done;

    @Column(name = "created_at", nullable = false)
    private long createdAt;

    @Column(name = "updated_at", nullable = false)
    private long updatedAt;
}
