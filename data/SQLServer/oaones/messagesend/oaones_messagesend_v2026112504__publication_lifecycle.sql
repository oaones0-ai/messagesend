SET XACT_ABORT ON;
BEGIN TRANSACTION;
ALTER TABLE uf_oaones_messagesend_notice DROP CONSTRAINT ck_oa_msgsend_time;
ALTER TABLE uf_oaones_messagesend_notice ALTER COLUMN expires_at BIGINT NULL;
ALTER TABLE uf_oaones_messagesend_notice ADD publish_status SMALLINT NOT NULL DEFAULT 1;
ALTER TABLE uf_oaones_messagesend_notice ADD published_by BIGINT NULL;
ALTER TABLE uf_oaones_messagesend_notice ADD published_at BIGINT NULL;
UPDATE uf_oaones_messagesend_notice
SET published_by = created_by, published_at = created_at
WHERE publish_status = 1 AND published_at IS NULL;
ALTER TABLE uf_oaones_messagesend_notice
    ADD CONSTRAINT ck_oa_msgsend_time CHECK (expires_at IS NULL OR effective_at <= expires_at);
ALTER TABLE uf_oaones_messagesend_notice ADD CONSTRAINT ck_oa_msgsend_pub_status CHECK (publish_status IN (0, 1, 2, 3, 4));
COMMIT TRANSACTION;
