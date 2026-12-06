-- v1.30：外部 MCP 上游加"只读"能力声明（默认只读，写类一律不在服务端执行）
ALTER TABLE mcp_upstream ADD COLUMN read_only INT NOT NULL DEFAULT 1;
