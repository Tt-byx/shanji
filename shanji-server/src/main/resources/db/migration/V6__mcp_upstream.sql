-- v1.27.2 MCP client：用户登记的外部 MCP server（闪记 Agent 调外部工具）
CREATE TABLE mcp_upstream (
  id VARCHAR(36) NOT NULL PRIMARY KEY,
  user_id BIGINT NOT NULL,
  name VARCHAR(32) NOT NULL,
  url VARCHAR(200) NOT NULL,
  token VARCHAR(200) NOT NULL DEFAULT '',
  enabled INT NOT NULL DEFAULT 1,
  created_at BIGINT NOT NULL,
  INDEX idx_mcp_upstream_user (user_id)
);
