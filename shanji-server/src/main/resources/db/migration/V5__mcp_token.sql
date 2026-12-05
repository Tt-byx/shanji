-- v1.27 MCP Server：外部 Agent 接入凭证
-- 每用户可生成多枚 token，单独吊销；只存 sha256 哈希，明文仅在生成时返回一次。
CREATE TABLE mcp_token (
  token_hash VARCHAR(64) NOT NULL PRIMARY KEY,
  user_id BIGINT NOT NULL,
  label VARCHAR(64) NOT NULL DEFAULT '',
  created_at BIGINT NOT NULL,
  last_used_at BIGINT NOT NULL DEFAULT 0,
  revoked INT NOT NULL DEFAULT 0,
  INDEX idx_mcp_token_user (user_id)
);
