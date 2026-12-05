package com.shanji.server.ai;

import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * v1.25 补：把 AiService 采集到的 token 用量写进响应头。
 *
 * <p>用响应头而非改所有 DTO：客户端各类 AI 请求共用同一个 OkHttp 拦截器，
 * 一处读取即可覆盖 parse/vision/chat/insight/... 全部端点。
 */
@ControllerAdvice
public class AiUsageAdvice implements ResponseBodyAdvice<Object> {

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(
        Object body, MethodParameter returnType, MediaType selectedContentType,
        Class<? extends HttpMessageConverter<?>> selectedConverterType,
        ServerHttpRequest request, ServerHttpResponse response
    ) {
        long[] u = AiUsageContext.get();
        if (u != null && response instanceof ServletServerHttpResponse servlet) {
            var h = servlet.getServletResponse();
            h.setHeader("X-Ai-Prompt-Tokens", String.valueOf(u[0]));
            h.setHeader("X-Ai-Completion-Tokens", String.valueOf(u[1]));
            // 浏览器/OkHttp 跨域读取需要暴露头（App 同源不需要，但调试/网页端需要）
            h.setHeader("Access-Control-Expose-Headers", "X-Ai-Prompt-Tokens, X-Ai-Completion-Tokens");
        }
        AiUsageContext.clear();
        return body;
    }
}
