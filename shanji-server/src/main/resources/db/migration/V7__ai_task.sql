-- v1.26 服务端任务态落盘：AI 生成任务跨重启可续传
CREATE TABLE ai_task (
  id VARCHAR(32) NOT NULL PRIMARY KEY,
  user_id BIGINT NULL,
  content MEDIUMTEXT,
  act TEXT,
  status VARCHAR(8) NOT NULL DEFAULT 'ok',
  done INT NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  INDEX idx_ai_task_created (created_at)
);
