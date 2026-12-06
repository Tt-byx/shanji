package com.shanji.server.ai;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 工具审计（v1.29，调研 §七「工具调用可追溯率 100%」；v1.30 补 ok/error）。
 *
 * <p>写类工具回客户端执行、由客户端 {@code tool_calls} 表落审计；读类工具（query_tx / trend …）
 * 在服务端直跑，客户端完全看不到这次调用，所以必须在服务端落一行。
 *
 * <p>只存实参摘要与结果长度，不存结果正文：审计是为了「可追溯」，不是把用户账单再抄一份。
 *
 * <p>v1.30 D9 收尾新增 {@code ok}/{@code error}：
 * 原来只有"调用发生了"这一条事实，失败的调用（账单不存在、金额非法）根本不落库，
 * 结果审计表里只剩成功记录，等于「失败的操作最需要留痕」这条要求完全落空。
 * 现在成功 ok=1、失败 ok=0，失败时把异常消息前 300 字存进 error，排障时能直接看出原因。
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

    /**
     * 实参摘要（已截断）。
     *
     * @Builder.Default 同样是必须的：列是 NOT NULL，而 Lombok builder 会绕过这里的 ""，
     * 一旦某条审计 builder 没显式传 args 就会试图写 null 进 NOT NULL 列——审计写入失败，
     * 调用本身却已提交，等于丢了这条留痕。编译期 Lombok 也会对此给警告。
     */
    @Builder.Default
    @Column(length = 500, nullable = false)
    private String args = "";

    @Column(name = "result_len", nullable = false)
    private int resultLen;

    /**
     * v1.30 D9：1=调用成功，0=工具抛异常。
     *
     * @Builder.Default 必须保留：否则 builder 不传 ok 时 Lombok 生成的构造器会绕过字段初始化器，
     * 成功记录会被写成 0（"全部失败"的假象）。默认 1 也与 DB 的 DEFAULT 1 一致。
     *
     * @JdbcTypeCode(SqlTypes.TINYINT) 是为了匹配 V10 迁移里的 TINYINT 列：
     * 项目其它 int 列都是 INT，而 spring.jpa.hibernate.ddl-auto=validate 会在启动时校验列类型，
     * 若这里让 Hibernate 按 int 推断成 INTEGER，validate 会报 "wrong column type" 直接启动失败。
     */
    @Builder.Default
    @JdbcTypeCode(SqlTypes.TINYINT)
    @Column(nullable = false)
    private int ok = 1;

    /** v1.30 D9：失败原因（异常消息前 300 字）；成功时为空串，不存正常结果正文 */
    @Builder.Default
    @Column(length = 300)
    private String error = "";

    @Column(nullable = false)
    private long at;
}