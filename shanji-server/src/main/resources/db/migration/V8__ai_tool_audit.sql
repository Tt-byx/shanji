-- v1.29 读类工具审计：工具调用可追溯率 100% 的另一半
-- 写类工具回客户端执行，审计落客户端 tool_calls 表；
-- 读类工具（query_tx/trend/...）在服务端直跑，客户端拿不到这次调用，只能服务端落库。
CREATE TABLE ai_tool_audit (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  user_id BIGINT NOT NULL,
  tool_name VARCHAR(64) NOT NULL,
  args VARCHAR(500) NOT NULL DEFAULT '',
  result_len INT NOT NULL DEFAULT 0,
  at BIGINT NOT NULL,
  INDEX idx_ai_tool_audit_user (user_id, at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;