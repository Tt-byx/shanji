-- A9：手续费字段（转账/提现/购汇另扣的那笔，挂在主账单上而不是另记一笔"其他"）
-- 客户端 Tx.fee（Room v7）与之对齐；老数据默认 0，不影响历史。
ALTER TABLE user_tx ADD COLUMN fee DOUBLE NOT NULL DEFAULT 0;
