package com.shanji.server.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * v1.27 MCP Server（Streamable HTTP，stateless）。
 *
 * <p>端点 {@code POST /mcp}，JSON-RPC 2.0。鉴权走 {@code Authorization: Bearer sjm_xxx}
 * （与 App 的 JWT 完全分离，单独吊销、单独审计）。
 *
 * <p>支持 initialize / notifications/initialized / ping / tools/list / tools/call /
 * resources/list / prompts/list。无服务端主动推送，故 GET 返回 405（规范允许）。
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class McpController {

    private static final String PROTOCOL = "2025-06-18";
    private static final String SERVER_NAME = "shanji-mcp";
    private static final String SERVER_VERSION = "1.27.0";

    private final McpTokenService tokenService;
    private final McpTools tools;
    private final ObjectMapper M = new ObjectMapper();

    @PostMapping(value = "/mcp", produces = {MediaType.APPLICATION_JSON_VALUE, "application/json"})
    public ResponseEntity<String> rpc(
        @RequestHeader(value = "Authorization", required = false) String auth,
        @RequestHeader(value = "Mcp-Session-Id", required = false) String sessionId,
        @RequestHeader(value = "MCP-Protocol-Version", required = false) String protocolHeader,
        @RequestBody(required = false) String raw,
        HttpServletRequest request
    ) {
        String token = bearer(auth);
        Long userId = tokenService.resolve(token).orElse(null);
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .header("WWW-Authenticate", "Bearer realm=\"shanji\", error=\"invalid_token\"")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32001,\"message\":\"无效或已吊销的 MCP token\"}}");
        }
        if (raw == null || raw.isBlank()) {
            return ResponseEntity.badRequest().body("{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32700,\"message\":\"空请求\"}}");
        }
        JsonNode req;
        try {
            req = M.readTree(raw);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body("{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32700,\"message\":\"JSON 解析失败\"}}");
        }
        if (req.isArray()) {
            if (req.isEmpty() || req.size() > 32) {
                return ResponseEntity.badRequest().body(
                    "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32600,\"message\":\"批量请求需包含 1 至 32 项\"}}");
            }
            // 批量请求：逐条处理，通知无响应则跳过
            ArrayNode arr = M.createArrayNode();
            for (JsonNode one : req) {
                var r = handle(userId, one, sessionId, protocolHeader);
                if (r != null) arr.add(r);
            }
            if (arr.isEmpty()) return ResponseEntity.accepted().build();
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(arr.toString());
        }
        boolean notification = !req.has("id") || req.get("id").isNull();
        ObjectNode resp = handle(userId, req, sessionId, protocolHeader);
        if (resp == null) {
            return ResponseEntity.accepted().build();
        }
        var builder = ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON);
        if (sessionId == null) builder.header("Mcp-Session-Id", UUID.randomUUID().toString());
        return builder.body(resp.toString());
    }

    /** 未开启服务端推送流的客户端会 GET；规范允许 405。 */
    @GetMapping("/mcp")
    public ResponseEntity<Void> get() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).header("Allow", "POST").build();
    }

    private static String bearer(String header) {
        if (header == null) return null;
        String h = header.trim();
        if (h.regionMatches(true, 0, "Bearer ", 0, 7)) return h.substring(7).trim();
        return null;
    }

    private ObjectNode handle(Long userId, JsonNode req, String sessionId, String protocolHeader) {
        ObjectNode resp = M.createObjectNode();
        resp.put("jsonrpc", "2.0");
        JsonNode id = req.get("id");
        if (id != null && !id.isNull()) resp.set("id", id);
        String method = req.path("method").asText("");
        JsonNode params = req.has("params") ? req.get("params") : M.createObjectNode();
        try {
            switch (method) {
                case "initialize" -> {
                    var result = M.createObjectNode();
                    String asked = params.path("protocolVersion").asText(PROTOCOL);
                    result.put("protocolVersion", asked.isBlank() ? PROTOCOL : asked);
                    var caps = result.putObject("capabilities");
                    caps.putObject("tools").put("listChanged", false);
                    var info = result.putObject("serverInfo");
                    info.put("name", SERVER_NAME);
                    info.put("version", SERVER_VERSION);
                    result.put("instructions",
                        "闪记账本 MCP。读类工具直接查云同步账本；写类工具按 LWW 同步到手机。"
                        + "金额单位元，日期 YYYY-MM-DD，月份 YYYY-MM。写操作前请先向用户确认。");
                    resp.set("result", result);
                }
                case "notifications/initialized", "notifications/cancelled" -> {
                    return null;
                }
                case "ping" -> resp.set("result", M.createObjectNode());
                case "tools/list" -> {
                    var result = M.createObjectNode();
                    var arr = M.createArrayNode();
                    for (var t : tools.all()) {
                        var node = M.createObjectNode();
                        node.put("name", t.name());
                        node.put("title", t.title());
                        node.put("description", t.description());
                        node.set("inputSchema", M.valueToTree(t.inputSchema()));
                        // v1.33：MCP 标准的 per-tool 只读声明。没有这个字段，任何 MCP client
                        // （包括闪记自己把别的上游接进来时）都只能靠"上游整体只读"这种粗粒度判断。
                        var ann = M.createObjectNode();
                        ann.put("readOnlyHint", tools.isReadOnly(t.name()));
                        node.set("annotations", ann);
                        arr.add(node);
                    }
                    result.set("tools", arr);
                    resp.set("result", result);
                }
                case "tools/call" -> {
                    String name = params.path("name").asText("");
                    Map<String, Object> args = new LinkedHashMap<>();
                    JsonNode a = params.path("arguments");
                    if (a.isObject()) {
                        args = M.convertValue(a, M.getTypeFactory()
                            .constructMapType(Map.class, String.class, Object.class));
                    }
                    var result = M.createObjectNode();
                    try {
                        String text = tools.call(userId, name, args);
                        var content = M.createArrayNode();
                        var item = M.createObjectNode();
                        item.put("type", "text");
                        item.put("text", text);
                        content.add(item);
                        result.set("content", content);
                        result.put("isError", false);
                    } catch (Exception e) {
                        log.warn("MCP tool failed: {}", e.getClass().getSimpleName());
                        var content = M.createArrayNode();
                        var item = M.createObjectNode();
                        item.put("type", "text");
                        item.put("text", "工具执行失败，请检查参数及账单状态");
                        content.add(item);
                        result.set("content", content);
                        result.put("isError", true);
                    }
                    resp.set("result", result);
                }
                case "resources/list", "prompts/list" -> {
                    var result = M.createObjectNode();
                    result.set(method.startsWith("resources") ? "resources" : "prompts", M.createArrayNode());
                    resp.set("result", result);
                }
                default -> {
                    var err = M.createObjectNode();
                    err.put("code", -32601);
                    err.put("message", "不支持的方法：" + method);
                    resp.set("error", err);
                }
            }
        } catch (Exception e) {
            log.warn("MCP request failed: {}", e.getClass().getSimpleName());
            var err = M.createObjectNode();
            err.put("code", -32603);
            err.put("message", "服务端错误，请稍后再试");
            resp.set("error", err);
        }
        return resp;
    }
}
