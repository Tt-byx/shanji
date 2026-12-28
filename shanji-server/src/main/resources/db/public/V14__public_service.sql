-- Only application-public.yml loads this location. Bind all account data to immutable user IDs.
-- Cascades also reject late writes from an in-flight request after deletion.
ALTER TABLE user_tx ADD CONSTRAINT fk_public_tx_owner FOREIGN KEY (user_id) REFERENCES `user`(id) ON DELETE CASCADE;
ALTER TABLE user_account ADD CONSTRAINT fk_public_account_owner FOREIGN KEY (user_id) REFERENCES `user`(id) ON DELETE CASCADE;
ALTER TABLE user_budget ADD CONSTRAINT fk_public_budget_owner FOREIGN KEY (user_id) REFERENCES `user`(id) ON DELETE CASCADE;
ALTER TABLE user_fixed ADD CONSTRAINT fk_public_fixed_owner FOREIGN KEY (user_id) REFERENCES `user`(id) ON DELETE CASCADE;
ALTER TABLE user_personal ADD CONSTRAINT fk_public_personal_owner FOREIGN KEY (user_id) REFERENCES `user`(id) ON DELETE CASCADE;
ALTER TABLE mcp_token ADD CONSTRAINT fk_public_mcp_token_owner FOREIGN KEY (user_id) REFERENCES `user`(id) ON DELETE CASCADE;
ALTER TABLE mcp_upstream ADD CONSTRAINT fk_public_upstream_owner FOREIGN KEY (user_id) REFERENCES `user`(id) ON DELETE CASCADE;
ALTER TABLE ai_task ADD CONSTRAINT fk_public_task_owner FOREIGN KEY (user_id) REFERENCES `user`(id) ON DELETE CASCADE;
ALTER TABLE ai_tool_audit ADD CONSTRAINT fk_public_audit_owner FOREIGN KEY (user_id) REFERENCES `user`(id) ON DELETE CASCADE;
ALTER TABLE ai_tool_state ADD CONSTRAINT fk_public_state_owner FOREIGN KEY (user_id) REFERENCES `user`(id) ON DELETE CASCADE;

CREATE TABLE ai_quota_call (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id BIGINT NOT NULL,
  request_key CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  reserved_at BIGINT NOT NULL,
  UNIQUE KEY uk_public_call_request (user_id, request_key),
  INDEX idx_public_call_user_time (user_id, reserved_at),
  INDEX idx_public_call_time (reserved_at),
  CONSTRAINT fk_public_call_owner FOREIGN KEY (user_id) REFERENCES `user`(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE ai_feedback (
  ticket CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
  user_id BIGINT NOT NULL,
  message VARCHAR(1000) NOT NULL,
  created_at BIGINT NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'new',
  INDEX idx_public_feedback_user_time (user_id, created_at),
  INDEX idx_public_feedback_time (created_at),
  CONSTRAINT fk_public_feedback_owner FOREIGN KEY (user_id) REFERENCES `user`(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
