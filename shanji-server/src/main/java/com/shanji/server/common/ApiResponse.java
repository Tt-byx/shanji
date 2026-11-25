package com.shanji.server.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ApiResponse<T> {
    private int code;      // 0 成功，非 0 失败
    private String message;
    private T data;

    /**
     * 可选错误码（A-09）：给客户端做结构化判定，避免去匹配 message 里的中文文案
     * （文案一改客户端就失效，v1.20 之前限流判定就是这么坏的）。
     * 只在需要机器判定的错误上填（目前限流 → "AI_BUSY"），其余为 null；
     * @JsonInclude(NON_NULL) 保证 null 时字段根本不出现在 JSON 里，
     * 老客户端（ignoreUnknownKeys）和现有接口序列化都不受影响。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String errorCode;

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(0, "ok", data, null);
    }

    public static <T> ApiResponse<T> error(int code, String message) {
        return new ApiResponse<>(code, message, null, null);
    }

    /** 带机器可读错误码的失败（限流类）：客户端优先看 errorCode，message 仍给人看 */
    public static <T> ApiResponse<T> error(int code, String message, String errorCode) {
        return new ApiResponse<>(code, message, null, errorCode);
    }
}
