-- v1.33 外部 MCP 工具熔断状态：工具成功率过低就不再下发给模型，用户可在 App 里手动恢复
--
-- 只存"当前状态"，不存历史事件：历史由 ai_tool_audit（V8/V10）承担，
-- 这张表只回答两个问题——"现在是不是熔断的""窗口从哪里开始算"。
-- reset_at 既是窗口起点，也是判断"熔断是否早于最近一次恢复"的边界；
-- 所以恢复时不删状态行，而是把 tripped_at 置 NULL、把 reset_at 推到当前时刻。
CREATE TABLE IF NOT EXISTS ai_tool_state (
  id BIGINT NOT NULL AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  tool_name VARCHAR(64) NOT NULL,
  tripped_at BIGINT NULL,
  trip_reason VARCHAR(200) NOT NULL DEFAULT '',
  reset_at BIGINT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_ai_tool_state_user_tool (user_id, tool_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;