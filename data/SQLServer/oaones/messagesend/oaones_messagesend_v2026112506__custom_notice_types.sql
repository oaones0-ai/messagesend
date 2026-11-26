SET XACT_ABORT ON;
BEGIN TRANSACTION;
ALTER TABLE uf_oaones_messagesend_notice DROP CONSTRAINT ck_oa_msgsend_type;
ALTER TABLE uf_oaones_messagesend_notice ALTER COLUMN notice_type INT NOT NULL;
ALTER TABLE uf_oaones_messagesend_notice ADD CONSTRAINT ck_oa_msgsend_type
    CHECK (notice_type IN (1, 2, 3) OR notice_type BETWEEN -2147483647 AND -1);
COMMIT TRANSACTION;
