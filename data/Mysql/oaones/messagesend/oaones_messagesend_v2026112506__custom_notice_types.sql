-- 需要 MySQL 8.0.16 或更高版本。
ALTER TABLE uf_oaones_messagesend_notice DROP CHECK ck_oa_msgsend_type;
ALTER TABLE uf_oaones_messagesend_notice MODIFY COLUMN notice_type INT NOT NULL;
ALTER TABLE uf_oaones_messagesend_notice ADD CONSTRAINT ck_oa_msgsend_type
    CHECK (notice_type IN (1, 2, 3) OR notice_type BETWEEN -2147483647 AND -1);
