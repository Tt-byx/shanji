-- v1.30 D9 收尾：审计要能表达「调用失败」
--
-- 原表（V8）只有「调用发生过」与结果长度，工具抛异常时（账单不存在、amount 非法、未知工具）
-- 代码根本不落库，导致审计表里只剩成功记录——失败的写操作反而无痕，这正是验收指出的缺口。
-- ok:    1=成功，0=失败（默认 1，历史数据都是成功落库的，DEFAULT 1 恰好把老数据标对）
-- error: 失败时的异常消息前 300 字；成功时为空串（不存正常结果正文，审计不复制用户账本）
--
-- MySQL 语法：一次 ALTER 加两列，避免在已上线的库上多次重建表。
-- error 在 MySQL 8.0 里是非保留关键字，仍加反引号，防止以后被当成保留字。
ALTER TABLE ai_tool_audit
  ADD COLUMN ok TINYINT NOT NULL DEFAULT 1,
  ADD COLUMN `error` VARCHAR(300) NOT NULL DEFAULT '';