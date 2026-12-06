package com.shanji.server.mcp;

import com.shanji.server.common.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * v1.27.2 外部 MCP server 管理（App 内「MCP 接入 → 外部工具」）。
 *
 * <p>只登记连接信息；工具在每次对话时实时拉取，不在本地缓存工具名单。
 */
@RestController
@RequestMapping("/api/mcp/upstreams")
@RequiredArgsConstructor
public class McpUpstreamApiController {

    private final McpUpstreamService service;

    /** v1.30 D7：readOnly 默认 true——不确定是不是只读的第三方工具，一律当只读处理 */
    public record AddReq(String name, String url, String token, Boolean readOnly) {}

    @GetMapping
    public ApiResponse<List<Map<String, Object>>> list(Authentication auth) {
        Long userId = (Long) auth.getPrincipal();
        List<Map<String, Object>> out = new ArrayList<>();
        for (var e : service.list(userId)) {
            var row = new LinkedHashMap<String, Object>();
            row.put("id", e.getId());
            row.put("name", e.getName());
            row.put("url", e.getUrl());
            row.put("enabled", e.getEnabled() == 1);
            row.put("readOnly", e.getReadOnly() == 1);
            row.put("createdAt", e.getCreatedAt());
            out.add(row);
        }
        return ApiResponse.ok(out);
    }

    @PostMapping
    public ApiResponse<Map<String, Object>> add(Authentication auth, @RequestBody AddReq req) {
        Long userId = (Long) auth.getPrincipal();
        com.shanji.server.mcp.McpUpstreamEntity e;
        try {
            e = service.add(userId, req.name(), req.url(), req.token(),
                req.readOnly() == null || req.readOnly());
        } catch (IllegalArgumentException bad) {
            // v1.30 D7：SSRF/参数校验属于"用户填错了"，回 400 带原因，不要 500 让人以为是服务器炸了
            return ApiResponse.error(400, bad.getMessage());
        }
        var row = new LinkedHashMap<String, Object>();
        row.put("id", e.getId());
        row.put("name", e.getName());
        row.put("url", e.getUrl());
        row.put("readOnly", e.getReadOnly() == 1);
        return ApiResponse.ok(row);
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> remove(Authentication auth, @PathVariable String id) {
        Long userId = (Long) auth.getPrincipal();
        return service.remove(userId, id)
            ? ApiResponse.ok(Map.of("removed", true))
            : ApiResponse.error(404, "外部服务不存在");
    }

    /** 试连：拉一次 tools/list，返回工具名，用来在 App 里确认配置可用 */
    @PostMapping("/{id}/test")
    public ApiResponse<Map<String, Object>> test(Authentication auth, @PathVariable String id) {
        Long userId = (Long) auth.getPrincipal();
        var cat = service.catalog(userId);
        List<String> names = new ArrayList<>();
        for (var t : cat.byName().values()) {
            if (t.upstreamId().equals(id)) names.add(t.originalName());
        }
        var row = new LinkedHashMap<String, Object>();
        row.put("ok", true);
        row.put("count", names.size());
        row.put("tools", names);
        return ApiResponse.ok(row);
    }
}
