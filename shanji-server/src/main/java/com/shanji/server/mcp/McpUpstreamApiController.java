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

    /**
     * 试连：拉一次 tools/list，返回工具名，用来在 App 里确认配置可用。
     *
     * <p>v1.33：catalog 是实时拉取（会发网络请求），这里只在拉取结果上多拼几项解释信息——
     * 以前失败只写服务端日志，App 只能看到"0 个工具"，用户分不清是连不上、没声明只读还是被熔断。
     */
    @PostMapping("/{id}/test")
    public ApiResponse<Map<String, Object>> test(Authentication auth, @PathVariable String id) {
        Long userId = (Long) auth.getPrincipal();
        var cat = service.catalog(userId);
        var up = service.list(userId).stream().filter(x -> x.getId().equals(id)).findFirst().orElse(null);
        if (up == null) return ApiResponse.error(404, "外部服务不存在");

        // tools 保持"原始工具名"：老客户端只认这个字段，格式一行不能变
        List<String> names = new ArrayList<>();
        // toolDetails 给新客户端：多带上 per-tool 只读声明，App 才能解释"这个工具为什么这样"
        List<Map<String, Object>> details = new ArrayList<>();
        boolean anyHint = false;
        for (var t : cat.byName().values()) {
            if (!t.upstreamId().equals(id)) continue;
            names.add(t.originalName());
            anyHint |= t.readOnlyHint();
            var d = new LinkedHashMap<String, Object>();
            d.put("name", t.fullName());
            d.put("originalName", t.originalName());
            d.put("readOnly", true); // 能下发的一定只读（catalog 里已按只读条件筛过）
            d.put("readOnlyHint", t.readOnlyHint());
            details.add(d);
        }

        // 熔断清单按 fullName 前缀归属到本上游：前缀的拼法与 catalog 生成工具名时完全一致
        String prefix = "mcp_" + up.getId().substring(Math.max(0, up.getId().length() - 6)) + "_";
        List<Map<String, Object>> tripped = new ArrayList<>();
        for (var e : cat.tripped().entrySet()) {
            if (!e.getKey().startsWith(prefix)) continue;
            var tr = new LinkedHashMap<String, Object>();
            tr.put("name", e.getKey());
            tr.put("rate", Integer.parseInt(e.getValue()));
            tripped.add(tr);
        }
        // 可写上游里只有声明了 readOnlyHint 的工具能走到熔断，所以"被熔断"本身就证明它声明过只读
        if (!(up.getReadOnly() == 1) && !tripped.isEmpty()) anyHint = true;

        String error = cat.errors().getOrDefault(id, "");
        boolean readOnlyUpstream = up.getReadOnly() == 1;
        var row = new LinkedHashMap<String, Object>();
        row.put("ok", error.isEmpty());
        row.put("error", error);
        row.put("count", names.size());
        row.put("tools", names);
        row.put("toolDetails", details);
        row.put("readOnlyUpstream", readOnlyUpstream);
        row.put("tripped", tripped);
        row.put("hint", testHint(error, names.size(), readOnlyUpstream, anyHint, tripped.size()));
        return ApiResponse.ok(row);
    }

    /** 试连接口给用户的一句人话：说清"为什么没看到工具"，空串表示一切正常无需解释 */
    private static String testHint(String error, int count, boolean readOnlyUpstream,
                                   boolean anyHint, int trippedCount) {
        if (!error.isEmpty()) return "连不上或上游报错：" + error;
        if (count == 0 && !readOnlyUpstream && !anyHint) {
            return "该上游声明为可写，且工具没有声明只读（readOnlyHint），为安全起见不下发给 AI";
        }
        if (count == 0 && trippedCount > 0) {
            return "工具成功率过低已被熔断，可在 App「工具健康度」里恢复";
        }
        return "";
    }
}
