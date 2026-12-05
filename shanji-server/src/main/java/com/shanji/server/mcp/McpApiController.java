package com.shanji.server.mcp;

import com.shanji.server.common.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * v1.27 MCP 接入管理（App 内「MCP 接入」页用，JWT 鉴权）。
 *
 * <p>生成 / 列出 / 吊销 MCP token，并给出 Claude Code / Cursor / Claude Desktop
 * 三份可直接粘贴的配置片段。
 */
@RestController
@RequestMapping("/api/mcp")
@RequiredArgsConstructor
public class McpApiController {

    private final McpTokenService tokenService;

    private static String base(HttpServletRequest req) {
        String proto = req.getHeader("X-Forwarded-Proto");
        if (proto == null || proto.isBlank()) proto = req.getScheme();
        String host = req.getHeader("X-Forwarded-Host");
        if (host == null || host.isBlank()) host = req.getHeader("Host");
        if (host == null || host.isBlank()) host = "8.148.21.121:8080";
        return proto + "://" + host;
    }

    private static Map<String, String> snippets(String endpoint, String token) {
        String t = token == null ? "<你的 MCP token>" : token;
        String code = "claude mcp add --transport http shanji " + endpoint
            + " --header \"Authorization: Bearer " + t + "\"";
        String cursor = """
            {
              "mcpServers": {
                "shanji": {
                  "url": "%s",
                  "headers": { "Authorization": "Bearer %s" }
                }
              }
            }""".formatted(endpoint, t);
        String desktop = """
            {
              "mcpServers": {
                "shanji": {
                  "command": "npx",
                  "args": [
                    "-y", "mcp-remote", "%s",
                    "--header", "Authorization: Bearer %s"
                  ]
                }
              }
            }""".formatted(endpoint, t);
        var m = new LinkedHashMap<String, String>();
        m.put("claudeCode", code);
        m.put("cursor", cursor);
        m.put("claudeDesktop", desktop);
        return m;
    }

    public record CreateReq(String label) {}

    @PostMapping("/tokens")
    public ApiResponse<Map<String, Object>> create(Authentication auth, @RequestBody(required = false) CreateReq req,
                                                   HttpServletRequest http) {
        Long userId = (Long) auth.getPrincipal();
        String label = req == null || req.label() == null ? "" : req.label();
        var created = tokenService.create(userId, label);
        String endpoint = base(http) + "/mcp";
        var data = new LinkedHashMap<String, Object>();
        data.put("token", created.token());
        data.put("id", McpTokenService.publicId(created.meta()));
        data.put("label", created.meta().getLabel());
        data.put("createdAt", created.meta().getCreatedAt());
        data.put("endpoint", endpoint);
        data.put("snippets", snippets(endpoint, created.token()));
        return ApiResponse.ok(data);
    }

    @GetMapping("/tokens")
    public ApiResponse<List<Map<String, Object>>> list(Authentication auth, HttpServletRequest http) {
        Long userId = (Long) auth.getPrincipal();
        String endpoint = base(http) + "/mcp";
        List<Map<String, Object>> out = new ArrayList<>();
        for (var e : tokenService.list(userId)) {
            var row = new LinkedHashMap<String, Object>();
            row.put("id", McpTokenService.publicId(e));
            row.put("label", e.getLabel());
            row.put("createdAt", e.getCreatedAt());
            row.put("lastUsedAt", e.getLastUsedAt());
            row.put("revoked", e.getRevoked() == 1);
            out.add(row);
        }
        return ApiResponse.ok(out);
    }

    @DeleteMapping("/tokens/{id}")
    public ApiResponse<Map<String, Object>> revoke(Authentication auth, @PathVariable String id) {
        Long userId = (Long) auth.getPrincipal();
        boolean ok = tokenService.revoke(userId, id);
        return ok ? ApiResponse.ok(Map.of("revoked", true))
                  : ApiResponse.error(404, "token 不存在");
    }

    /** 配置片段（不创建 token）：给「我已有 token，只要配置」的场景 */
    @GetMapping("/config")
    public ApiResponse<Map<String, Object>> config(Authentication auth, HttpServletRequest http) {
        Long userId = (Long) auth.getPrincipal();
        String endpoint = base(http) + "/mcp";
        var data = new LinkedHashMap<String, Object>();
        data.put("endpoint", endpoint);
        data.put("snippets", snippets(endpoint, null));
        data.put("tokenCount", tokenService.list(userId).stream().filter(t -> t.getRevoked() == 0).count());
        return ApiResponse.ok(data);
    }
}
