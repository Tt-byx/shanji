-- P0：账户/预算主键按用户隔离（调研 1.1 实测复现）。
-- 原 user_account/user_budget 为单列全局主键，而客户端默认账户 id 硬编码（acc_wechat/acc_cash…）、
-- 预算 id 硬编码（total / cat_*），配合 push 侧 ownedByOther 跳过：
-- 除第一个注册用户外，任何人的账户改名/余额/默认切换与全部预算永远推不上去，接口还返回成功。
-- 改复合主键 (user_id, id)：同一 id 允许每个用户各持一行，客户端无需改动。
-- 存量数据 id 全局唯一 → 复合后仍唯一，迁移无冲突。
ALTER TABLE user_account DROP PRIMARY KEY, ADD PRIMARY KEY (user_id, id);
ALTER TABLE user_budget DROP PRIMARY KEY, ADD PRIMARY KEY (user_id, id);
