-- 已扩宽 notice_type 的旧部署可将负数编码转换为公共选择框原 ID，正值保持不变。
-- MySQL 8.0.16 起执行 CHECK 约束。
-- 如果现场跑过旧版 V2026112507，或者迁移中断过，可以先查询这两条约束。
-- SELECT CONSTRAINT_NAME FROM information_schema.TABLE_CONSTRAINTS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'uf_oaones_messagesend_notice' AND CONSTRAINT_TYPE = 'CHECK' AND constraint_name IN ('ck_oa_msgsend_type', 'ck_oa_msgsend_custom_type');
-- 逐条执行实际存在的约束删除语句。标准升级路径执行下面第一条。
ALTER TABLE uf_oaones_messagesend_notice DROP CHECK ck_oa_msgsend_type;
-- ALTER TABLE uf_oaones_messagesend_notice DROP CHECK ck_oa_msgsend_custom_type;

UPDATE uf_oaones_messagesend_notice SET notice_type = -notice_type WHERE notice_type < 0;

ALTER TABLE uf_oaones_messagesend_notice ADD CONSTRAINT ck_oa_msgsend_type
    CHECK (notice_type BETWEEN 1 AND 2147483647);
